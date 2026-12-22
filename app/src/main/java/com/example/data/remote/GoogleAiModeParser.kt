package com.example.data.remote

import com.example.domain.DiscountVerifier
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLEncoder
import kotlin.math.roundToInt

@Serializable
data class GoogleAiModeJsonPayload(
    val asin: String? = null,
    val averagePriceUsd: Double? = null,
    val avgPriceUsd: Double? = null,
    val typicalPriceUsd: Double? = null,
    val lowestPriceUsd: Double? = null,
    val lowPriceUsd: Double? = null,
    val highestPriceUsd: Double? = null,
    val highPriceUsd: Double? = null,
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
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val JSON_OBJECT_REGEX = Regex("""\{[^{}]{15,950}\}""")

    private val AVG_LABELS = listOf(
        "average price",
        "avg price",
        "avg. price",
        "typical price",
        "usually sells for",
        "typically sells for",
        "average of",
        "median price",
        "average:",
        "avg:",
    )
    private val LOW_LABELS = listOf(
        "all-time low",
        "lowest price",
        "lowest ever",
        "low price",
        "as low as",
        "historical low",
        "lowest:",
        "low:",
    )
    private val HIGH_LABELS = listOf(
        "all-time high",
        "highest price",
        "highest ever",
        "high price",
        "peaked at",
        "high of",
        "historical high",
        "highest:",
        "high:",
    )

    private val AVG_PATTERNS = AVG_LABELS.map(::compileLabelRegex)
    private val LOW_PATTERNS = LOW_LABELS.map(::compileLabelRegex)
    private val HIGH_PATTERNS = HIGH_LABELS.map(::compileLabelRegex)

    private fun compileLabelRegex(label: String): Regex {
        return Regex("""(?i)${Regex.escape(label)}[^$\n]{0,28}(?<![A-Z]{2})(?<![€£¥])\$(\d{1,4}(?:,\d{3})*(?:\.\d{1,2})?)""")
    }

    fun buildSearchPrompt(asin: String, title: String, currentPriceCents: Int): String {
        val shortTitle = title.replace(WHITESPACE_REGEX, " ").trim().take(70)
        val priceText = if (currentPriceCents > 0) DiscountVerifier.formatPrice(currentPriceCents) else "current price"
        return "Amazon US NEW single-unit price history for ASIN $asin ($shortTitle, $priceText) from CamelCamelCamel or Keepa. " +
            "$PROMPT_MARKER using real USD numbers (> 0): " +
            """{"asin":"$asin","averagePriceUsd":0,"lowestPriceUsd":0,"highestPriceUsd":0,"summary":"1 sentence"}"""
    }

    fun buildGoogleAiModeUrl(asin: String, title: String, currentPriceCents: Int): String {
        val encoded = URLEncoder.encode(buildSearchPrompt(asin, title, currentPriceCents), "UTF-8")
        return "https://www.google.com/search?udm=50&q=$encoded"
    }

    fun parseFromPageText(
        pageText: String,
        expectedAsin: String,
        expectedCurrentPriceCents: Int? = null,
    ): GoogleAiModeSearchResult? {
        if (pageText.isBlank()) return null

        val normalizedExpectedAsin = expectedAsin.trim().uppercase()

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
        val jsonCandidates = JSON_OBJECT_REGEX
            .findAll(candidateText)
            .map { it.value }
            .toList()
            .asReversed()

        for (raw in jsonCandidates) {
            val cleaned = raw
                .replace("“", "\"")
                .replace("”", "\"")
                .replace("’", "'")
                .replace("&#34;", "\"")
                .replace("&#36;", "$")
            val parsed = runCatching { json.decodeFromString<GoogleAiModeJsonPayload>(cleaned) }.getOrNull()
                ?: continue

            // Reject JSON explicitly tagged with a different 10-char ASIN
            val payloadAsin = parsed.asin?.trim()?.uppercase()?.takeIf { it.length == 10 }
            if (payloadAsin != null && payloadAsin != normalizedExpectedAsin) {
                continue
            }

            val rawAvg = parsed.averagePriceUsd ?: parsed.avgPriceUsd ?: parsed.typicalPriceUsd
            val avgCents = dollarsToValidCents(rawAvg) ?: continue
            if (!isPlausibleRelativeToCurrent(avgCents, expectedCurrentPriceCents)) {
                continue
            }

            val rawLow = parsed.lowestPriceUsd ?: parsed.lowPriceUsd
            val rawHigh = parsed.highestPriceUsd ?: parsed.highPriceUsd
            val (sanitizedLow, sanitizedHigh) = sanitizeBounds(
                avgCents = avgCents,
                lowCents = dollarsToValidCents(rawLow),
                highCents = dollarsToValidCents(rawHigh),
                currentPriceCents = expectedCurrentPriceCents,
            )

            return GoogleAiModeSearchResult(
                asin = payloadAsin ?: normalizedExpectedAsin,
                averagePriceCents = avgCents,
                lowestPriceCents = sanitizedLow,
                highestPriceCents = sanitizedHigh,
                summary = parsed.summary
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && !it.equals("1 sentence", ignoreCase = true) },
            )
        }

        // 2. Fallback: extract labeled USD metrics if Google AI Mode answered in plain text instead of strict JSON
        val avgCents = extractLabeledPrice(candidateText, AVG_PATTERNS) ?: return null
        if (!isPlausibleRelativeToCurrent(avgCents, expectedCurrentPriceCents)) {
            return null
        }

        val (sanitizedLow, sanitizedHigh) = sanitizeBounds(
            avgCents = avgCents,
            lowCents = extractLabeledPrice(candidateText, LOW_PATTERNS),
            highCents = extractLabeledPrice(candidateText, HIGH_PATTERNS),
            currentPriceCents = expectedCurrentPriceCents,
        )

        return GoogleAiModeSearchResult(
            asin = normalizedExpectedAsin,
            averagePriceCents = avgCents,
            lowestPriceCents = sanitizedLow,
            highestPriceCents = sanitizedHigh,
            summary = "Parsed from Google Search AI Mode.",
        )
    }

    private fun dollarsToValidCents(dollars: Double?): Int? {
        if (dollars == null || !dollars.isFinite() || dollars <= 0.5) return null
        return runCatching {
            BigDecimal.valueOf(dollars)
                .multiply(BigDecimal(100))
                .setScale(0, RoundingMode.HALF_UP)
                .intValueExact()
        }.getOrNull()?.takeIf { it in 51..99_999_900 }
    }

    private fun isPlausibleRelativeToCurrent(candidateCents: Int, currentPriceCents: Int?): Boolean {
        if (currentPriceCents == null || currentPriceCents <= 0) return true
        val ratio = candidateCents.toDouble() / currentPriceCents.toDouble()
        return ratio in 0.08..12.0
    }

    private fun sanitizeBounds(
        avgCents: Int,
        lowCents: Int?,
        highCents: Int?,
        currentPriceCents: Int?,
    ): Pair<Int?, Int?> {
        val validLow = lowCents?.takeIf { low ->
            low in 51..avgCents && isPlausibleRelativeToCurrent(low, currentPriceCents)
        }
        val validHigh = highCents?.takeIf { high ->
            high >= avgCents && isPlausibleRelativeToCurrent(high, currentPriceCents)
        }
        return validLow to validHigh
    }

    private fun extractLabeledPrice(text: String, patterns: List<Regex>): Int? {
        for (regex in patterns) {
            val match = regex.find(text) ?: continue
            val value = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: continue
            val cents = dollarsToValidCents(value)
            if (cents != null) return cents
        }
        return null
    }
}
