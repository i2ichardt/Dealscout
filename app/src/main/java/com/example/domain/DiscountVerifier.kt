package com.example.domain

import com.example.data.local.PriceSnapshotEntity
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

enum class VerificationStatus(val label: String) {
    ALL_TIME_LOW("All-Time Low"),
    GENUINE_DEAL("Genuine Sale"),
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
    val amazonHistoryVerified: Boolean? = null,
    val camelHistoryVerified: Boolean? = null,
) {
    val isVerifiedByAnySource: Boolean
        get() = amazonHistoryVerified == true || camelHistoryVerified == true
}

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
                amazonHistoryVerified = null,
                camelHistoryVerified = null,
            )
        }

        val referenceListCents = listPriceCents ?: amazonTypicalPriceCents
        val claimedDiscount = percentOff(referenceListCents, currentPriceCents)

        val validPrices = snapshots.map { it.priceCents }.filter { it > 0 }
        val localAvg = if (validPrices.size >= 2) validPrices.average().roundToInt() else null

        // Independent check 1: Amazon's own price history (Amazon Typical/Was price + local Amazon checks)
        val amazonRefCents = when {
            amazonTypicalPriceCents != null && amazonTypicalPriceCents > 0 && localAvg != null ->
                ((amazonTypicalPriceCents * 0.6) + (localAvg * 0.4)).roundToInt()
            amazonTypicalPriceCents != null && amazonTypicalPriceCents > 0 -> amazonTypicalPriceCents
            localAvg != null -> localAvg
            else -> null
        }
        val amazonDiscountPct = percentOff(amazonRefCents, currentPriceCents)
        val amazonVerified: Boolean? = when {
            amazonRefCents == null -> null
            targetPriceCents != null && currentPriceCents <= targetPriceCents -> true
            else -> amazonDiscountPct >= minDiscountPercent
        }

        // Independent check 2: CamelCamelCamel historical price
        val hasCamelHistory = camelAvgCents != null && camelAvgCents > 0
        val camelDiscountPct = percentOff(camelAvgCents, currentPriceCents)
        val camelVerified: Boolean? = when {
            !hasCamelHistory -> null
            targetPriceCents != null && currentPriceCents <= targetPriceCents -> true
            else -> camelDiscountPct >= minDiscountPercent
        }

        val histAvg = when {
            hasCamelHistory && amazonRefCents != null ->
                ((camelAvgCents!! * 0.65) + (amazonRefCents * 0.35)).roundToInt()
            hasCamelHistory -> camelAvgCents
            amazonRefCents != null -> amazonRefCents
            else -> null
        }

        val localLow = validPrices.minOrNull() ?: currentPriceCents
        val histLow = listOfNotNull(localLow, camelLowCents?.takeIf { it > 0 }).minOrNull() ?: currentPriceCents
        val localHigh = validPrices.maxOrNull() ?: currentPriceCents
        val histHigh = listOfNotNull(localHigh, camelHighCents?.takeIf { it > 0 }, referenceListCents).maxOrNull()

        val genuineDiscount = percentOff(histAvg, currentPriceCents)
        val hitTargetPrice = targetPriceCents != null && currentPriceCents <= targetPriceCents

        val historySource = when {
            hasCamelHistory && amazonRefCents != null -> "Amazon + CamelCamelCamel"
            hasCamelHistory -> "CamelCamelCamel"
            amazonTypicalPriceCents != null -> "Amazon Price History"
            validPrices.size >= 2 -> "${validPrices.size} Amazon Checks"
            else -> "1st Check Baseline"
        }

        val hasAnyHistoryBaseline = hasCamelHistory || amazonRefCents != null
        if (hasAnyHistoryBaseline && histAvg != null) {
            val bothCheckedAndBothPassed = (amazonVerified == true && camelVerified == true)
            val atLeastOneVerifiedAndNoneFailed =
                (amazonVerified == true && camelVerified != false) ||
                    (camelVerified == true && amazonVerified != false)

            val isGenuine = hitTargetPrice || bothCheckedAndBothPassed ||
                (atLeastOneVerifiedAndNoneFailed && genuineDiscount >= minDiscountPercent) ||
                genuineDiscount >= minDiscountPercent

            val isAllTimeLow = currentPriceCents <= histLow && isGenuine
            val inflatedFloor = (minDiscountPercent / 2).coerceAtLeast(5)
            val isInflated = claimedDiscount >= minDiscountPercent && !isGenuine && genuineDiscount < inflatedFloor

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

            val explanation = when (status) {
                VerificationStatus.ALL_TIME_LOW ->
                    "Verified ${genuineDiscount}% off ($historySource avg ${formatPrice(histAvg)}) • Matches or beats historical low (${formatPrice(histLow)})."
                VerificationStatus.GENUINE_DEAL ->
                    "Verified ${genuineDiscount}% off vs $historySource avg (${formatPrice(histAvg)})."
                VerificationStatus.INFLATED_LIST_PRICE ->
                    "Amazon lists ${claimedDiscount}% off, but $historySource avg is ${formatPrice(histAvg)} (only ${genuineDiscount}% real savings)."
                VerificationStatus.REGULAR_PRICE ->
                    "$historySource avg is ${formatPrice(histAvg)} (${genuineDiscount}% off; threshold ${minDiscountPercent}%)."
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
                amazonHistoryVerified = amazonVerified,
                camelHistoryVerified = camelVerified,
            )
        }

        val meetsOnFirstCheck = hitTargetPrice || (!verifyAgainstHistory && claimedDiscount >= minDiscountPercent)
        return VerifiedDealAnalysis(
            status = VerificationStatus.TRACKING_BASELINE,
            currentPriceCents = currentPriceCents,
            listPriceCents = referenceListCents,
            historicalAvgCents = histAvg,
            historicalLowCents = histLow,
            historicalHighCents = histHigh,
            claimedDiscountPercent = claimedDiscount,
            genuineDiscountPercent = 0,
            sampleCount = validPrices.size,
            meetsThreshold = meetsOnFirstCheck,
            explanation = if (claimedDiscount >= minDiscountPercent) {
                "Amazon shows ${claimedDiscount}% off; awaiting Amazon & CamelCamelCamel price history checks."
            } else {
                "Baseline recorded at ${formatPrice(currentPriceCents)}. Future scans will verify drops."
            },
            historySourceLabel = historySource,
            amazonHistoryVerified = null,
            camelHistoryVerified = null,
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
