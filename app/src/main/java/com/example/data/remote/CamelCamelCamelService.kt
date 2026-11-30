package com.example.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.math.roundToInt

data class CamelHistoryPoint(
    val timestampMs: Long,
    val priceCents: Int,
)

data class CamelProductHistory(
    val asin: String,
    val title: String?,
    val currentPriceCents: Int?,
    val averagePriceCents: Int?,
    val lowestPriceCents: Int?,
    val highestPriceCents: Int?,
    val historyPoints: List<CamelHistoryPoint>,
)

data class CamelTopDropItem(
    val asin: String,
    val title: String,
    val currentPriceCents: Int,
    val averagePriceCents: Int?,
    val dropPercent: Int?,
    val imageUrl: String?,
)

class CamelCamelCamelService(
    private val client: OkHttpClient,
) {

    companion object {
        private const val CAMEL_BASE = "https://camelcamelcamel.com"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }

    suspend fun fetchProductHistory(asin: String): AmazonFetchResult<CamelProductHistory> =
        withContext(Dispatchers.IO) {
            val cleanAsin = asin.trim().uppercase()
            val url = "$CAMEL_BASE/product/$cleanAsin"
            when (val res = executeGet(url)) {
                is AmazonFetchResult.CaptchaRequired -> res
                is AmazonFetchResult.Error -> res
                is AmazonFetchResult.Success -> {
                    val parsed = parseCamelProductHtml(res.data, cleanAsin)
                    if (parsed != null) {
                        AmazonFetchResult.Success(parsed)
                    } else {
                        AmazonFetchResult.Error("No CamelCamelCamel price history available for $cleanAsin.")
                    }
                }
            }
        }

    suspend fun fetchTopDrops(
        query: String? = null,
        minDiscountPercent: Int = 20,
    ): AmazonFetchResult<List<CamelTopDropItem>> = withContext(Dispatchers.IO) {
        // CamelCamelCamel public Top Drops RSS feed + HTML fallback
        val feedUrl = "$CAMEL_BASE/top_drops/feed?t=relative&i=1&d=${minDiscountPercent.coerceIn(5, 90)}"
        when (val res = executeGet(feedUrl)) {
            is AmazonFetchResult.Success -> {
                val parsed = parseTopDropsRss(res.data, query)
                if (parsed.isNotEmpty()) {
                    AmazonFetchResult.Success(parsed)
                } else {
                    // Fallback to HTML top drops page
                    when (val htmlRes = executeGet("$CAMEL_BASE/top_drops")) {
                        is AmazonFetchResult.Success -> AmazonFetchResult.Success(parseTopDropsHtml(htmlRes.data, query))
                        is AmazonFetchResult.CaptchaRequired -> htmlRes
                        is AmazonFetchResult.Error -> htmlRes
                    }
                }
            }
            is AmazonFetchResult.CaptchaRequired -> res
            is AmazonFetchResult.Error -> res
        }
    }

    private fun executeGet(url: String): AmazonFetchResult<String> {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val isChallenge = response.code == 403 || response.code == 503 ||
                    body.contains("cf-browser-verification", ignoreCase = true) ||
                    body.contains("Just a moment...", ignoreCase = true) ||
                    body.contains("g-recaptcha", ignoreCase = true)

                when {
                    isChallenge -> AmazonFetchResult.CaptchaRequired(url)
                    !response.isSuccessful -> AmazonFetchResult.Error("CamelCamelCamel returned HTTP ${response.code}.")
                    body.isBlank() -> AmazonFetchResult.Error("Empty response from CamelCamelCamel.")
                    else -> AmazonFetchResult.Success(body)
                }
            }
        } catch (e: Exception) {
            AmazonFetchResult.Error("CamelCamelCamel network error: ${e.localizedMessage ?: "Unknown"}")
        }
    }

    internal fun parseCamelProductHtml(html: String, asin: String): CamelProductHistory? {
        val title = Regex("""<meta\s+property="og:title"\s+content="([^"]+)"""")
            .find(html)?.groupValues?.getOrNull(1)?.trim()
            ?: Regex("""<h1[^>]*>([^<]{3,240})</h1>""").find(html)?.groupValues?.getOrNull(1)?.trim()

        // CamelCamelCamel renders product stats rows: Current, Highest, Lowest, Average
        val currentPrice = extractStatPrice(html, "Current")
        val highestPrice = extractStatPrice(html, "Highest")
        val lowestPrice = extractStatPrice(html, "Lowest")
        val averagePrice = extractStatPrice(html, "Average")

        // Also parse embedded chart timestamp/price pairs if present in JS script blocks
        // e.g. [1700000000000, 29.99] or [1700000000, 29.99]
        val pairRegex = Regex("""\[\s*(1\d{9}(?:\d{3})?)\s*,\s*(\d+(?:\.\d{1,2})?)\s*]""")
        val points = pairRegex.findAll(html).mapNotNull { match ->
            val rawTs = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
            val tsMs = if (rawTs < 10_000_000_000L) rawTs * 1000L else rawTs
            val dollars = match.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
            val cents = (dollars * 100.0).roundToInt()
            if (cents > 0) CamelHistoryPoint(timestampMs = tsMs, priceCents = cents) else null
        }.distinctBy { it.timestampMs }.sortedBy { it.timestampMs }.toList().takeLast(60)

        if (currentPrice == null && averagePrice == null && lowestPrice == null && highestPrice == null && points.isEmpty()) {
            return null
        }

        val derivedAvg = averagePrice ?: points.takeIf { it.isNotEmpty() }?.map { it.priceCents }?.average()?.roundToInt()
        val derivedLow = lowestPrice ?: points.minOfOrNull { it.priceCents }
        val derivedHigh = highestPrice ?: points.maxOfOrNull { it.priceCents }

        return CamelProductHistory(
            asin = asin,
            title = title,
            currentPriceCents = currentPrice ?: points.lastOrNull()?.priceCents,
            averagePriceCents = derivedAvg,
            lowestPriceCents = derivedLow,
            highestPriceCents = derivedHigh,
            historyPoints = points,
        )
    }

    internal fun parseTopDropsRss(xml: String, queryFilter: String?): List<CamelTopDropItem> {
        val itemRegex = Regex("""<item>(.*?)</item>""", RegexOption.DOT_MATCHES_ALL)
        val filterTokens = queryFilter?.trim()?.lowercase()?.split(" ")?.filter { it.length >= 3 }.orEmpty()

        return itemRegex.findAll(xml).mapNotNull { match ->
            val block = match.groupValues[1]
            val rawTitle = Regex("""<title><!\[CDATA\[(.*?)]]></title>|<title>(.*?)</title>""", RegexOption.DOT_MATCHES_ALL)
                .find(block)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }?.trim()
                ?: return@mapNotNull null

            val link = Regex("""<link>(.*?)</link>""").find(block)?.groupValues?.getOrNull(1).orEmpty()
            val asin = Regex("""/product/([A-Z0-9]{10})""", RegexOption.IGNORE_CASE)
                .find(link)?.groupValues?.getOrNull(1)?.uppercase()
                ?: return@mapNotNull null

            val desc = Regex("""<description><!\[CDATA\[(.*?)]]></description>|<description>(.*?)</description>""", RegexOption.DOT_MATCHES_ALL)
                .find(block)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }.orEmpty()

            if (filterTokens.isNotEmpty() && filterTokens.none { rawTitle.contains(it, ignoreCase = true) || desc.contains(it, ignoreCase = true) }) {
                return@mapNotNull null
            }

            val priceMatches = Regex("""\$(\d[\d,]*\.\d{2})""").findAll(rawTitle + " " + desc)
                .mapNotNull { parsePriceCents(it.groupValues[1]) }
                .toList()

            val currentCents = priceMatches.firstOrNull() ?: return@mapNotNull null
            val avgCents = priceMatches.getOrNull(1)
            val pct = Regex("""(\d{1,2})%""").find(rawTitle + " " + desc)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val imageUrl = Regex("""src="(https://[^"]+)"""").find(desc)?.groupValues?.getOrNull(1)

            val cleanTitle = rawTitle.replace(Regex("""\s*-\s*\$[\d,.]+.*$"""), "").trim()

            CamelTopDropItem(
                asin = asin,
                title = cleanTitle.ifBlank { rawTitle },
                currentPriceCents = currentCents,
                averagePriceCents = avgCents,
                dropPercent = pct,
                imageUrl = imageUrl,
            )
        }.toList()
    }

    internal fun parseTopDropsHtml(html: String, queryFilter: String?): List<CamelTopDropItem> {
        val rowRegex = Regex("""href="/product/([A-Z0-9]{10})[^"]*"[^>]*>([^<]{4,200})</a>""", RegexOption.IGNORE_CASE)
        val filterTokens = queryFilter?.trim()?.lowercase()?.split(" ")?.filter { it.length >= 3 }.orEmpty()
        val seen = mutableSetOf<String>()

        return rowRegex.findAll(html).mapNotNull { match ->
            val asin = match.groupValues[1].uppercase()
            if (!seen.add(asin)) return@mapNotNull null
            val title = match.groupValues[2].trim()
            if (filterTokens.isNotEmpty() && filterTokens.none { title.contains(it, ignoreCase = true) }) {
                return@mapNotNull null
            }
            val start = match.range.first
            val slice = html.substring(maxOf(0, start - 500), minOf(html.length, start + 1200))
            val prices = Regex("""\$(\d[\d,]*\.\d{2})""").findAll(slice)
                .mapNotNull { parsePriceCents(it.groupValues[1]) }
                .toList()
            val current = prices.firstOrNull() ?: return@mapNotNull null
            val avg = prices.getOrNull(1)
            val pct = Regex("""(\d{1,2})%""").find(slice)?.groupValues?.getOrNull(1)?.toIntOrNull()
            CamelTopDropItem(
                asin = asin,
                title = title,
                currentPriceCents = current,
                averagePriceCents = avg,
                dropPercent = pct,
                imageUrl = null,
            )
        }.toList()
    }

    private fun extractStatPrice(html: String, label: String): Int? {
        val pattern = Regex(
            """$label\s*(?:<[^>]+>\s*)*\$(\d[\d,]*\.\d{2})""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        return pattern.find(html)?.groupValues?.getOrNull(1)?.let(::parsePriceCents)
    }

    private fun parsePriceCents(raw: String): Int? {
        val cleaned = raw.replace("$", "").replace(",", "").trim()
        val dollars = cleaned.toDoubleOrNull() ?: return null
        return (dollars * 100.0).roundToInt()
    }
}
