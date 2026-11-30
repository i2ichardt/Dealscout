package com.example.data.remote

import com.example.domain.DiscountVerifier
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URLEncoder
import kotlin.math.roundToInt

@Serializable
data class GoogleAiModeJsonPayload(
    val asin: String? = null,
    val averagePriceUsd: Double? = null,
    val lowestPriceUsd: Double? = null,
    val highestPriceUsd: Double? = null,
    val isRealSale: Boolean? = null,
    val summary: String? = null,
)

data class GoogleAiModeSearchResult(
    val asin: String,
    val averagePriceCents: Int,
    val lowestPriceCents: Int?,
    val highestPriceCents: Int?,
    val summary: String?,
)

object GoogleAiModeParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private const val PROMPT_MARKER = "Reply ONLY with valid JSON"

    fun buildSearchPrompt(asin: String, title: String, currentPriceCents: Int): String {
        val shortTitle = title.replace(Regex("""\s+"""), " ").trim().take(70)
        val priceText = if (currentPriceCents > 0) DiscountVerifier.formatPrice(currentPriceCents) else "current price"
        return "Amazon US price history for ASIN $asin ($shortTitle, $priceText) from CamelCamelCamel or price trackers. " +
            "$PROMPT_MARKER using real USD numbers (> 0): " +
            """{"asin":"$asin","averagePriceUsd":0,"lowestPriceUsd":0,"highestPriceUsd":0,"summary":"1 sentence"}"""
    }

    fun buildGoogleAiModeUrl(asin: String, title: String, currentPriceCents: Int): String {
        val encoded = URLEncoder.encode(buildSearchPrompt(asin, title, currentPriceCents), "UTF-8")
        return "https://www.google.com/search?udm=50&q=$encoded"
    }

    fun parseFromPageText(pageText: String, expectedAsin: String): GoogleAiModeSearchResult? {
        if (pageText.isBlank()) return null

        // Google Search AI Mode echoes the user's query at the top of the page.
        // Prefer parsing text AFTER the echoed prompt marker when present.
        val markerIdx = pageText.indexOf(PROMPT_MARKER, ignoreCase = true)
        val candidateText = if (markerIdx >= 0) {
            val endOfTemplate = pageText.indexOf('}', startIndex = markerIdx)
            if (endOfTemplate > markerIdx) {
                pageText.substring(endOfTemplate + 1)
            } else {
                pageText.substring(markerIdx + PROMPT_MARKER.length)
            }
        } else {
            pageText
        }

        // 1. Scan all JSON-like {...} objects in candidateText from last to first
        val jsonCandidates = Regex("""\{[^{}]{15,900}\}""")
            .findAll(candidateText)
            .map { it.value }
            .toList()
            .asReversed()

        for (raw in jsonCandidates) {
            val cleaned = raw
                .replace("“", "\"")
                .replace("”", "\"")
                .replace("’", "'")
            val parsed = runCatching { json.decodeFromString<GoogleAiModeJsonPayload>(cleaned) }.getOrNull()
            if (parsed != null) {
                val avgCents = parsed.averagePriceUsd?.takeIf { it > 0.5 }?.let { (it * 100.0).roundToInt() }
                if (avgCents != null) {
                    val lowCents = parsed.lowestPriceUsd?.takeIf { it > 0.5 }?.let { (it * 100.0).roundToInt() }
                    val highCents = parsed.highestPriceUsd?.takeIf { it > 0.5 }?.let { (it * 100.0).roundToInt() }
                    return GoogleAiModeSearchResult(
                        asin = parsed.asin?.takeIf { it.length == 10 } ?: expectedAsin,
                        averagePriceCents = avgCents,
                        lowestPriceCents = lowCents,
                        highestPriceCents = highCents,
                        summary = parsed.summary?.takeIf { it.isNotBlank() && it != "1 sentence" },
                    )
                }
            }
        }

        // 2. Fallback: extract labeled USD metrics if Google AI Mode answered in plain text instead of strict JSON
        val avgCents = extractLabeledPrice(
            candidateText,
            listOf("average price", "avg price", "typical price", "average:", "avg:"),
        ) ?: return null
        val lowCents = extractLabeledPrice(
            candidateText,
            listOf("lowest price", "all-time low", "low price", "lowest:", "low:"),
        )
        val highCents = extractLabeledPrice(
            candidateText,
            listOf("highest price", "high price", "highest:", "high:"),
        )

        return GoogleAiModeSearchResult(
            asin = expectedAsin,
            averagePriceCents = avgCents,
            lowestPriceCents = lowCents,
            highestPriceCents = highCents,
            summary = "Parsed from Google Search AI Mode.",
        )
    }

    private fun extractLabeledPrice(text: String, labels: List<String>): Int? {
        for (label in labels) {
            val regex = Regex("""(?i)${Regex.escape(label)}[^$\n]{0,24}\$(\d{1,4}(?:,\d{3})*(?:\.\d{1,2})?)""")
            val match = regex.find(text) ?: continue
            val value = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
            if (value > 0.5) return (value * 100.0).roundToInt()
        }
        return null
    }
}
