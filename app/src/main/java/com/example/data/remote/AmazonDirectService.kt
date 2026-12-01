package com.example.data.remote

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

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
    private val memoryStore = mutableMapOf<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val host = url.host
        val existing = memoryStore.getOrPut(host) { mutableListOf() }
        for (cookie in cookies) {
            existing.removeAll { it.name == cookie.name }
            existing.add(cookie)
            runCatching {
                CookieManager.getInstance().setCookie(url.toString(), cookie.toString())
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val result = mutableListOf<Cookie>()
        val now = System.currentTimeMillis()

        // Pull cookies from Android WebView CookieManager (if user passed an Amazon check)
        val rawWebViewCookies = runCatching {
            CookieManager.getInstance().getCookie(url.toString())
        }.getOrNull()

        if (!rawWebViewCookies.isNullOrBlank()) {
            rawWebViewCookies.split(";").forEach { pair ->
                val parts = pair.trim().split("=", limit = 2)
                if (parts.size == 2 && parts[0].isNotBlank()) {
                    Cookie.Builder()
                        .name(parts[0].trim())
                        .value(parts[1].trim())
                        .domain(url.host)
                        .build()
                        .let { result.add(it) }
                }
            }
        }

        val memCookies = memoryStore[url.host].orEmpty().filter { it.expiresAt >= now }
        for (cookie in memCookies) {
            if (result.none { it.name == cookie.name }) {
                result.add(cookie)
            }
        }
        return result
    }
}

class AmazonDirectService(
    private val client: OkHttpClient = defaultOkHttpClient(),
) {

    companion object {
        private const val BASE_URL = "https://www.amazon.com"
        const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun defaultOkHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .cookieJar(WebViewSyncedCookieJar())
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }

        fun asinFallbackImageUrl(asin: String): String? {
            val clean = asin.trim().uppercase()
            if (!Regex("^[A-Z0-9]{10}$").matches(clean)) return null
            return "https://m.media-amazon.com/images/P/$clean.01._SCLZZZZZZZ_.jpg"
        }

        fun secondaryAsinFallbackImageUrl(asin: String): String? {
            val clean = asin.trim().uppercase()
            if (!Regex("^[A-Z0-9]{10}$").matches(clean)) return null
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
    }

    suspend fun searchDeals(
        query: String,
        minDiscountPercent: Int,
        filterByDiscountOnAmazon: Boolean = true,
        maxPages: Int = 1,
        onProgress: (String) -> Unit = {},
    ): AmazonFetchResult<List<AmazonProductListing>> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim().ifBlank { "board games" }
        val encoded = URLEncoder.encode(cleanQuery, StandardCharsets.UTF_8.name())
        val usePctFilter = filterByDiscountOnAmazon && minDiscountPercent >= 5
        val pctUrl = "$BASE_URL/s?k=$encoded&pct-off=${minDiscountPercent.coerceIn(5, 90)}-99"
        val fallbackBaseUrl = "$BASE_URL/s?k=$encoded"

        val totalPages = maxPages.coerceIn(1, 5)
        val combined = LinkedHashMap<String, AmazonProductListing>()
        var activeBaseUrl = if (usePctFilter) pctUrl else fallbackBaseUrl
        var lastError: AmazonFetchResult.Error? = null

        for (page in 1..totalPages) {
            onProgress("Loading page $page/$totalPages…")
            val pageUrl = if (page == 1) activeBaseUrl else "$activeBaseUrl&page=$page"
            when (val pageResult = executeGet(pageUrl)) {
                is AmazonFetchResult.CaptchaRequired -> {
                    if (page == 1 && usePctFilter && activeBaseUrl != fallbackBaseUrl) {
                        onProgress("Retrying unfiltered page 1…")
                        when (val fallbackResult = executeGet(fallbackBaseUrl)) {
                            is AmazonFetchResult.Success -> {
                                activeBaseUrl = fallbackBaseUrl
                                val fallbackParsed = parseSearchHtml(fallbackResult.data, cleanQuery)
                                fallbackParsed.forEach { combined.putIfAbsent(it.asin, it) }
                                if (fallbackParsed.isEmpty()) break
                                continue
                            }
                            is AmazonFetchResult.CaptchaRequired -> {
                                return@withContext if (combined.isNotEmpty()) {
                                    AmazonFetchResult.Success(combined.values.toList())
                                } else {
                                    fallbackResult
                                }
                            }
                            is AmazonFetchResult.Error -> {
                                lastError = fallbackResult
                            }
                        }
                    }
                    return@withContext if (combined.isNotEmpty()) {
                        AmazonFetchResult.Success(combined.values.toList())
                    } else {
                        pageResult
                    }
                }
                is AmazonFetchResult.Error -> {
                    if (page == 1 && usePctFilter && activeBaseUrl != fallbackBaseUrl) {
                        onProgress("Retrying unfiltered page 1…")
                        when (val fallbackResult = executeGet(fallbackBaseUrl)) {
                            is AmazonFetchResult.Success -> {
                                activeBaseUrl = fallbackBaseUrl
                                val fallbackParsed = parseSearchHtml(fallbackResult.data, cleanQuery)
                                fallbackParsed.forEach { combined.putIfAbsent(it.asin, it) }
                                if (fallbackParsed.isEmpty()) break
                                continue
                            }
                            is AmazonFetchResult.CaptchaRequired -> return@withContext fallbackResult
                            is AmazonFetchResult.Error -> lastError = fallbackResult
                        }
                    } else {
                        lastError = pageResult
                    }
                    return@withContext if (combined.isNotEmpty()) {
                        AmazonFetchResult.Success(combined.values.toList())
                    } else {
                        lastError ?: pageResult
                    }
                }
                is AmazonFetchResult.Success -> {
                    var parsed = parseSearchHtml(pageResult.data, cleanQuery)
                    if (page == 1 && usePctFilter && activeBaseUrl != fallbackBaseUrl && parsed.size < 4) {
                        onProgress("Expanding unfiltered search…")
                        when (val fallbackResult = executeGet(fallbackBaseUrl)) {
                            is AmazonFetchResult.Success -> {
                                val broadParsed = parseSearchHtml(fallbackResult.data, cleanQuery)
                                if (parsed.isEmpty()) {
                                    activeBaseUrl = fallbackBaseUrl
                                    parsed = broadParsed
                                } else {
                                    val merged = LinkedHashMap<String, AmazonProductListing>()
                                    parsed.forEach { merged[it.asin] = it }
                                    broadParsed.forEach { merged.putIfAbsent(it.asin, it) }
                                    parsed = merged.values.toList()
                                    if (broadParsed.size > parsed.size / 2) {
                                        activeBaseUrl = fallbackBaseUrl
                                    }
                                }
                            }
                            is AmazonFetchResult.CaptchaRequired -> {
                                if (parsed.isEmpty()) return@withContext fallbackResult
                            }
                            is AmazonFetchResult.Error -> Unit
                        }
                    }
                    if (parsed.isEmpty()) break
                    var addedOnPage = 0
                    for (item in parsed) {
                        if (!combined.containsKey(item.asin)) {
                            combined[item.asin] = item
                            addedOnPage++
                        }
                    }
                    if (addedOnPage == 0) break
                }
            }
        }

        AmazonFetchResult.Success(combined.values.toList())
    }

    suspend fun fetchProductPage(
        asin: String,
        categoryQuery: String = "Tracked Item",
    ): AmazonFetchResult<AmazonProductListing> = withContext(Dispatchers.IO) {
        val cleanAsin = asin.trim().uppercase()
        val url = "$BASE_URL/dp/$cleanAsin"
        when (val response = executeGet(url)) {
            is AmazonFetchResult.CaptchaRequired -> response
            is AmazonFetchResult.Error -> response
            is AmazonFetchResult.Success -> {
                val parsed = parseProductHtml(response.data, cleanAsin, categoryQuery)
                if (parsed != null) {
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
        val url = "$BASE_URL/dp/$cleanAsin"
        when (val response = executeGet(url)) {
            is AmazonFetchResult.CaptchaRequired -> response
            is AmazonFetchResult.Error -> response
            is AmazonFetchResult.Success -> {
                val parsed = parseProductHtml(response.data, cleanAsin, categoryQuery)
                if (parsed != null) {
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

    private fun buildBrowserGetRequest(url: String): Request {
        return Request.Builder()
            .url(url)
            .header("User-Agent", MOBILE_USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cache-Control", "no-cache")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "none")
            .header("Sec-Fetch-User", "?1")
            .header("Upgrade-Insecure-Requests", "1")
            .build()
    }

    private fun isSoftBlockOrCaptcha(code: Int, body: String): Boolean {
        val lower = body.lowercase()
        return code == 503 ||
            lower.contains("validatecaptcha") ||
            lower.contains("type the characters you see in this image") ||
            lower.contains("enter the characters you see below") ||
            lower.contains("sorry, we just need to make sure you're not a robot") ||
            lower.contains("click the button below to continue shopping") ||
            (lower.contains("api-services-support@amazon.com") && body.length < 20_000) ||
            (lower.contains("bm-verify=") && body.length < 20_000) ||
            (lower.contains("http-equiv=\"refresh\"") && !lower.contains("s-search-result") && body.length < 20_000)
    }

    private suspend fun warmUpSessionIfNeeded() {
        val hasCookies = runCatching {
            client.cookieJar.loadForRequest(BASE_URL.toHttpUrl()).isNotEmpty()
        }.getOrDefault(false)
        if (!hasCookies) {
            runCatching {
                client.newCall(buildBrowserGetRequest(BASE_URL)).execute().close()
            }
        }
    }

    private suspend fun executeGet(url: String): AmazonFetchResult<String> {
        var lastResult: AmazonFetchResult<String> =
            AmazonFetchResult.Error("Unable to load page from Amazon.")
        val maxAttempts = 3

        warmUpSessionIfNeeded()

        for (attempt in 0 until maxAttempts) {
            if (attempt > 0) {
                delay(550L * attempt)
            }
            val request = buildBrowserGetRequest(url)
            val attemptResult = try {
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    val isCaptchaOrSoftBlock = isSoftBlockOrCaptcha(response.code, body)
                    when {
                        isCaptchaOrSoftBlock -> AmazonFetchResult.CaptchaRequired(url)
                        response.code == 202 || response.code == 429 || response.code >= 500 ->
                            AmazonFetchResult.Error("Amazon returned HTTP ${response.code}. Please try again.")
                        !response.isSuccessful ->
                            AmazonFetchResult.Error("Amazon returned HTTP ${response.code}. Please try again.")
                        body.isBlank() ->
                            AmazonFetchResult.Error("Empty response from Amazon.")
                        else ->
                            AmazonFetchResult.Success(body)
                    }
                }
            } catch (e: IOException) {
                AmazonFetchResult.Error("Network error connecting to Amazon: ${e.localizedMessage ?: "Unknown error"}")
            } catch (e: Exception) {
                AmazonFetchResult.Error("Error reading Amazon response: ${e.localizedMessage ?: "Unknown error"}")
            }

            if (attemptResult is AmazonFetchResult.Success) {
                return attemptResult
            }
            lastResult = attemptResult
            val shouldRetry = attemptResult is AmazonFetchResult.CaptchaRequired ||
                attemptResult is AmazonFetchResult.Error
            if (!shouldRetry || attempt == maxAttempts - 1) {
                break
            }
        }
        return lastResult
    }

    internal fun parseSearchHtml(html: String, categoryQuery: String): List<AmazonProductListing> {
        val results = mutableListOf<AmazonProductListing>()
        val seenAsins = mutableSetOf<String>()

        // Prefer canonical top-level s-search-result containers so nested data-index elements don't truncate cards.
        val sResultDivRegex = Regex(
            """<div\b[^>]*(?:data-component-type="s-search-result"[^>]*data-asin="([A-Z0-9]{10})"|data-asin="([A-Z0-9]{10})"[^>]*data-component-type="s-search-result")[^>]*>""",
        )
        val indexDivRegex = Regex(
            """<div\b[^>]*(?:data-index="\d+"[^>]*data-asin="([A-Z0-9]{10})"|data-asin="([A-Z0-9]{10})"[^>]*data-index="\d+")[^>]*>""",
        )
        val anyAsinDivRegex = Regex("""<div\b[^>]*data-asin="([A-Z0-9]{10})"[^>]*>""")

        val sResultMatches = sResultDivRegex.findAll(html).toList()
        val sResultAsins = sResultMatches.mapNotNull { m ->
            m.groupValues.drop(1).firstOrNull { it.length == 10 }
        }.toSet()
        val indexMatches = indexDivRegex.findAll(html).toList()

        val combinedCandidates = (sResultMatches + indexMatches)
            .sortedBy { it.range.first }
            .distinctBy { it.range.first }

        // Keep every canonical s-search-result container, plus top-level sibling data-index cards (depth == 0 from last canonical card)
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
                        val opens = Regex("""<div\b""", RegexOption.IGNORE_CASE).findAll(between).count()
                        val closes = Regex("""</div\s*>""", RegexOption.IGNORE_CASE).findAll(between).count()
                        opens <= closes
                    }
                }
            }
        }

        val rawMatches = filteredCandidates.ifEmpty {
            anyAsinDivRegex.findAll(html).toList()
        }
        val dedupedMatches = rawMatches
            .sortedBy { it.range.first }
            .distinctBy { m -> m.groupValues.drop(1).firstOrNull { it.length == 10 } ?: m.range.first.toString() }

        for (i in dedupedMatches.indices) {
            val match = dedupedMatches[i]
            val asin = match.groupValues.drop(1).firstOrNull { it.length == 10 } ?: continue
            if (!seenAsins.add(asin)) continue

            val startIdx = match.range.first
            val endIdx = if (i + 1 < dedupedMatches.size) {
                dedupedMatches[i + 1].range.first
            } else {
                minOf(html.length, startIdx + 64_000)
            }
            val block = html.substring(startIdx, minOf(endIdx, startIdx + 64_000))

            val rawTitle = extractFirstGroup(
                block,
                listOf(
                    Regex("""<h2[^>]*\baria-label="([^"]{4,260})"[^>]*>""", RegexOption.IGNORE_CASE),
                    Regex("""<h2[^>]*>.*?<span[^>]*>([^<]{4,260})</span>.*?</h2>""", RegexOption.DOT_MATCHES_ALL),
                    Regex("""<h2[^>]*>(.*?)</h2>""", RegexOption.DOT_MATCHES_ALL),
                    Regex("""class="[^"]*a-text-normal[^"]*"[^>]*>([^<]{4,260})</span>"""),
                    Regex("""aria-label="([^"]{4,260})"[^>]*class="[^"]*a-link-normal"""),
                ),
            )
            val title = rawTitle
                ?.replace(Regex("""<[^>]+>"""), " ")
                ?.replace(Regex("""\s+"""), " ")
                ?.decodeHtmlEntities()
                ?.trim()
                ?.takeIf { it.length >= 3 }
                ?: continue

            val imageUrl = extractSearchCardImageUrl(block, asin)

            // Extract current and strikethrough prices regardless of attribute ordering on <span ...>
            val priceMatches = Regex(
                """<span\b([^>]*\bclass\s*=\s*"[^"]*\ba-price\b[^"]*"[^>]*)>.*?<span\b[^>]*\ba-offscreen\b[^>]*>\s*(\$[\d,]+(?:\.\d{2})?)\s*</span>""",
                RegexOption.DOT_MATCHES_ALL,
            ).findAll(block).toList()

            var currentPriceCents: Int? = null
            var listPriceCents: Int? = null
            for (pm in priceMatches) {
                val attrs = pm.groupValues[1]
                val cents = parsePriceCents(pm.groupValues[2]) ?: continue
                val isStrike = attrs.contains("a-text-price", ignoreCase = true) ||
                    attrs.contains("""data-a-strike="true"""", ignoreCase = true)
                if (isStrike) {
                    if (listPriceCents == null) listPriceCents = cents
                } else {
                    if (currentPriceCents == null) currentPriceCents = cents
                }
            }

            // Fallback whole + fraction pattern
            if (currentPriceCents == null) {
                val whole = extractFirstGroup(block, listOf(Regex("""class="[^"]*\ba-price-whole\b[^"]*">([\d,]+)""")))
                val frac = extractFirstGroup(block, listOf(Regex("""class="[^"]*\ba-price-fraction\b[^"]*">(\d{2})""")))
                if (whole != null) {
                    currentPriceCents = parsePriceCents("$$whole.${frac ?: "00"}")
                }
            }

            if (currentPriceCents == null || currentPriceCents <= 0) continue

            // Fallback for "Typical: $49.99", "List: $49.99", "Was: $49.99", or standalone data-a-strike prices
            if (listPriceCents == null) {
                val fallbackListPrice = extractFirstGroup(
                    block,
                    listOf(
                        Regex("""data-a-strike="true"[^>]*>.*?(\$[\d,]+(?:\.\d{2})?)""", RegexOption.DOT_MATCHES_ALL),
                        Regex("""(?:Typical|List|Was|M\.R\.P\.|RRP)\s*:?\s*(?:<[^>]+>\s*)*(\$[\d,]+\.\d{2})""", RegexOption.IGNORE_CASE),
                    ),
                )
                listPriceCents = fallbackListPrice?.let(::parsePriceCents)?.takeIf { it > currentPriceCents }
            }

            val rating = extractFirstGroup(
                block,
                listOf(Regex("""(\d\.\d)\s+out of\s+5\s+stars""")),
            )?.toFloatOrNull()

            val reviewCount = extractFirstGroup(
                block,
                listOf(Regex("""aria-label="([\d,]+)\s+ratings?"""")),
            )?.replace(",", "")?.toIntOrNull()

            val dealBadge = extractFirstGroup(
                block,
                listOf(
                    Regex("""(Limited time deal)""", RegexOption.IGNORE_CASE),
                    Regex("""(Save \d+%)""", RegexOption.IGNORE_CASE),
                ),
            )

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

    internal fun parseProductHtml(
        html: String,
        asin: String,
        categoryQuery: String,
    ): AmazonProductListing? {
        val title = extractFirstGroup(
            html,
            listOf(
                Regex("""id="productTitle"[^>]*>\s*([^<]{3,280})\s*</span>""", RegexOption.DOT_MATCHES_ALL),
                Regex("""<meta\s+name="title"\s+content="Amazon\.com\s*:\s*([^"]{3,260})""""),
                Regex("""<title>Amazon\.com\s*:\s*([^<]{3,260})</title>"""),
            ),
        )?.decodeHtmlEntities()?.trim() ?: "Amazon Product $asin"

        val imageUrl = extractProductPageImageUrl(html, asin)

        val currentPriceCents = extractFirstGroup(
            html,
            listOf(
                Regex("""class="[^"]*priceToPay[^"]*"[^>]*>.*?<span class="a-offscreen">(\$[\d,]+\.\d{2})</span>""", RegexOption.DOT_MATCHES_ALL),
                Regex("""id="corePrice[^"]*"[^>]*>.*?<span class="a-price[^"]*"[^>]*>.*?<span class="a-offscreen">(\$[\d,]+\.\d{2})</span>""", RegexOption.DOT_MATCHES_ALL),
                Regex("""id="priceblock_ourprice"[^>]*>(\$[\d,]+\.\d{2})"""),
                Regex("""id="priceblock_dealprice"[^>]*>(\$[\d,]+\.\d{2})"""),
                Regex(""""priceAmount":([\d.]+)"""),
            ),
        )?.let { raw ->
            if (raw.startsWith("$")) parsePriceCents(raw) else raw.toDoubleOrNull()?.let { (it * 100).roundToInt() }
        } ?: return null

        val listPriceCents = extractFirstGroup(
            html,
            listOf(
                Regex("""class="[^"]*basisPrice[^"]*"[^>]*>.*?<span class="a-offscreen">(\$[\d,]+\.\d{2})</span>""", RegexOption.DOT_MATCHES_ALL),
                Regex("""List Price:\s*<[^>]+>\s*(\$[\d,]+\.\d{2})""", RegexOption.IGNORE_CASE),
                Regex("""class="a-price a-text-price[^"]*"[^>]*>.*?<span class="a-offscreen">(\$[\d,]+\.\d{2})</span>""", RegexOption.DOT_MATCHES_ALL),
            ),
        )?.let(::parsePriceCents)

        val rating = extractFirstGroup(
            html,
            listOf(Regex("""(\d\.\d)\s+out of\s+5\s+stars""")),
        )?.toFloatOrNull()

        val reviewCount = extractFirstGroup(
            html,
            listOf(Regex("""id="acrCustomerReviewText"[^>]*>([\d,]+)\s+ratings?""")),
        )?.replace(",", "")?.toIntOrNull()

        val dealBadge = extractFirstGroup(
            html,
            listOf(
                Regex("""(Lowest price in \d+ days)""", RegexOption.IGNORE_CASE),
                Regex("""id="dealBadgeSupportingText"[^>]*>([^<]{3,60})<"""),
                Regex("""(Limited time deal)""", RegexOption.IGNORE_CASE),
            ),
        )?.trim()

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

    private fun extractSearchCardImageUrl(block: String, asin: String): String? {
        val imgTags = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
            .findAll(block)
            .map { it.value }
            .toList()

        // 1. Prefer tags explicitly marked as s-image / product image regardless of attribute order
        val primaryImgs = imgTags.filter { tag ->
            tag.contains("s-image", ignoreCase = true) ||
                tag.contains("s-product-image", ignoreCase = true)
        }
        for (tag in primaryImgs) {
            extractImageFromImgTag(tag)?.let { return it }
        }

        // 2. Check <picture><source srcset="..."> elements used on mobile product cards
        val sourceTags = Regex("""<source\b[^>]*>""", RegexOption.IGNORE_CASE)
            .findAll(block)
            .map { it.value }
            .toList()
        for (tag in sourceTags) {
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
        val directMedia = Regex(
            """((?:https?:)?//(?:m\.media-amazon\.com|images-[a-z]{2}\.ssl-images-amazon\.com|ecx\.images-amazon\.com)(?:/images/W/[^/"'\s\\<>]+)?/images/[IP]/[^"'\s\\<>)]+?\.(?:jpg|jpeg|png|webp)[^"'\s\\<>)]*)""",
            RegexOption.IGNORE_CASE,
        ).find(unescapedBlock)?.groupValues?.getOrNull(1)
        normalizeImageUrl(directMedia)?.let { return it }

        val bgImage = Regex(
            """background-image\s*:\s*url\(\s*['"]?([^'")]+)['"]?\s*\)""",
            RegexOption.IGNORE_CASE,
        ).find(unescapedBlock)?.groupValues?.getOrNull(1)
        normalizeImageUrl(bgImage)?.let { return it }

        return asinFallbackImageUrl(asin)
    }

    private fun extractProductPageImageUrl(html: String, asin: String): String? {
        val imgTags = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .map { it.value }
            .toList()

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
        val jsonPatterns = listOf(
            Regex(""""hiRes"\s*:\s*"((?:https?:)?//[^"]+)""""),
            Regex("""\\"hiRes\\"\s*:\s*\\"((?:https?:)?//[^"\\]+)\\""""),
            Regex(""""large"\s*:\s*"((?:https?:)?//[^"]+)""""),
            Regex("""\\"large\\"\s*:\s*\\"((?:https?:)?//[^"\\]+)\\""""),
            Regex(""""mainUrl"\s*:\s*"((?:https?:)?//[^"]+)""""),
            Regex("""\\"mainUrl\\"\s*:\s*\\"((?:https?:)?//[^"\\]+)\\""""),
            Regex(""""thumb"\s*:\s*"((?:https?:)?//[^"]+)""""),
        )
        for (pattern in jsonPatterns) {
            val match = pattern.find(html)?.groupValues?.getOrNull(1)
            normalizeImageUrl(match)?.let { return it }
        }

        // 3. OpenGraph / Twitter image meta tags
        val metaOg = extractFirstGroup(
            html,
            listOf(
                Regex("""<meta\b[^>]*property=["']og:image["'][^>]*content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
                Regex("""<meta\b[^>]*content=["']([^"']+)["'][^>]*property=["']og:image["']""", RegexOption.IGNORE_CASE),
            ),
        )
        normalizeImageUrl(metaOg)?.let { return it }

        // 4. General fallback to first Amazon product media URL (/images/I/ or /images/P/)
        val mediaMatches = Regex(
            """((?:https?:)?//(?:m\.media-amazon\.com|images-na\.ssl-images-amazon\.com|ecx\.images-amazon\.com)(?:/images/W/[^/"'\s\\<>]+)?/images/[IP]/[^"'\s\\<>]+?\.(?:jpg|jpeg|png|webp))""",
            RegexOption.IGNORE_CASE,
        ).findAll(html)
        for (m in mediaMatches) {
            normalizeImageUrl(m.groupValues[1])?.let { return it }
        }

        return asinFallbackImageUrl(asin)
    }

    private fun extractSrcSetUrl(tag: String): String? {
        for (attr in listOf("srcset", "data-srcset")) {
            val regex = Regex("""\b${Regex.escape(attr)}\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
            val match = regex.find(tag)
            val rawSet = match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?: match?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }
                ?: continue
            val candidates = rawSet.split(",")
                .mapNotNull { entry ->
                    val token = entry.trim().split(Regex("""\s+""")).firstOrNull()
                    normalizeImageUrl(token)
                }
            if (candidates.isNotEmpty()) {
                return candidates.last()
            }
        }
        return null
    }

    private fun extractImageFromImgTag(imgTag: String): String? {
        // Prefer high-res & lazy-load attributes before falling back to src
        val singleAttrNames = listOf("data-old-hires", "data-src", "data-image-src", "data-a-image-source", "src")
        for (attr in singleAttrNames) {
            val regex = Regex("""\b${Regex.escape(attr)}\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
            val match = regex.find(imgTag)
            val raw = match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                ?: match?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }
            normalizeImageUrl(raw)?.let { return it }
        }

        // Parse srcset / data-srcset (pick the highest-resolution candidate, or first valid candidate)
        extractSrcSetUrl(imgTag)?.let { return it }

        // Parse data-a-dynamic-image JSON map (contains {"https://...":[w,h], ...})
        val dynMatch = Regex("""\bdata-a-dynamic-image\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
            .find(imgTag)
        val dynRaw = dynMatch?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
            ?: dynMatch?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }
        if (!dynRaw.isNullOrBlank()) {
            val unescaped = dynRaw.replace("&quot;", "\"").replace("&amp;", "&")
            val firstDynUrl = Regex("""((?:https?:)?//[^"'\s]+\.(?:jpg|jpeg|png|webp)[^"'\s]*)""", RegexOption.IGNORE_CASE)
                .find(unescaped)
                ?.groupValues
                ?.getOrNull(1)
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

    private fun parsePriceCents(raw: String): Int? {
        val cleaned = raw.replace("$", "").replace(",", "").trim()
        val dollars = cleaned.toDoubleOrNull() ?: return null
        return (dollars * 100.0).roundToInt()
    }

    private fun String.decodeHtmlEntities(): String {
        return this
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
    }
}
