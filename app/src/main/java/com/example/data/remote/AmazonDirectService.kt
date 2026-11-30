package com.example.data.remote

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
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
    val amazonTypicalPriceCents: Int?,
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
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun defaultOkHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .cookieJar(WebViewSyncedCookieJar())
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }
    }

    suspend fun searchDeals(
        query: String,
        minDiscountPercent: Int,
        filterByDiscountOnAmazon: Boolean = true,
    ): AmazonFetchResult<List<AmazonProductListing>> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim().ifBlank { "board games" }
        val encoded = URLEncoder.encode(cleanQuery, StandardCharsets.UTF_8.name())
        val searchUrl = if (filterByDiscountOnAmazon && minDiscountPercent >= 5) {
            "$BASE_URL/s?k=$encoded&pct-off=${minDiscountPercent.coerceIn(5, 90)}-99"
        } else {
            "$BASE_URL/s?k=$encoded"
        }

        val primaryResult = executeGet(searchUrl)
        when (primaryResult) {
            is AmazonFetchResult.CaptchaRequired -> return@withContext primaryResult
            is AmazonFetchResult.Error -> return@withContext primaryResult
            is AmazonFetchResult.Success -> {
                var parsed = parseSearchHtml(primaryResult.data, cleanQuery)
                // If Amazon's pct-off filter returns empty, retry general keyword search so local verifier can inspect deals
                if (parsed.isEmpty() && filterByDiscountOnAmazon && minDiscountPercent >= 5) {
                    val fallbackUrl = "$BASE_URL/s?k=$encoded"
                    when (val fallbackResult = executeGet(fallbackUrl)) {
                        is AmazonFetchResult.Success -> {
                            parsed = parseSearchHtml(fallbackResult.data, cleanQuery)
                        }
                        is AmazonFetchResult.CaptchaRequired -> return@withContext fallbackResult
                        is AmazonFetchResult.Error -> Unit
                    }
                }
                AmazonFetchResult.Success(parsed)
            }
        }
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

    private fun executeGet(url: String): AmazonFetchResult<String> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cache-Control", "no-cache")
            .header("Upgrade-Insecure-Requests", "1")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val looksLikeCaptcha = response.code == 503 ||
                    body.contains("validateCaptcha", ignoreCase = true) ||
                    body.contains("Type the characters you see in this image", ignoreCase = true) ||
                    body.contains("Sorry, we just need to make sure you're not a robot", ignoreCase = true)

                if (looksLikeCaptcha) {
                    AmazonFetchResult.CaptchaRequired(url)
                } else if (!response.isSuccessful) {
                    AmazonFetchResult.Error("Amazon returned HTTP ${response.code}. Please try again.")
                } else if (body.isBlank()) {
                    AmazonFetchResult.Error("Empty response from Amazon.")
                } else {
                    AmazonFetchResult.Success(body)
                }
            }
        } catch (e: Exception) {
            AmazonFetchResult.Error("Network error connecting to Amazon: ${e.localizedMessage ?: "Unknown error"}")
        }
    }

    internal fun parseSearchHtml(html: String, categoryQuery: String): List<AmazonProductListing> {
        val results = mutableListOf<AmazonProductListing>()
        val seenAsins = mutableSetOf<String>()

        // Split by search result containers carrying data-asin
        val cardSplitRegex = Regex("""data-asin="([A-Z0-9]{10})"[^>]*data-component-type="s-search-result"""")
        val altCardRegex = Regex("""data-asin="([A-Z0-9]{10})"[^>]*data-index="\d+"""")

        val matches = cardSplitRegex.findAll(html).toList().ifEmpty {
            altCardRegex.findAll(html).toList()
        }

        for (i in matches.indices) {
            val match = matches[i]
            val asin = match.groupValues[1]
            if (!seenAsins.add(asin)) continue

            val startIdx = match.range.first
            val endIdx = if (i + 1 < matches.size) {
                matches[i + 1].range.first
            } else {
                minOf(html.length, startIdx + 24_000)
            }
            val block = html.substring(startIdx, minOf(endIdx, startIdx + 24_000))

            val title = extractFirstGroup(
                block,
                listOf(
                    Regex("""<h2[^>]*>.*?<span[^>]*>([^<]{4,220})</span>.*?</h2>""", RegexOption.DOT_MATCHES_ALL),
                    Regex("""class="[^"]*a-text-normal[^"]*"[^>]*>([^<]{4,220})</span>"""),
                    Regex("""aria-label="([^"]{4,220})"[^>]*class="[^"]*a-link-normal"""),
                ),
            )?.decodeHtmlEntities()?.trim() ?: continue

            val imageUrl = extractFirstGroup(
                block,
                listOf(
                    Regex("""<img[^>]*class="[^"]*s-image[^"]*"[^>]*src="(https://[^"]+)""""),
                    Regex("""src="(https://m\.media-amazon\.com/images/I/[^"]+)""""),
                ),
            )

            // Extract current price (first non-strikethrough a-price > a-offscreen)
            val priceMatches = Regex("""<span class="a-price([^"]*)"[^>]*>.*?<span class="a-offscreen">(\$[\d,]+\.\d{2})</span>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(block)
                .toList()

            var currentPriceCents: Int? = null
            var listPriceCents: Int? = null
            for (pm in priceMatches) {
                val classes = pm.groupValues[1]
                val cents = parsePriceCents(pm.groupValues[2]) ?: continue
                if (classes.contains("a-text-price")) {
                    if (listPriceCents == null) listPriceCents = cents
                } else {
                    if (currentPriceCents == null) currentPriceCents = cents
                }
            }

            // Fallback whole + fraction pattern
            if (currentPriceCents == null) {
                val whole = extractFirstGroup(block, listOf(Regex("""class="a-price-whole">([\d,]+)""")))
                val frac = extractFirstGroup(block, listOf(Regex("""class="a-price-fraction">(\d{2})""")))
                if (whole != null) {
                    currentPriceCents = parsePriceCents("$$whole.${frac ?: "00"}")
                }
            }

            if (currentPriceCents == null || currentPriceCents <= 0) continue

            val typicalPriceCents = extractFirstGroup(
                block,
                listOf(Regex("""Typical(?:\s+price)?:\s*<[^>]+>\s*(\$[\d,]+\.\d{2})""", RegexOption.IGNORE_CASE)),
            )?.let(::parsePriceCents)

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
                    amazonTypicalPriceCents = typicalPriceCents ?: listPriceCents,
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

        val imageUrl = extractFirstGroup(
            html,
            listOf(
                Regex("""id="landingImage"[^>]*data-old-hires="(https://[^"]+)""""),
                Regex("""id="landingImage"[^>]*src="(https://[^"]+)""""),
                Regex(""""hiRes":"(https://m\.media-amazon\.com/images/I/[^"]+)""""),
                Regex("""src="(https://m\.media-amazon\.com/images/I/[^"]+\._AC_[^"]+)""""),
            ),
        )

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

        val typicalPriceCents = extractFirstGroup(
            html,
            listOf(
                Regex("""Typical(?:\s+price)?:\s*(?:<[^>]+>\s*)*(\$[\d,]+\.\d{2})""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
                Regex("""Was:\s*(?:<[^>]+>\s*)*(\$[\d,]+\.\d{2})""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
                Regex(""""medianPrice":\s*([\d.]+)"""),
                Regex(""""typicalPrice":\s*([\d.]+)"""),
            ),
        )?.let { raw ->
            if (raw.startsWith("$")) parsePriceCents(raw) else raw.toDoubleOrNull()?.let { (it * 100).roundToInt() }
        }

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
            amazonTypicalPriceCents = typicalPriceCents ?: listPriceCents,
            rating = rating,
            reviewCount = reviewCount,
            dealBadge = dealBadge,
            categoryQuery = categoryQuery,
        )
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
