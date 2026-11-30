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

        val currentPrice = extractStatPrice(html, "Current")
        val highestPrice = extractStatPrice(html, "Highest")
        val lowestPrice = extractStatPrice(html, "Lowest")
        val averagePrice = extractStatPrice(html, "Average")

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
