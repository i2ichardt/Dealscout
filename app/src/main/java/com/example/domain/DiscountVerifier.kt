package com.example.domain

import com.example.data.local.PriceSnapshotEntity
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

enum class VerificationStatus(val label: String) {
    ALL_TIME_LOW("All-Time Low"),
    GENUINE_DEAL("Genuine Sale"),
    INFLATED_LIST_PRICE("Inflated List Price"),
    TRACKING_BASELINE("Unverified Deal"),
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
    val historySourceLabel: String = "Google AI Search",
    val aiSearchVerified: Boolean? = null,
) {
    val isVerifiedByAi: Boolean
        get() = aiSearchVerified == true

    val hasPriceHistory: Boolean
        get() = historicalAvgCents != null && historicalAvgCents > 0

    val displayDiscountPercent: Int
        get() = if (hasPriceHistory) genuineDiscountPercent else claimedDiscountPercent

    val priceDiffFromAverageCents: Int?
        get() = historicalAvgCents?.takeIf { it > 0 }?.let { it - currentPriceCents }

    val savingsFromAverageCents: Int?
        get() = priceDiffFromAverageCents?.coerceAtLeast(0)
}

object DiscountVerifier {

    fun analyze(
        currentPriceCents: Int,
        listPriceCents: Int?,
        snapshots: List<PriceSnapshotEntity>,
        minDiscountPercent: Int,
        verifyAgainstHistory: Boolean,
        targetPriceCents: Int? = null,
        aiAvgCents: Int? = null,
        aiLowCents: Int? = null,
        aiHighCents: Int? = null,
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
                aiSearchVerified = null,
            )
        }

        val claimedDiscount = percentOff(listPriceCents, currentPriceCents)
        val validPrices = snapshots.map { it.priceCents }.filter { it > 0 }.sorted()
        val localAvg = when {
            validPrices.size >= 3 -> {
                val mid = validPrices.size / 2
                if (validPrices.size % 2 == 1) {
                    validPrices[mid]
                } else {
                    ((validPrices[mid - 1] + validPrices[mid]) / 2.0).roundToInt()
                }
            }
            validPrices.size == 2 -> validPrices.average().roundToInt()
            else -> null
        }

        val hasAiHistory = aiAvgCents != null && aiAvgCents > 0
        val aiDiscountPct = percentOff(aiAvgCents, currentPriceCents)
        val aiVerified: Boolean? = when {
            !hasAiHistory -> null
            targetPriceCents != null && currentPriceCents <= targetPriceCents -> true
            else -> aiDiscountPct >= minDiscountPercent
        }

        val histAvg = when {
            hasAiHistory -> aiAvgCents
            localAvg != null -> localAvg
            else -> null
        }

        val localLow = validPrices.minOrNull() ?: currentPriceCents
        val validAiLow = aiLowCents?.takeIf { it > 0 && (histAvg == null || it <= histAvg) }
        val histLow = listOfNotNull(
            localLow,
            validAiLow,
        ).minOrNull() ?: currentPriceCents
        val localHigh = validPrices.maxOrNull() ?: currentPriceCents
        val validAiHigh = aiHighCents?.takeIf { it > 0 && (histAvg == null || it >= histAvg) }
        val histHigh = listOfNotNull(
            localHigh,
            validAiHigh,
            listPriceCents,
        ).maxOrNull()

        val genuineDiscount = percentOff(histAvg, currentPriceCents)
        val hitTargetPrice = targetPriceCents != null && currentPriceCents <= targetPriceCents

        val historySource = when {
            hasAiHistory -> "Google AI Search"
            localAvg != null -> "${validPrices.size} Price Checks"
            else -> "Awaiting AI Search"
        }

        if (histAvg != null) {
            val isGenuine = hitTargetPrice || (aiVerified == true) || (!hasAiHistory && genuineDiscount >= minDiscountPercent)
            val isAllTimeLow = currentPriceCents <= histLow && isGenuine
            val inflatedFloor = (minDiscountPercent / 2).coerceAtLeast(5)
            val listInflationOverAvg = listPriceCents != null &&
                histAvg > 0 &&
                listPriceCents >= (histAvg * 1.15).roundToInt()
            val isInflated = !isGenuine && (
                (claimedDiscount >= minDiscountPercent &&
                    (genuineDiscount < inflatedFloor || (claimedDiscount - genuineDiscount) >= 10)) ||
                    (listInflationOverAvg && claimedDiscount >= 15)
                )

            val status = when {
                isAllTimeLow -> VerificationStatus.ALL_TIME_LOW
                isGenuine -> VerificationStatus.GENUINE_DEAL
                isInflated -> VerificationStatus.INFLATED_LIST_PRICE
                else -> VerificationStatus.REGULAR_PRICE
            }

            val meetsThreshold = when {
                hitTargetPrice -> true
                verifyAgainstHistory -> isGenuine
                else -> claimedDiscount >= minDiscountPercent || isGenuine
            }

            val verifiedPrefix = if (hasAiHistory) "AI verified" else "Verified"
            val explanation = when (status) {
                VerificationStatus.ALL_TIME_LOW ->
                    "$verifiedPrefix ${genuineDiscount}% off ($historySource avg ${formatPrice(histAvg)}) • Beats/matches low (${formatPrice(histLow)})."
                VerificationStatus.GENUINE_DEAL ->
                    "$verifiedPrefix ${genuineDiscount}% off vs $historySource avg (${formatPrice(histAvg)})."
                VerificationStatus.INFLATED_LIST_PRICE ->
                    "Amazon lists ${claimedDiscount}% off, but $historySource avg is ${formatPrice(histAvg)} (only ${genuineDiscount}% real savings)."
                VerificationStatus.REGULAR_PRICE ->
                    "$historySource avg is ${formatPrice(histAvg)} (${genuineDiscount}% off; threshold ${minDiscountPercent}%)."
                VerificationStatus.TRACKING_BASELINE -> ""
            }

            return VerifiedDealAnalysis(
                status = status,
                currentPriceCents = currentPriceCents,
                listPriceCents = listPriceCents,
                historicalAvgCents = histAvg,
                historicalLowCents = histLow,
                historicalHighCents = histHigh,
                claimedDiscountPercent = claimedDiscount,
                genuineDiscountPercent = genuineDiscount,
                sampleCount = validPrices.size,
                meetsThreshold = meetsThreshold,
                explanation = explanation,
                historySourceLabel = historySource,
                aiSearchVerified = aiVerified,
            )
        }

        val meetsOnFirstCheck = hitTargetPrice || (!verifyAgainstHistory && claimedDiscount >= minDiscountPercent)
        return VerifiedDealAnalysis(
            status = VerificationStatus.TRACKING_BASELINE,
            currentPriceCents = currentPriceCents,
            listPriceCents = listPriceCents,
            historicalAvgCents = null,
            historicalLowCents = histLow,
            historicalHighCents = histHigh,
            claimedDiscountPercent = claimedDiscount,
            genuineDiscountPercent = 0,
            sampleCount = validPrices.size,
            meetsThreshold = meetsOnFirstCheck,
            explanation = if (claimedDiscount >= minDiscountPercent) {
                "Amazon lists ${claimedDiscount}% off; awaiting background Google AI Search verification."
            } else {
                "Recorded at ${formatPrice(currentPriceCents)}; awaiting Google AI Search verification."
            },
            historySourceLabel = historySource,
            aiSearchVerified = null,
        )
    }

    private fun percentOff(referenceCents: Int?, currentCents: Int): Int {
        if (referenceCents == null || referenceCents <= currentCents || currentCents <= 0) return 0
        return (((referenceCents - currentCents) * 100.0) / referenceCents).roundToInt().coerceIn(0, 99)
    }

    fun formatPrice(cents: Int): String {
        val formatter = NumberFormat.getCurrencyInstance(Locale.US)
        return formatter.format(cents / 100.0)
    }
}
