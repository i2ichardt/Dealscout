package com.example.domain

import com.example.data.local.PriceSnapshotEntity
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

enum class VerificationStatus(val label: String) {
    ALL_TIME_LOW("All-Time Low"),
    GENUINE_DEAL("Genuine Deal"),
    INFLATED_LIST_PRICE("Inflated List Price"),
    TRACKING_BASELINE("Tracking Baseline"),
    REGULAR_PRICE("Regular Price"),
}

data class VerifiedDealAnalysis(
    val status: VerificationStatus,
    val currentPriceCents: Int,
    val listPriceCents: Int?,
    val historicalAvgCents: Int?,
    val historicalLowCents: Int?,
    val historicalHighCents: Int?,
    val claimedDiscountPercent: Int,
    val genuineDiscountPercent: Int,
    val sampleCount: Int,
    val meetsThreshold: Boolean,
    val explanation: String,
    val historySourceLabel: String = "Local Checks",
)

object DiscountVerifier {

    fun analyze(
        currentPriceCents: Int,
        listPriceCents: Int?,
        amazonTypicalPriceCents: Int?,
        snapshots: List<PriceSnapshotEntity>,
        minDiscountPercent: Int,
        verifyAgainstHistory: Boolean,
        targetPriceCents: Int? = null,
        camelAvgCents: Int? = null,
        camelLowCents: Int? = null,
        camelHighCents: Int? = null,
    ): VerifiedDealAnalysis {
        if (currentPriceCents <= 0) {
            return VerifiedDealAnalysis(
                status = VerificationStatus.REGULAR_PRICE,
                currentPriceCents = currentPriceCents,
                listPriceCents = listPriceCents,
                historicalAvgCents = null,
                historicalLowCents = null,
                historicalHighCents = null,
                claimedDiscountPercent = 0,
                genuineDiscountPercent = 0,
                sampleCount = snapshots.size,
                meetsThreshold = false,
                explanation = "Price unavailable on Amazon.",
            )
        }

        val referenceListCents = listPriceCents ?: amazonTypicalPriceCents
        val claimedDiscount = if (referenceListCents != null && referenceListCents > currentPriceCents) {
            (((referenceListCents - currentPriceCents) * 100.0) / referenceListCents).roundToInt().coerceIn(0, 99)
        } else {
            0
        }

        val validPrices = snapshots.map { it.priceCents }.filter { it > 0 }
        val hasCamelHistory = camelAvgCents != null && camelAvgCents > 0

        val histAvg = when {
            hasCamelHistory && validPrices.size >= 2 -> {
                val localAvg = validPrices.average()
                ((camelAvgCents!! * 0.7) + (localAvg * 0.3)).roundToInt()
            }
            hasCamelHistory -> camelAvgCents
            validPrices.size >= 2 -> validPrices.average().roundToInt()
            amazonTypicalPriceCents != null && amazonTypicalPriceCents > 0 -> amazonTypicalPriceCents
            else -> null
        }

        val localLow = validPrices.minOrNull() ?: currentPriceCents
        val histLow = listOfNotNull(localLow, camelLowCents?.takeIf { it > 0 }).minOrNull() ?: currentPriceCents

        val localHigh = validPrices.maxOrNull() ?: currentPriceCents
        val histHigh = listOfNotNull(localHigh, camelHighCents?.takeIf { it > 0 }, referenceListCents).maxOrNull()

        val genuineDiscount = if (histAvg != null && histAvg > currentPriceCents) {
            (((histAvg - currentPriceCents) * 100.0) / histAvg).roundToInt().coerceIn(0, 99)
        } else {
            0
        }

        val hitTargetPrice = targetPriceCents != null && currentPriceCents <= targetPriceCents
        val hasVerifiedBaseline = hasCamelHistory || validPrices.size >= 2
        val historySource = when {
            hasCamelHistory && validPrices.size >= 2 -> "CamelCamelCamel + Local"
            hasCamelHistory -> "CamelCamelCamel"
            validPrices.size >= 2 -> "${validPrices.size} Local Checks"
            amazonTypicalPriceCents != null -> "Amazon Typical Price"
            else -> "1st Check Baseline"
        }

        if (hasVerifiedBaseline && histAvg != null) {
            val isAllTimeLow = currentPriceCents <= histLow && (genuineDiscount >= minDiscountPercent || hitTargetPrice)
            val isGenuine = genuineDiscount >= minDiscountPercent || hitTargetPrice
            val inflatedFloor = (minDiscountPercent / 2).coerceAtLeast(5)
            val isInflated = claimedDiscount >= minDiscountPercent && genuineDiscount < inflatedFloor && !hitTargetPrice

            val status = when {
                isAllTimeLow -> VerificationStatus.ALL_TIME_LOW
                isGenuine -> VerificationStatus.GENUINE_DEAL
                isInflated -> VerificationStatus.INFLATED_LIST_PRICE
                else -> VerificationStatus.REGULAR_PRICE
            }

            val meetsThreshold = when {
                hitTargetPrice -> true
                verifyAgainstHistory -> genuineDiscount >= minDiscountPercent
                else -> claimedDiscount >= minDiscountPercent || genuineDiscount >= minDiscountPercent
            }

            val explanation = when (status) {
                VerificationStatus.ALL_TIME_LOW ->
                    "Verified ${genuineDiscount}% below $historySource avg (${formatPrice(histAvg)}) — matches or beats historical low (${formatPrice(histLow)})."
                VerificationStatus.GENUINE_DEAL ->
                    "Verified ${genuineDiscount}% below $historySource avg of ${formatPrice(histAvg)} (Hist. low ${formatPrice(histLow)})."
                VerificationStatus.INFLATED_LIST_PRICE ->
                    "Amazon shows ${claimedDiscount}% off list, but $historySource avg is ${formatPrice(histAvg)} (only ${genuineDiscount}% real drop)."
                VerificationStatus.REGULAR_PRICE ->
                    "$historySource avg is ${formatPrice(histAvg)} (${genuineDiscount}% off; threshold is ${minDiscountPercent}%)."
                VerificationStatus.TRACKING_BASELINE -> ""
            }

            return VerifiedDealAnalysis(
                status = status,
                currentPriceCents = currentPriceCents,
                listPriceCents = referenceListCents,
                historicalAvgCents = histAvg,
                historicalLowCents = histLow,
                historicalHighCents = histHigh,
                claimedDiscountPercent = claimedDiscount,
                genuineDiscountPercent = genuineDiscount,
                sampleCount = validPrices.size,
                meetsThreshold = meetsThreshold,
                explanation = explanation,
                historySourceLabel = historySource,
            )
        }

        // First observation with optional Amazon built-in Typical Price
        val baselineDiscount = if (amazonTypicalPriceCents != null && amazonTypicalPriceCents > currentPriceCents) {
            (((amazonTypicalPriceCents - currentPriceCents) * 100.0) / amazonTypicalPriceCents).roundToInt().coerceIn(0, 99)
        } else {
            claimedDiscount
        }

        val meetsOnFirstCheck = hitTargetPrice || (!verifyAgainstHistory && claimedDiscount >= minDiscountPercent) ||
            (amazonTypicalPriceCents != null && baselineDiscount >= minDiscountPercent)

        val status = if (amazonTypicalPriceCents != null && baselineDiscount >= minDiscountPercent) {
            VerificationStatus.GENUINE_DEAL
        } else {
            VerificationStatus.TRACKING_BASELINE
        }

        val explanation = when {
            amazonTypicalPriceCents != null && baselineDiscount >= minDiscountPercent ->
                "${baselineDiscount}% below Amazon's typical price (${formatPrice(amazonTypicalPriceCents)}). Fetch CamelCamelCamel for full history."
            claimedDiscount >= minDiscountPercent ->
                "Amazon lists ${claimedDiscount}% off; recording baseline and awaiting CamelCamelCamel/local history."
            else ->
                "Baseline recorded at ${formatPrice(currentPriceCents)}. Future scans & Camel checks will verify drops."
        }

        return VerifiedDealAnalysis(
            status = status,
            currentPriceCents = currentPriceCents,
            listPriceCents = referenceListCents,
            historicalAvgCents = histAvg,
            historicalLowCents = histLow,
            historicalHighCents = histHigh,
            claimedDiscountPercent = claimedDiscount,
            genuineDiscountPercent = if (amazonTypicalPriceCents != null) baselineDiscount else 0,
            sampleCount = validPrices.size,
            meetsThreshold = meetsOnFirstCheck,
            explanation = explanation,
            historySourceLabel = historySource,
        )
    }

    fun formatPrice(cents: Int): String {
        val formatter = NumberFormat.getCurrencyInstance(Locale.US)
        return formatter.format(cents / 100.0)
    }
}
