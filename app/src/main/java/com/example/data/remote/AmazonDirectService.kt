package com.example.data.remote

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

data class AmazonProductListing(
    val asin: String,
    val title: String,
    val imageUrl: String?,
    val currentPriceCents: Int,
    val listPriceCents: Int?,
    val rating: Float?,
    val reviewCount: Int?,
    val dealBadge: String?,
    val categoryQuery: String,
)

sealed interface AmazonFetchResult<out T> {
    data class Success<T>(val data: T) : AmazonFetchResult<T>
    data class CaptchaRequired(val url: String) : AmazonFetchResult<Nothing>
    data class Error(val message: String) : AmazonFetchResult<Nothing>
}

class WebViewSyncedCookieJar : CookieJar {
    private val memoryStore = ConcurrentHashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val hostKey = normalizeHostKey(url.host)
        synchronized(memoryStore) {
            val existing = memoryStore.getOrPut(hostKey) { mutableListOf() }
            for (cookie in cookies) {
                existing.removeAll { it.name == cookie.name && it.domain == cookie.domain }
                existing.add(cookie)
            }
        }
        runCatching {
            val cookieManager = CookieManager.getInstance()
            val urlString = url.toString()
            for (cookie in cookies) {
                cookieManager.setCookie(urlString, cookie.toString())
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val result = mutableListOf<Cookie>()
        val seenNames = mutableSetOf<String>()
        val now = System.currentTimeMillis()

        // Pull cookies from Android WebView CookieManager (if user passed an Amazon check)
        val rawWebViewCookies = runCatching {
            CookieManager.getInstance().getCookie(url.toString())
        }.getOrNull()

        if (!rawWebViewCookies.isNullOrBlank()) {
            rawWebViewCookies.split(";").forEach { pair ->
                val parts = pair.trim().split("=", limit = 2)
                if (parts.size == 2 && parts[0].isNotBlank()) {
                    val name = parts[0].trim()
                    if (seenNames.add(name)) {
                        runCatching {
                            Cookie.Builder()
                                .name(name)
                                .value(parts[1].trim())
                                .domain(url.host)
                                .build()
                        }.getOrNull()?.let { result.add(it) }
                    }
                }
            }
        }

        val hostKey = normalizeHostKey(url.host)
        val memCookies = synchronized(memoryStore) {
            val list = memoryStore[hostKey] ?: return@synchronized emptyList()
            list.removeAll { it.expiresAt < now }
            list.filter { cookie -> cookie.matches(url) || url.host.endsWith(cookie.domain.removePrefix("."), ignoreCase = true) }
        }
        for (cookie in memCookies) {
            if (seenNames.add(cookie.name)) {
                result.add(cookie)
            }
        }
        return result
    }

    private fun normalizeHostKey(host: String): String {
        val lower = host.lowercase()
        return if (lower.endsWith("amazon.com")) "amazon.com" else lower
    }
}

private data class CacheEntry<T>(
    val value: T,
    val expiresAtMs: Long,
)

class AmazonDirectService(
    private val client: OkHttpClient = defaultOkHttpClient(),
) {
    private val warmUpMutex = Mutex()
    @Volatile
    private var lastWarmUpMs: Long = 0L

    private val productCache = ConcurrentHashMap<String, CacheEntry<AmazonProductListing>>()
    private val searchCache = ConcurrentHashMap<String, CacheEntry<List<AmazonProductListing>>>()

    companion object {
        private const val BASE_URL = "https://www.amazon.com"
        private const val WARMUP_TTL_MS = 10 * 60 * 1000L
        private const val PRODUCT_CACHE_TTL_MS = 90 * 1000L
        private const val SEARCH_CACHE_TTL_MS = 60 * 1000L
        private const val MAX_CACHE_ENTRIES = 120
        private const val MAX_LIST_TO_CURRENT_RATIO = 10

        const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun defaultOkHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .cookieJar(WebViewSyncedCookieJar())
                .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(14, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(true)
                .build()
        }

        // Precompiled regex constants for high-speed HTML parsing
        private val ASIN_REGEX = Regex("""^[A-Z0-9]{10}$""")
        private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val DIV_TOKEN_REGEX = Regex("""<(/?)div\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val DIV_OPEN_REGEX = Regex("""<div\b""", RegexOption.IGNORE_CASE)
        private val DIV_CLOSE_REGEX = Regex("""</div\s*>""", RegexOption.IGNORE_CASE)

        private val S_RESULT_DIV_REGEX = Regex(
            """<div\b[^>]*(?:data-component-type="s-search-result"[^>]*data-asin="([A-Z0-9]{10})"|data-asin="([A-Z0-9]{10})"[^>]*data-component-type="s-search-result")[^>]*>""",
            RegexOption.IGNORE_CASE,
        )
        private val INDEX_DIV_REGEX = Regex(
            """<div\b[^>]*(?:data-index="\d+"[^>]*data-asin="([A-Z0-9]{10})"|data-asin="([A-Z0-9]{10})"[^>]*data-index="\d+")[^>]*>""",
            RegexOption.IGNORE_CASE,
        )
        private val ANY_ASIN_DIV_REGEX = Regex("""<div\b[^>]*data-asin="([A-Z0-9]{10})"[^>]*>""", RegexOption.IGNORE_CASE)

        private val SEARCH_TITLE_PATTERNS = listOf(
            Regex("""<h2[^>]*\baria-label="([^"]{4,260})"[^>]*>""", RegexOption.IGNORE_CASE),
            Regex("""<h2[^>]*>.*?<span[^>]*>([^<]{4,260})</span>.*?</h2>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
            Regex("""<h2[^>]*>(.*?)</h2>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
            Regex("""class="[^"]*a-text-normal[^"]*"[^>]*>([^<]{4,260})</span>""", RegexOption.IGNORE_CASE),
            Regex("""aria-label="([^"]{4,260})"[^>]*class="[^"]*a-link-normal""", RegexOption.IGNORE_CASE),
        )

        private val PRODUCT_TITLE_PATTERNS = listOf(
            Regex("""id="productTitle"[^>]*>\s*([^<]{3,280})\s*</span>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
            Regex("""<meta\s+name="title"\s+content="Amazon\.com\s*:\s*([^"]{3,260})"""", RegexOption.IGNORE_CASE),
            Regex("""<title>Amazon\.com\s*:\s*([^<]{3,260})</title>""", RegexOption.IGNORE_CASE),
        )

        // Strict USD price matcher: skips foreign currencies (CA$, AU$, MX$, €, £, ¥)
        private const val USD_AMOUNT_PATTERN = """(?<![A-Z]{2})(?<![€£¥])(?:US)?\$\s*([\d,]+(?:\.\d{1,2})?)"""
        private val PRICE_SPAN_REGEX = Regex(
            """<span\b([^>]*\bclass\s*=\s*"[^"]*\ba-price\b[^"]*"[^>]*)>(.*?)</span>\s*</span>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val PRICE_OFFSCREEN_REGEX = Regex(
            """<span\b([^>]*\bclass\s*=\s*"[^"]*\ba-price\b[^"]*"[^>]*)>.{0,420}?<span\b[^>]*\ba-offscreen\b[^>]*>\s*([^<]{1,24}?)\s*</span>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val PRICE_WHOLE_REGEX = Regex("""class="[^"]*\ba-price-whole\b[^"]*">\s*([\d,]+)""", RegexOption.IGNORE_CASE)
        private val PRICE_FRAC_REGEX = Regex("""class="[^"]*\ba-price-fraction\b[^"]*">\s*(\d{2})""", RegexOption.IGNORE_CASE)
        private val USD_PRICE_REGEX = Regex(USD_AMOUNT_PATTERN)
        private val UNIT_PRICE_CONTEXT_REGEX = Regex(
            """(?i)(?:/\s*(?:oz|fl\.?\s*oz|ounce|lb|lbs|pound|count|ct|ea|each|item|pack|sheet|sq\.?\s*ft|ft|in|inch|g|kg|ml|l|mo|month|yr|year)\b|per\s+(?:oz|ounce|pound|count|item|month|unit|sheet|load|serving)\b)""",
        )

        private val SEARCH_LIST_PRICE_PATTERNS = listOf(
            Regex("""data-a-strike="true"[^>]*>.{0,220}?($USD_AMOUNT_PATTERN)""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
            Regex("""(?:Typical(?:\s+price)?|List(?:\s+Price)?|Was|M\.R\.P\.|RRP)\s*:?\s*(?:<[^>]+>\s*){0,4}($USD_AMOUNT_PATTERN)""", RegexOption.IGNORE_CASE),
        )

        private val BUYBOX_CONTAINER_PATTERNS = listOf(
            Regex("""id="corePriceDisplay_(?:desktop|mobile)_feature_div"[^>]*>.*?(?=id="(?:corePrice|apex_desktop|delivery|availability|buybox|addToCart|variation))""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
            Regex("""id="corePrice_(?:desktop|mobile)?_?feature_div"[^>]*>.*?(?=id="(?:delivery|availability|buybox|addToCart|variation))""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
            Regex("""id="apex_offerDisplay_(?:desktop|mobile)"[^>]*>.*?(?=id="(?:delivery|availability|buybox|addToCart|variation))""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
        )

        private val PRICE_TO_PAY_BLOCK_REGEX = Regex(
            """<span\b[^>]*\bclass\s*=\s*"[^"]*\bpriceToPay\b[^"]*"[^>]*>.{0,600}?(?=</span>\s*</span>|</span>\s*<div|<div\b)""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )

        private val PRODUCT_PRICE_DIRECT_PATTERNS = listOf(
            Regex("""class="[^"]*priceToPay[^"]*"[^>]*>.{0,420}?<span\b[^>]*class="[^"]*a-offscreen[^"]*"[^>]*>\s*($USD_AMOUNT_PATTERN)\s*</span>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
            Regex("""id="priceblock_(?:dealprice|ourprice|saleprice)"[^>]*>\s*($USD_AMOUNT_PATTERN)""", RegexOption.IGNORE_CASE),
            Regex("""id="tp_price_block_total_price_ww"[^>]*>.{0,240}?<span\b[^>]*class="[^"]*a-offscreen[^"]*"[^>]*>\s*($USD_AMOUNT_PATTERN)\s*</span>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
            Regex(""""displayPrice"\s*:\s*"($USD_AMOUNT_PATTERN)""""),
            Regex(""""priceAmount"\s*:\s*"?([\d,]+(?:\.\d{1,2})?)"?"""),
        )

        private val PRODUCT_LIST_PRICE_PATTERNS = listOf(
            Regex("""class="[^"]*basisPrice[^"]*"[^>]*>.{0,320}?<span\b[^>]*class="[^"]*a-offscreen[^"]*"[^>]*>\s*($USD_AMOUNT_PATTERN)\s*</span>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
            Regex("""(?:List Price|Typical price|Typical|Was|M\.R\.P\.|RRP)\s*:?\s*(?:<[^>]+>\s*){0,5}($USD_AMOUNT_PATTERN)""", RegexOption.IGNORE_CASE),
            Regex("""data-a-strike="true"[^>]*>.{0,220}?($USD_AMOUNT_PATTERN)""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
            Regex("""class="[^"]*\ba-text-price\b[^"]*"[^>]*>.{0,240}?<span\b[^>]*class="[^"]*a-offscreen[^"]*"[^>]*>\s*($USD_AMOUNT_PATTERN)\s*</span>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
        )

        private val RATING_PATTERNS = listOf(
            Regex("""(\d\.\d)\s+out of\s+5\s+stars""", RegexOption.IGNORE_CASE),
        )
        private val SEARCH_REVIEW_PATTERNS = listOf(
            Regex("""aria-label="([\d,]+)\s+ratings?"""", RegexOption.IGNORE_CASE),
            Regex("""<span[^>]*class="[^"]*s-underline-text[^"]*"[^>]*>\s*\(?([\d,]+)\)?\s*</span>""", RegexOption.IGNORE_CASE),
        )
        private val PRODUCT_REVIEW_PATTERNS = listOf(
            Regex("""id="acrCustomerReviewText"[^>]*>\s*([\d,]+)\s+ratings?""", RegexOption.IGNORE_CASE),
            Regex("""id="acrCustomerReviewText"[^>]*>\s*\(?([\d,]+)\)?\s*</span>""", RegexOption.IGNORE_CASE),
        )
        private val SEARCH_BADGE_PATTERNS = listOf(
            Regex("""(Limited time deal)""", RegexOption.IGNORE_CASE),
            Regex("""(Save \d{1,2}%\s+with coupon)""", RegexOption.IGNORE_CASE),
            Regex("""(Save \$\d+(?:\.\d{2})?\s+with coupon)""", RegexOption.IGNORE_CASE),
            Regex("""(Save \d{1,2}%)""", RegexOption.IGNORE_CASE),
        )
        private val PRODUCT_BADGE_PATTERNS = listOf(
            Regex("""(Lowest price in \d+ days)""", RegexOption.IGNORE_CASE),
            Regex("""id="dealBadgeSupportingText"[^>]*>([^<]{3,60})<""", RegexOption.IGNORE_CASE),
            Regex("""(Limited time deal)""", RegexOption.IGNORE_CASE),
            Regex("""(Save \d{1,2}%\s+with coupon)""", RegexOption.IGNORE_CASE),
            Regex("""(Save \$\d+(?:\.\d{2})?\s+with coupon)""", RegexOption.IGNORE_CASE),
        )

        private val IMG_TAG_REGEX = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val SOURCE_TAG_REGEX = Regex("""<source\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val DIRECT_MEDIA_REGEX = Regex(
            """((?:https?:)?//(?:m\.media-amazon\.com|images-[a-z]{2}\.ssl-images-amazon\.com|ecx\.images-amazon\.com)(?:/images/W/[^/"'\s\\<>]+)?/images/[IP]/[^"'\s\\<>)]+?\.(?:jpg|jpeg|png|webp)[^"'\s\\<>)]*)""",
            RegexOption.IGNORE_CASE,
        )
        private val BG_IMAGE_REGEX = Regex(
            """background-image\s*:\s*url\(\s*['"]?([^'")]+)['"]?\s*\)""",
            RegexOption.IGNORE_CASE,
        )
        private val PRODUCT_JSON_IMAGE_PATTERNS = listOf(
            Regex(""""hiRes"\s*:\s*"((?:https?:)?//[^"]+)""""),
            Regex("""\\"hiRes\\"\s*:\s*\\"((?:https?:)?//[^"\\]+)\\""""),
            Regex(""""large"\s*:\s*"((?:https?:)?//[^"]+)""""),
            Regex("""\\"large\\"\s*:\s*\\"((?:https?:)?//[^"\\]+)\\""""),
            Regex(""""mainUrl"\s*:\s*"((?:https?:)?//[^"]+)""""),
            Regex("""\\"mainUrl\\"\s*:\s*\\"((?:https?:)?//[^"\\]+)\\""""),
            Regex(""""thumb"\s*:\s*"((?:https?:)?//[^"]+)""""),
        )
        private val OG_IMAGE_PATTERNS = listOf(
            Regex("""<meta\b[^>]*property=["']og:image["'][^>]*content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<meta\b[^>]*content=["']([^"']+)["'][^>]*property=["']og:image["']""", RegexOption.IGNORE_CASE),
        )
        private val DYN_IMAGE_ATTR_REGEX = Regex(
            """\bdata-a-dynamic-image\s*=\s*(?:"([^"]*)"|'([^']*)')""",
            RegexOption.IGNORE_CASE,
        )
        private val DYN_IMAGE_URL_REGEX = Regex(
            """((?:https?:)?//[^"'\s]+\.(?:jpg|jpeg|png|webp)[^"'\s]*)""",
            RegexOption.IGNORE_CASE,
        )
        private val SRCSET_ATTR_REGEXES = listOf("srcset", "data-srcset").map { attr ->
            Regex("""\b${Regex.escape(attr)}\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
        }
        private val SINGLE_IMG_ATTR_REGEXES = listOf(
            "data-old-hires",
            "data-src",
            "data-image-src",
            "data-a-image-source",
            "src",
        ).map { attr ->
            Regex("""\b${Regex.escape(attr)}\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
        }
        private val NUMERIC_ENTITY_REGEX = Regex("""&#(\d+);""")
        private val HEX_ENTITY_REGEX = Regex("""&#x([0-9a-fA-F]+);""")
        private val IMMEDIATE_TEXT_AFTER_TAG_REGEX = Regex("""^\s*([^<$]{0,18})""")

        fun asinFallbackImageUrl(asin: String): String? {
            val clean = asin.trim().uppercase()
            if (!ASIN_REGEX.matches(clean)) return null
            return "https://m.media-amazon.com/images/P/$clean.01._SCLZZZZZZZ_.jpg"
        }

        fun secondaryAsinFallbackImageUrl(asin: String): String? {
            val clean = asin.trim().uppercase()
            if (!ASIN_REGEX.matches(clean)) return null
            return "https://images-na.ssl-images-amazon.com/images/P/$clean.01.LZZZZZZZ.jpg"
        }

        fun isFallbackAsinUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return true
            return url.contains("/images/P/", ignoreCase = true)
        }

        fun normalizeImageUrl(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            var cleaned = raw.trim()
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("\\u002F", "/")
                .replace("\\u0026", "&")
                .replace("\\/", "/")
                .trim('"', '\'', ' ')
            if (cleaned.startsWith("//")) {
                cleaned = "https:$cleaned"
            } else if (cleaned.startsWith("http://", ignoreCase = true)) {
                cleaned = "https://" + cleaned.removePrefix("http://").removePrefix("HTTP://")
            } else if (cleaned.startsWith("/images/")) {
                cleaned = "https://m.media-amazon.com$cleaned"
            }
            if (!cleaned.startsWith("https://", ignoreCase = true)) return null
            val lower = cleaned.lowercase()
            if (lower.contains("transparent-pixel") ||
                lower.contains("grey-pixel") ||
                lower.contains("white-pixel") ||
                lower.contains("_1x1") ||
                lower.contains("1x1_") ||
                lower.contains("/1x1.") ||
                lower.contains("-1x1.") ||
                lower.contains("spinner") ||
                lower.contains("/images/g/") ||
                lower.contains("/images/s/") ||
                lower.contains(".svg") ||
                lower.endsWith(".gif")
            ) {
                return null
            }
            return cleaned
        }

        internal fun parsePriceCents(raw: String?): Int? {
            if (raw.isNullOrBlank()) return null
            val decoded = raw.decodeHtmlEntities().trim()
            // Reject foreign currency markers explicitly
            val upper = decoded.uppercase()
            if (upper.contains("CA$") || upper.contains("AU$") || upper.contains("MX$") ||
                upper.contains("NZ$") || upper.contains("HK$") || upper.contains("SG$") ||
                decoded.contains('€') || decoded.contains('£') || decoded.contains('¥')
            ) {
                return null
            }
            val match = USD_PRICE_REGEX.find(decoded)
            val numeric = (match?.groupValues?.getOrNull(1) ?: decoded.replace("$", ""))
                .replace(",", "")
                .trim()
            if (numeric.isBlank()) return null
            val decimal = runCatching { BigDecimal(numeric) }.getOrNull() ?: return null
            if (decimal <= BigDecimal.ZERO) return null
            val cents = runCatching {
                decimal.multiply(BigDecimal(100)).setScale(0, RoundingMode.HALF_UP).intValueExact()
            }.getOrNull() ?: return null
            return cents.takeIf { it in 1..99_999_900 }
        }

        private fun String.decodeHtmlEntities(): String {
            var decoded = this
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&#36;", "$")
                .replace("&#34;", "\"")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
            if (decoded.contains("&#")) {
                decoded = NUMERIC_ENTITY_REGEX.replace(decoded) { m ->
                    m.groupValues[1].toIntOrNull()?.takeIf { it in 32..126 || it == 160 }?.toChar()?.toString() ?: m.value
                }
                decoded = HEX_ENTITY_REGEX.replace(decoded) { m ->
                    m.groupValues[1].toIntOrNull(16)?.takeIf { it in 32..126 || it == 160 }?.toChar()?.toString() ?: m.value
                }
            }
            return decoded
        }
    }

    fun clearCaches() {
        productCache.clear()
        searchCache.clear()
    }

    suspend fun searchDeals(
        query: String,
        minDiscountPercent: Int,
        filterByDiscountOnAmazon: Boolean = true,
        maxPages: Int = 1,
        bypassCache: Boolean = false,
        onProgress: (String) -> Unit = {},
    ): AmazonFetchResult<List<AmazonProductListing>> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim().ifBlank { "board games" }
        val totalPages = maxPages.coerceIn(1, 5)
        val usePctFilter = filterByDiscountOnAmazon && minDiscountPercent >= 5
        val cacheKey = "${cleanQuery.lowercase()}|$usePctFilter|${if (usePctFilter) minDiscountPercent else 0}|$totalPages"

        if (!bypassCache) {
            getCached(searchCache, cacheKey)?.let { cached ->
                return@withContext AmazonFetchResult.Success(cached)
            }
        }

        val encoded = URLEncoder.encode(cleanQuery, StandardCharsets.UTF_8.name())
        val pctUrl = "$BASE_URL/s?k=$encoded&pct-off=${minDiscountPercent.coerceIn(5, 90)}-99"
        val fallbackBaseUrl = "$BASE_URL/s?k=$encoded"

        val combined = LinkedHashMap<String, AmazonProductListing>()
        var activeBaseUrl = if (usePctFilter) pctUrl else fallbackBaseUrl
        var lastError: AmazonFetchResult.Error? = null

        onProgress("Loading page 1/$totalPages…")
        when (val page1Result = executeGet(activeBaseUrl, referer = BASE_URL)) {
            is AmazonFetchResult.CaptchaRequired -> {
                if (usePctFilter && activeBaseUrl != fallbackBaseUrl) {
                    onProgress("Retrying unfiltered page 1…")
                    when (val fallbackResult = executeGet(fallbackBaseUrl, referer = BASE_URL)) {
                        is AmazonFetchResult.Success -> {
                            activeBaseUrl = fallbackBaseUrl
                            parseSearchHtml(fallbackResult.data, cleanQuery).forEach {
                                combined.putIfAbsent(it.asin, it)
                            }
                        }
                        is AmazonFetchResult.CaptchaRequired -> return@withContext fallbackResult
                        is AmazonFetchResult.Error -> return@withContext fallbackResult
                    }
                } else {
                    return@withContext page1Result
                }
            }
            is AmazonFetchResult.Error -> {
                if (usePctFilter && activeBaseUrl != fallbackBaseUrl) {
                    onProgress("Retrying unfiltered page 1…")
                    when (val fallbackResult = executeGet(fallbackBaseUrl, referer = BASE_URL)) {
                        is AmazonFetchResult.Success -> {
                            activeBaseUrl = fallbackBaseUrl
                            parseSearchHtml(fallbackResult.data, cleanQuery).forEach {
                                combined.putIfAbsent(it.asin, it)
                            }
                        }
                        is AmazonFetchResult.CaptchaRequired -> return@withContext fallbackResult
                        is AmazonFetchResult.Error -> {
                            lastError = fallbackResult
                            return@withContext lastError
                        }
                    }
                } else {
                    return@withContext page1Result
                }
            }
            is AmazonFetchResult.Success -> {
                var parsed = parseSearchHtml(page1Result.data, cleanQuery)
                if (usePctFilter && activeBaseUrl != fallbackBaseUrl && parsed.size < 4) {
                    onProgress("Expanding unfiltered search…")
                    when (val fallbackResult = executeGet(fallbackBaseUrl, referer = BASE_URL)) {
                        is AmazonFetchResult.Success -> {
                            val broadParsed = parseSearchHtml(fallbackResult.data, cleanQuery)
                            if (parsed.isEmpty()) {
                                activeBaseUrl = fallbackBaseUrl
                                parsed = broadParsed
                            } else {
                                val merged = LinkedHashMap<String, AmazonProductListing>()
                                parsed.forEach { merged[it.asin] = it }
                                broadParsed.forEach { merged.putIfAbsent(it.asin, it) }
                                if (broadParsed.size > parsed.size / 2) {
                                    activeBaseUrl = fallbackBaseUrl
                                }
                                parsed = merged.values.toList()
                            }
                        }
                        is AmazonFetchResult.CaptchaRequired -> {
                            if (parsed.isEmpty()) return@withContext fallbackResult
                        }
                        is AmazonFetchResult.Error -> Unit
                    }
                }
                parsed.forEach { combined.putIfAbsent(it.asin, it) }
            }
        }

        if (combined.isNotEmpty() && totalPages > 1) {
            val captchaHit = AtomicBoolean(false)
            val extraPages = (2..totalPages).toList()
            val semaphore = Semaphore(2)
            val pageReferer = activeBaseUrl

            onProgress("Loading pages 2–$totalPages…")
            val pageResults = coroutineScope {
                extraPages.map { page ->
                    async {
                        semaphore.withPermit {
                            if (captchaHit.get()) return@withPermit page to emptyList()
                            val url = "$activeBaseUrl&page=$page"
                            when (val res = executeGet(url, referer = pageReferer)) {
                                is AmazonFetchResult.Success -> page to parseSearchHtml(res.data, cleanQuery)
                                is AmazonFetchResult.CaptchaRequired -> {
                                    captchaHit.set(true)
                                    page to emptyList()
                                }
                                is AmazonFetchResult.Error -> page to emptyList()
                            }
                        }
                    }
                }.awaitAll()
            }

            pageResults.sortedBy { it.first }.forEach { (_, items) ->
                items.forEach { item -> combined.putIfAbsent(item.asin, item) }
            }
        }

        val finalList = combined.values.toList()
        if (finalList.isNotEmpty()) {
            putCached(searchCache, cacheKey, finalList, SEARCH_CACHE_TTL_MS)
        }
        AmazonFetchResult.Success(finalList)
    }

    suspend fun fetchProductPage(
        asin: String,
        categoryQuery: String = "Tracked Item",
        bypassCache: Boolean = false,
    ): AmazonFetchResult<AmazonProductListing> = withContext(Dispatchers.IO) {
        val cleanAsin = asin.trim().uppercase()
        if (!ASIN_REGEX.matches(cleanAsin)) {
            return@withContext AmazonFetchResult.Error("Invalid ASIN: $cleanAsin")
        }

        if (!bypassCache) {
            getCached(productCache, cleanAsin)?.let { cached ->
                return@withContext AmazonFetchResult.Success(
                    if (cached.categoryQuery == categoryQuery) cached else cached.copy(categoryQuery = categoryQuery),
                )
            }
        }

        val url = "$BASE_URL/dp/$cleanAsin"
        when (val response = executeGet(url, referer = BASE_URL)) {
            is AmazonFetchResult.CaptchaRequired -> response
            is AmazonFetchResult.Error -> response
            is AmazonFetchResult.Success -> {
                val parsed = parseProductHtml(response.data, cleanAsin, categoryQuery)
                if (parsed != null) {
                    putCached(productCache, cleanAsin, parsed, PRODUCT_CACHE_TTL_MS)
                    AmazonFetchResult.Success(parsed)
                } else {
                    AmazonFetchResult.Error("Could not read product price from Amazon for ASIN $cleanAsin.")
                }
            }
        }
    }

    suspend fun fetchProductImageAndPartialDetails(
        asin: String,
        categoryQuery: String = "Tracked Item",
    ): AmazonFetchResult<AmazonProductListing?> = withContext(Dispatchers.IO) {
        val cleanAsin = asin.trim().uppercase()
        getCached(productCache, cleanAsin)?.let { cached ->
            return@withContext AmazonFetchResult.Success(cached.copy(categoryQuery = categoryQuery))
        }

        val url = "$BASE_URL/dp/$cleanAsin"
        when (val response = executeGet(url, referer = BASE_URL)) {
            is AmazonFetchResult.CaptchaRequired -> response
            is AmazonFetchResult.Error -> response
            is AmazonFetchResult.Success -> {
                val parsed = parseProductHtml(response.data, cleanAsin, categoryQuery)
                if (parsed != null) {
                    putCached(productCache, cleanAsin, parsed, PRODUCT_CACHE_TTL_MS)
                    AmazonFetchResult.Success(parsed)
                } else {
                    val img = extractProductPageImageUrl(response.data, cleanAsin)
                    if (img != null) {
                        AmazonFetchResult.Success(
                            AmazonProductListing(
                                asin = cleanAsin,
                                title = "Amazon Product $cleanAsin",
                                imageUrl = img,
                                currentPriceCents = 0,
                                listPriceCents = null,
                                rating = null,
                                reviewCount = null,
                                dealBadge = null,
                                categoryQuery = categoryQuery,
                            )
                        )
                    } else {
                        AmazonFetchResult.Success(null)
                    }
                }
            }
        }
    }

    private fun buildBrowserGetRequest(url: String, referer: String? = null): Request {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", MOBILE_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cache-Control", "no-cache")
            .header("Sec-CH-UA", "\"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"")
            .header("Sec-CH-UA-Mobile", "?1")
            .header("Sec-CH-UA-Platform", "\"Android\"")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", if (referer.isNullOrBlank()) "none" else "same-origin")
            .header("Sec-Fetch-User", "?1")
            .header("Upgrade-Insecure-Requests", "1")
        if (!referer.isNullOrBlank()) {
            builder.header("Referer", referer)
        }
        return builder.build()
    }

    private fun isSoftBlockOrCaptcha(code: Int, body: String): Boolean {
        val lower = body.lowercase()
        return code == 503 ||
            lower.contains("validatecaptcha") ||
            lower.contains("opfcaptcha") ||
            lower.contains("type the characters you see in this image") ||
            lower.contains("enter the characters you see below") ||
            lower.contains("sorry, we just need to make sure you're not a robot") ||
            lower.contains("click the button below to continue shopping") ||
            lower.contains("automated access to amazon data") ||
            (lower.contains("api-services-support@amazon.com") && body.length < 20_000) ||
            (lower.contains("bm-verify=") && body.length < 20_000) ||
            (lower.contains("http-equiv=\"refresh\"") && !lower.contains("s-search-result") && body.length < 20_000)
    }

    private suspend fun warmUpSessionIfNeeded() {
        val now = System.currentTimeMillis()
        if (now - lastWarmUpMs < WARMUP_TTL_MS) return

        warmUpMutex.withLock {
            val current = System.currentTimeMillis()
            if (current - lastWarmUpMs < WARMUP_TTL_MS) return

            val hasCookies = runCatching {
                client.cookieJar.loadForRequest(BASE_URL.toHttpUrl()).isNotEmpty()
            }.getOrDefault(false)
            if (!hasCookies) {
                runCatching {
                    client.newCall(buildBrowserGetRequest(BASE_URL)).execute().close()
                }
            }
            lastWarmUpMs = current
        }
    }

    private suspend fun executeGet(
        url: String,
        referer: String? = null,
    ): AmazonFetchResult<String> {
        var lastResult: AmazonFetchResult<String> =
            AmazonFetchResult.Error("Unable to load page from Amazon.")
        val maxAttempts = 3

        warmUpSessionIfNeeded()

        for (attempt in 0 until maxAttempts) {
            val request = buildBrowserGetRequest(url, referer)
            var retryDelayOverrideMs: Long? = null
            var shouldRetry = false

            val attemptResult = try {
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    val code = response.code
                    val isCaptchaOrSoftBlock = isSoftBlockOrCaptcha(code, body)
                    when {
                        isCaptchaOrSoftBlock -> {
                            // Retry at most once on transient soft-block/503; avoid worsening bot flags.
                            shouldRetry = attempt == 0
                            retryDelayOverrideMs = parseRetryAfterMs(response.header("Retry-After"))
                            AmazonFetchResult.CaptchaRequired(url)
                        }
                        code == 404 || code == 410 -> {
                            shouldRetry = false
                            AmazonFetchResult.Error("Item not found on Amazon (HTTP $code).")
                        }
                        code == 400 || code == 401 || code == 403 -> {
                            shouldRetry = false
                            AmazonFetchResult.Error("Amazon declined request (HTTP $code).")
                        }
                        code == 202 || code == 429 || code >= 500 -> {
                            shouldRetry = attempt < maxAttempts - 1
                            retryDelayOverrideMs = parseRetryAfterMs(response.header("Retry-After"))
                            AmazonFetchResult.Error("Amazon returned HTTP $code. Please try again.")
                        }
                        !response.isSuccessful -> {
                            shouldRetry = false
                            AmazonFetchResult.Error("Amazon returned HTTP $code. Please try again.")
                        }
                        body.isBlank() -> {
                            shouldRetry = attempt < maxAttempts - 1
                            AmazonFetchResult.Error("Empty response from Amazon.")
                        }
                        else -> {
                            AmazonFetchResult.Success(body)
                        }
                    }
                }
            } catch (e: SocketTimeoutException) {
                shouldRetry = attempt < maxAttempts - 1
                AmazonFetchResult.Error("Amazon request timed out. Please try again.")
            } catch (e: IOException) {
                shouldRetry = attempt < maxAttempts - 1
                AmazonFetchResult.Error("Network error connecting to Amazon: ${e.localizedMessage ?: "Unknown error"}")
            } catch (e: Exception) {
                shouldRetry = false
                AmazonFetchResult.Error("Error reading Amazon response: ${e.localizedMessage ?: "Unknown error"}")
            }

            if (attemptResult is AmazonFetchResult.Success) {
                return attemptResult
            }
            lastResult = attemptResult
            if (!shouldRetry || attempt == maxAttempts - 1) {
                break
            }
            val jitter = Random.nextLong(80L, 260L)
            val backoffMs = retryDelayOverrideMs ?: (350L * (attempt + 1) + jitter)
            delay(backoffMs.coerceAtMost(3000L))
        }
        return lastResult
    }

    private fun parseRetryAfterMs(header: String?): Long? {
        val seconds = header?.trim()?.toLongOrNull() ?: return null
        return (seconds * 1000L).coerceIn(250L, 3000L)
    }

    internal fun parseSearchHtml(html: String, categoryQuery: String): List<AmazonProductListing> {
        val results = mutableListOf<AmazonProductListing>()
        val seenAsins = mutableSetOf<String>()

        // Prefer canonical top-level s-search-result containers so nested data-index elements don't truncate cards.
        val sResultMatches = S_RESULT_DIV_REGEX.findAll(html).toList()
        val sResultAsins = sResultMatches.mapNotNull { m ->
            m.groupValues.drop(1).firstOrNull { it.length == 10 }
        }.toSet()
        val indexMatches = INDEX_DIV_REGEX.findAll(html).toList()

        val combinedCandidates = (sResultMatches + indexMatches)
            .sortedBy { it.range.first }
            .distinctBy { it.range.first }

        var lastCanonicalStart: Int? = null
        val filteredCandidates = combinedCandidates.filter { m ->
            val raw = m.value
            val isCanonical = raw.contains("s-search-result", ignoreCase = true)
            if (isCanonical) {
                lastCanonicalStart = m.range.first
                true
            } else {
                val asin = m.groupValues.drop(1).firstOrNull { it.length == 10 }
                if (asin == null || asin in sResultAsins) {
                    false
                } else {
                    val prevStart = lastCanonicalStart
                    if (prevStart == null) {
                        true
                    } else {
                        val between = html.substring(prevStart, m.range.first)
                        val opens = DIV_OPEN_REGEX.findAll(between).count()
                        val closes = DIV_CLOSE_REGEX.findAll(between).count()
                        opens <= closes
                    }
                }
            }
        }

        val rawMatches = filteredCandidates.ifEmpty {
            ANY_ASIN_DIV_REGEX.findAll(html).toList()
        }
        val dedupedMatches = rawMatches
            .sortedBy { it.range.first }
            .distinctBy { m -> m.groupValues.drop(1).firstOrNull { it.length == 10 } ?: m.range.first.toString() }

        for (i in dedupedMatches.indices) {
            val match = dedupedMatches[i]
            val asin = match.groupValues.drop(1).firstOrNull { it.length == 10 } ?: continue
            if (!seenAsins.add(asin)) continue

            val startIdx = match.range.first
            val nextStart = if (i + 1 < dedupedMatches.size) {
                dedupedMatches[i + 1].range.first
            } else {
                html.length
            }
            val hardCap = minOf(html.length, startIdx + 64_000, nextStart)
            val divScopedEnd = findMatchingDivEnd(html, startIdx, hardCap)
            val block = html.substring(startIdx, divScopedEnd)

            // Skip empty sponsored carousel wrappers that don't carry an actual card title
            val rawTitle = extractFirstGroup(block, SEARCH_TITLE_PATTERNS)
            val title = rawTitle
                ?.replace(HTML_TAG_REGEX, " ")
                ?.replace(WHITESPACE_REGEX, " ")
                ?.decodeHtmlEntities()
                ?.trim()
                ?.takeIf { it.length >= 3 }
                ?: continue

            val imageUrl = extractSearchCardImageUrl(block, asin)
            val (currentPriceCents, listPriceCents) = extractSearchCardPrices(block)
            if (currentPriceCents == null || currentPriceCents <= 0) continue

            val rating = extractFirstGroup(block, RATING_PATTERNS)?.toFloatOrNull()?.takeIf { it in 0f..5f }
            val reviewCount = extractFirstGroup(block, SEARCH_REVIEW_PATTERNS)?.replace(",", "")?.toIntOrNull()
            val dealBadge = extractFirstGroup(block, SEARCH_BADGE_PATTERNS)?.trim()

            // Light deprioritization isn't needed here; keep sponsored only if it has valid price & title
            results.add(
                AmazonProductListing(
                    asin = asin,
                    title = title,
                    imageUrl = imageUrl,
                    currentPriceCents = currentPriceCents,
                    listPriceCents = listPriceCents,
                    rating = rating,
                    reviewCount = reviewCount,
                    dealBadge = dealBadge,
                    categoryQuery = categoryQuery,
                )
            )
        }

        return results
    }

    private fun extractSearchCardPrices(block: String): Pair<Int?, Int?> {
        var currentPriceCents: Int? = null
        var listPriceCents: Int? = null

        val priceMatches = PRICE_OFFSCREEN_REGEX.findAll(block).toList()
        for (pm in priceMatches) {
            val attrs = pm.groupValues[1]
            val rawPrice = pm.groupValues[2]
            val afterTagStart = (pm.range.last + 1).coerceAtMost(block.length)
            val immediateAfter = IMMEDIATE_TEXT_AFTER_TAG_REGEX.find(
                block.substring(afterTagStart, (afterTagStart + 24).coerceAtMost(block.length)),
            )?.groupValues?.getOrNull(1).orEmpty()
            val isUnitPrice = UNIT_PRICE_CONTEXT_REGEX.containsMatchIn(rawPrice) ||
                UNIT_PRICE_CONTEXT_REGEX.containsMatchIn(immediateAfter)
            if (isUnitPrice) continue

            val cents = parsePriceCents(rawPrice) ?: continue
            val isStrike = attrs.contains("a-text-price", ignoreCase = true) ||
                attrs.contains("""data-a-strike="true"""", ignoreCase = true)
            if (isStrike) {
                if (listPriceCents == null) listPriceCents = cents
            } else if (currentPriceCents == null) {
                currentPriceCents = cents
            }
        }

        // Fallback whole + fraction pattern (handles cards where Amazon omits a-offscreen)
        if (currentPriceCents == null) {
            val nonStrikeSpans = PRICE_SPAN_REGEX.findAll(block).filterNot { pm ->
                val attrs = pm.groupValues[1]
                attrs.contains("a-text-price", ignoreCase = true) ||
                    attrs.contains("""data-a-strike="true"""", ignoreCase = true)
            }
            for (span in nonStrikeSpans) {
                val whole = PRICE_WHOLE_REGEX.find(span.value)?.groupValues?.getOrNull(1) ?: continue
                val frac = PRICE_FRAC_REGEX.find(span.value)?.groupValues?.getOrNull(1) ?: "00"
                val parsed = parsePriceCents("$$whole.$frac")
                if (parsed != null && parsed > 0) {
                    currentPriceCents = parsed
                    break
                }
            }
        }

        if (currentPriceCents == null) {
            val whole = PRICE_WHOLE_REGEX.find(block)?.groupValues?.getOrNull(1)
            val frac = PRICE_FRAC_REGEX.find(block)?.groupValues?.getOrNull(1) ?: "00"
            if (whole != null) {
                currentPriceCents = parsePriceCents("$$whole.$frac")
            }
        }

        if (currentPriceCents == null || currentPriceCents <= 0) {
            return null to null
        }

        // Validate strikethrough list price against current price
        var validatedListPrice = listPriceCents?.takeIf { isPlausibleListPrice(it, currentPriceCents) }
        if (validatedListPrice == null) {
            val fallbackListPrice = extractFirstGroup(block, SEARCH_LIST_PRICE_PATTERNS)
            validatedListPrice = parsePriceCents(fallbackListPrice)
                ?.takeIf { isPlausibleListPrice(it, currentPriceCents) }
        }

        return currentPriceCents to validatedListPrice
    }

    internal fun parseProductHtml(
        html: String,
        asin: String,
        categoryQuery: String,
    ): AmazonProductListing? {
        val title = extractFirstGroup(html, PRODUCT_TITLE_PATTERNS)
            ?.replace(WHITESPACE_REGEX, " ")
            ?.decodeHtmlEntities()
            ?.trim()
            ?.takeIf { it.length >= 3 }
            ?: "Amazon Product $asin"

        val imageUrl = extractProductPageImageUrl(html, asin)

        // Focus on primary Buy Box pricing containers first so cross-sell/accessory widgets can't leak wrong prices.
        val buyBoxSlice = BUYBOX_CONTAINER_PATTERNS.firstNotNullOfOrNull { it.find(html)?.value } ?: html
        val currentPriceCents = (extractProductCurrentPrice(buyBoxSlice)
            ?: if (buyBoxSlice !== html) extractProductCurrentPrice(html) else null)
            ?: return null

        val listPriceCents = extractProductListPrice(buyBoxSlice, currentPriceCents)
            ?: if (buyBoxSlice !== html) extractProductListPrice(html, currentPriceCents) else null

        val rating = extractFirstGroup(html, RATING_PATTERNS)?.toFloatOrNull()?.takeIf { it in 0f..5f }
        val reviewCount = extractFirstGroup(html, PRODUCT_REVIEW_PATTERNS)?.replace(",", "")?.toIntOrNull()
        val dealBadge = extractFirstGroup(html, PRODUCT_BADGE_PATTERNS)?.trim()

        return AmazonProductListing(
            asin = asin,
            title = title,
            imageUrl = imageUrl,
            currentPriceCents = currentPriceCents,
            listPriceCents = listPriceCents,
            rating = rating,
            reviewCount = reviewCount,
            dealBadge = dealBadge,
            categoryQuery = categoryQuery,
        )
    }

    private fun extractProductCurrentPrice(scope: String): Int? {
        // 1. Authoritative priceToPay block — inspect strictly inside its own span so a following
        //    basisPrice/strikethrough a-offscreen price can never leak in as the current price.
        PRICE_TO_PAY_BLOCK_REGEX.find(scope)?.value?.let { payBlock ->
            PRICE_OFFSCREEN_REGEX.find(payBlock)?.let { pm ->
                val raw = pm.groupValues[2]
                if (!UNIT_PRICE_CONTEXT_REGEX.containsMatchIn(raw)) {
                    parsePriceCents(raw)?.takeIf { it > 0 }?.let { return it }
                }
            }
            val whole = PRICE_WHOLE_REGEX.find(payBlock)?.groupValues?.getOrNull(1)
            val frac = PRICE_FRAC_REGEX.find(payBlock)?.groupValues?.getOrNull(1) ?: "00"
            if (whole != null) {
                parsePriceCents("$$whole.$frac")?.takeIf { it > 0 }?.let { return it }
            }
        }

        // 2. Other explicit deal price blocks and structured JSON fields
        for (pattern in PRODUCT_PRICE_DIRECT_PATTERNS) {
            val match = pattern.find(scope) ?: continue
            val raw = match.groupValues.getOrNull(1)?.trim() ?: continue
            val afterTagStart = (match.range.last + 1).coerceAtMost(scope.length)
            val immediateAfter = IMMEDIATE_TEXT_AFTER_TAG_REGEX.find(
                scope.substring(afterTagStart, (afterTagStart + 24).coerceAtMost(scope.length)),
            )?.groupValues?.getOrNull(1).orEmpty()
            if (UNIT_PRICE_CONTEXT_REGEX.containsMatchIn(raw) ||
                UNIT_PRICE_CONTEXT_REGEX.containsMatchIn(immediateAfter)
            ) continue
            val cents = parsePriceCents(raw)
            if (cents != null && cents > 0) return cents
        }

        // 3. Non-strike, non-unit .a-price inside scope
        for (pm in PRICE_OFFSCREEN_REGEX.findAll(scope)) {
            val attrs = pm.groupValues[1]
            if (attrs.contains("a-text-price", ignoreCase = true) ||
                attrs.contains("""data-a-strike="true"""", ignoreCase = true)
            ) {
                continue
            }
            val raw = pm.groupValues[2]
            val afterTagStart = (pm.range.last + 1).coerceAtMost(scope.length)
            val immediateAfter = IMMEDIATE_TEXT_AFTER_TAG_REGEX.find(
                scope.substring(afterTagStart, (afterTagStart + 24).coerceAtMost(scope.length)),
            )?.groupValues?.getOrNull(1).orEmpty()
            if (UNIT_PRICE_CONTEXT_REGEX.containsMatchIn(raw) ||
                UNIT_PRICE_CONTEXT_REGEX.containsMatchIn(immediateAfter)
            ) {
                continue
            }
            val cents = parsePriceCents(raw)
            if (cents != null && cents > 0) return cents
        }

        return null
    }

    private fun extractProductListPrice(scope: String, currentPriceCents: Int): Int? {
        for (pattern in PRODUCT_LIST_PRICE_PATTERNS) {
            for (match in pattern.findAll(scope)) {
                val raw = match.groupValues.getOrNull(1)?.trim() ?: continue
                val afterTagStart = (match.range.last + 1).coerceAtMost(scope.length)
                val immediateAfter = IMMEDIATE_TEXT_AFTER_TAG_REGEX.find(
                    scope.substring(afterTagStart, (afterTagStart + 24).coerceAtMost(scope.length)),
                )?.groupValues?.getOrNull(1).orEmpty()
                if (UNIT_PRICE_CONTEXT_REGEX.containsMatchIn(raw) ||
                    UNIT_PRICE_CONTEXT_REGEX.containsMatchIn(immediateAfter)
                ) continue
                val cents = parsePriceCents(raw)
                if (cents != null && isPlausibleListPrice(cents, currentPriceCents)) {
                    return cents
                }
            }
        }
        return null
    }

    private fun isPlausibleListPrice(listCents: Int, currentCents: Int): Boolean {
        return listCents > currentCents && listCents <= currentCents * MAX_LIST_TO_CURRENT_RATIO
    }

    private fun findMatchingDivEnd(html: String, startIdx: Int, maxEndIdx: Int): Int {
        var depth = 0
        var sawOpening = false
        var pos = startIdx
        while (pos < maxEndIdx) {
            val token = DIV_TOKEN_REGEX.find(html, pos) ?: break
            if (token.range.first >= maxEndIdx) break
            val isClose = token.groupValues[1] == "/"
            if (isClose) {
                depth--
                if (sawOpening && depth <= 0) {
                    return (token.range.last + 1).coerceAtMost(maxEndIdx)
                }
            } else {
                depth++
                sawOpening = true
            }
            pos = token.range.last + 1
        }
        return maxEndIdx
    }

    private fun extractSearchCardImageUrl(block: String, asin: String): String? {
        val imgTags = IMG_TAG_REGEX.findAll(block).map { it.value }.toList()

        // 1. Prefer tags explicitly marked as s-image / product image regardless of attribute order
        val primaryImgs = imgTags.filter { tag ->
            tag.contains("s-image", ignoreCase = true) ||
                tag.contains("s-product-image", ignoreCase = true)
        }
        for (tag in primaryImgs) {
            extractImageFromImgTag(tag)?.let { return it }
        }

        // 2. Check <picture><source srcset="..."> elements used on mobile product cards
        for (tag in SOURCE_TAG_REGEX.findAll(block).map { it.value }) {
            extractSrcSetUrl(tag)?.let { return it }
        }

        // 3. Fallback to any <img> in the card pointing to Amazon product media (/images/I/ or /images/P/)
        for (tag in imgTags) {
            val url = extractImageFromImgTag(tag) ?: continue
            if (url.contains("/images/I/", ignoreCase = true) ||
                url.contains("/images/P/", ignoreCase = true)
            ) {
                return url
            }
        }

        // 4. Fallback to CSS background-image:url(...) or unescaped direct /images/I/ or /images/P/ media URLs
        val unescapedBlock = block
            .replace("\\u002F", "/")
            .replace("\\/", "/")
        val directMedia = DIRECT_MEDIA_REGEX.find(unescapedBlock)?.groupValues?.getOrNull(1)
        normalizeImageUrl(directMedia)?.let { return it }

        val bgImage = BG_IMAGE_REGEX.find(unescapedBlock)?.groupValues?.getOrNull(1)
        normalizeImageUrl(bgImage)?.let { return it }

        return asinFallbackImageUrl(asin)
    }

    private fun extractProductPageImageUrl(html: String, asin: String): String? {
        val imgTags = IMG_TAG_REGEX.findAll(html).map { it.value }.toList()

        // 1. Desktop (landingImage) and Mobile (main-image / a-dynamic-image) product hero tags
        val prioritizedImgs = imgTags.filter { tag ->
            tag.contains("landingImage", ignoreCase = true) ||
                tag.contains("main-image", ignoreCase = true) ||
                tag.contains("imgBlkFront", ignoreCase = true) ||
                tag.contains("ebooksImgBlkFront", ignoreCase = true) ||
                tag.contains("a-dynamic-image", ignoreCase = true) ||
                tag.contains("data-old-hires", ignoreCase = true)
        }
        for (tag in prioritizedImgs) {
            extractImageFromImgTag(tag)?.let { return it }
        }

        // 2. Embedded colorImages / imageGalleryData JSON (unescaped and JS-escaped quotes)
        for (pattern in PRODUCT_JSON_IMAGE_PATTERNS) {
            val match = pattern.find(html)?.groupValues?.getOrNull(1)
            normalizeImageUrl(match)?.let { return it }
        }

        // 3. OpenGraph / Twitter image meta tags
        val metaOg = extractFirstGroup(html, OG_IMAGE_PATTERNS)
        normalizeImageUrl(metaOg)?.let { return it }

        // 4. General fallback to first Amazon product media URL (/images/I/ or /images/P/)
        for (m in DIRECT_MEDIA_REGEX.findAll(html)) {
            normalizeImageUrl(m.groupValues[1])?.let { return it }
        }

        return asinFallbackImageUrl(asin)
    }

    private fun extractSrcSetUrl(tag: String): String? {
        for (regex in SRCSET_ATTR_REGEXES) {
            val match = regex.find(tag)
            val rawSet = match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?: match?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }
                ?: continue
            val candidates = rawSet.split(",")
                .mapNotNull { entry ->
                    val token = entry.trim().split(WHITESPACE_REGEX).firstOrNull()
                    normalizeImageUrl(token)
                }
            if (candidates.isNotEmpty()) {
                return candidates.last()
            }
        }
        return null
    }

    private fun extractImageFromImgTag(imgTag: String): String? {
        for (regex in SINGLE_IMG_ATTR_REGEXES) {
            val match = regex.find(imgTag)
            val raw = match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?: match?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }
            normalizeImageUrl(raw)?.let { return it }
        }

        extractSrcSetUrl(imgTag)?.let { return it }

        val dynMatch = DYN_IMAGE_ATTR_REGEX.find(imgTag)
        val dynRaw = dynMatch?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
            ?: dynMatch?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }
        if (!dynRaw.isNullOrBlank()) {
            val unescaped = dynRaw.replace("&quot;", "\"").replace("&amp;", "&")
            val firstDynUrl = DYN_IMAGE_URL_REGEX.find(unescaped)?.groupValues?.getOrNull(1)
            normalizeImageUrl(firstDynUrl)?.let { return it }
        }

        return null
    }

    private fun extractFirstGroup(input: String, patterns: List<Regex>): String? {
        for (pattern in patterns) {
            val found = pattern.find(input)?.groupValues?.getOrNull(1)?.trim()
            if (!found.isNullOrBlank()) return found
        }
        return null
    }

    private fun <T> getCached(cache: ConcurrentHashMap<String, CacheEntry<T>>, key: String): T? {
        val entry = cache[key] ?: return null
        if (System.currentTimeMillis() > entry.expiresAtMs) {
            cache.remove(key)
            return null
        }
        return entry.value
    }

    private fun <T> putCached(
        cache: ConcurrentHashMap<String, CacheEntry<T>>,
        key: String,
        value: T,
        ttlMs: Long,
    ) {
        if (cache.size >= MAX_CACHE_ENTRIES) {
            val now = System.currentTimeMillis()
            cache.entries.removeIf { it.value.expiresAtMs <= now }
            if (cache.size >= MAX_CACHE_ENTRIES) {
                cache.keys.firstOrNull()?.let { cache.remove(it) }
            }
        }
        cache[key] = CacheEntry(value, System.currentTimeMillis() + ttlMs)
    }
}
