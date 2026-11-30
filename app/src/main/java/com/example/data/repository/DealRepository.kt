package com.example.data.repository

import com.example.data.local.AlertEventEntity
import com.example.data.local.DealScoutDao
import com.example.data.local.PriceSnapshotEntity
import com.example.data.local.SettingsRepository
import com.example.data.local.TrackedItemEntity
import com.example.data.local.UserSettings
import com.example.data.local.WatchedQueryEntity
import com.example.data.remote.AmazonDirectService
import com.example.data.remote.AmazonFetchResult
import com.example.data.remote.AmazonProductListing
import com.example.data.remote.CamelCamelCamelService
import com.example.data.remote.CamelProductHistory
import com.example.domain.AmazonAppNavigator
import com.example.domain.DiscountVerifier
import com.example.domain.VerificationStatus
import com.example.domain.VerifiedDealAnalysis
import com.example.worker.NotificationHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlin.math.roundToInt

data class TrackedItemWithHistory(
    val item: TrackedItemEntity,
    val snapshots: List<PriceSnapshotEntity>,
    val analysis: VerifiedDealAnalysis,
)

data class SearchListingWithAnalysis(
    val listing: AmazonProductListing,
    val snapshots: List<PriceSnapshotEntity>,
    val analysis: VerifiedDealAnalysis,
    val isTracked: Boolean,
)

data class ScanSummary(
    val scannedItems: Int,
    val scannedQueries: Int,
    val alertsTriggered: Int,
    val captchaUrl: String? = null,
    val errorMessage: String? = null,
)

class DealRepository(
    private val dao: DealScoutDao,
    private val settingsRepo: SettingsRepository,
    private val amazonService: AmazonDirectService,
    private val camelService: CamelCamelCamelService,
    private val notificationHelper: NotificationHelper,
) {
    val settingsFlow: Flow<UserSettings> = settingsRepo.settingsFlow
    val watchedQueriesFlow: Flow<List<WatchedQueryEntity>> = dao.observeWatchedQueries()
    val alertEventsFlow: Flow<List<AlertEventEntity>> = dao.observeAlertEvents()
    val unreadAlertCountFlow: Flow<Int> = dao.observeUnreadAlertCount()

    val trackedItemsWithHistoryFlow: Flow<List<TrackedItemWithHistory>> = combine(
        dao.observeTrackedItems(),
        dao.observeAllSnapshots(),
        settingsRepo.settingsFlow,
    ) { items, allSnapshots, settings ->
        val byAsin = allSnapshots.groupBy { it.asin }
        items.map { item ->
            val snaps = byAsin[item.asin].orEmpty()
            val minDiscount = item.customMinDiscountPercent ?: settings.minDiscountPercent
            val analysis = DiscountVerifier.analyze(
                currentPriceCents = item.currentPriceCents,
                listPriceCents = item.listPriceCents,
                amazonTypicalPriceCents = item.amazonTypicalPriceCents,
                snapshots = snaps,
                minDiscountPercent = minDiscount,
                verifyAgainstHistory = settings.verifyAgainstHistory,
                targetPriceCents = item.targetPriceCents,
                camelAvgCents = item.camelAvgPriceCents,
                camelLowCents = item.camelLowPriceCents,
                camelHighCents = item.camelHighPriceCents,
            )
            TrackedItemWithHistory(
                item = item,
                snapshots = snaps,
                analysis = analysis,
            )
        }
    }

    suspend fun searchAmazon(
        query: String,
        minDiscountOverride: Int? = null,
    ): AmazonFetchResult<List<SearchListingWithAnalysis>> {
        val settings = settingsRepo.getSettingsOnce()
        val threshold = minDiscountOverride ?: settings.minDiscountPercent
        val trackedMap = dao.getTrackedItemsOnce().associateBy { it.asin }

        return when (val result = amazonService.searchDeals(query, threshold, filterByDiscountOnAmazon = true)) {
            is AmazonFetchResult.CaptchaRequired -> result
            is AmazonFetchResult.Error -> result
            is AmazonFetchResult.Success -> {
                val now = System.currentTimeMillis()
                val enriched = result.data.mapIndexed { index, listing ->
                    recordSnapshotIfNeeded(
                        asin = listing.asin,
                        priceCents = listing.currentPriceCents,
                        listPriceCents = listing.listPriceCents,
                        nowMs = now,
                        source = "AMAZON_SEARCH",
                    )
                    val tracked = trackedMap[listing.asin]
                    // Enrich top 4 results with CamelCamelCamel history if not cached recently
                    var camelHistory: CamelProductHistory? = null
                    if (index < 4 && (tracked?.camelAvgPriceCents == null)) {
                        camelHistory = (camelService.fetchProductHistory(listing.asin) as? AmazonFetchResult.Success)?.data
                        camelHistory?.historyPoints?.forEach { pt ->
                            recordHistoricalPointIfMissing(listing.asin, pt.priceCents, pt.timestampMs, "CAMEL_HISTORY")
                        }
                    }

                    val snaps = dao.getSnapshotsForAsinOnce(listing.asin)
                    val analysis = DiscountVerifier.analyze(
                        currentPriceCents = listing.currentPriceCents,
                        listPriceCents = listing.listPriceCents,
                        amazonTypicalPriceCents = listing.amazonTypicalPriceCents,
                        snapshots = snaps,
                        minDiscountPercent = threshold,
                        verifyAgainstHistory = settings.verifyAgainstHistory,
                        camelAvgCents = camelHistory?.averagePriceCents ?: tracked?.camelAvgPriceCents,
                        camelLowCents = camelHistory?.lowestPriceCents ?: tracked?.camelLowPriceCents,
                        camelHighCents = camelHistory?.highestPriceCents ?: tracked?.camelHighPriceCents,
                    )
                    SearchListingWithAnalysis(
                        listing = listing,
                        snapshots = snaps,
                        analysis = analysis,
                        isTracked = tracked != null,
                    )
                }
                AmazonFetchResult.Success(enriched)
            }
        }
    }

    suspend fun fetchCamelTopDrops(
        query: String? = null,
        minDiscountOverride: Int? = null,
    ): AmazonFetchResult<List<SearchListingWithAnalysis>> {
        val settings = settingsRepo.getSettingsOnce()
        val threshold = minDiscountOverride ?: settings.minDiscountPercent
        val trackedMap = dao.getTrackedItemsOnce().associateBy { it.asin }

        return when (val result = camelService.fetchTopDrops(query = query?.takeIf { it.isNotBlank() }, minDiscountPercent = threshold)) {
            is AmazonFetchResult.CaptchaRequired -> result
            is AmazonFetchResult.Error -> result
            is AmazonFetchResult.Success -> {
                val now = System.currentTimeMillis()
                val enriched = result.data.map { drop ->
                    recordSnapshotIfNeeded(
                        asin = drop.asin,
                        priceCents = drop.currentPriceCents,
                        listPriceCents = drop.averagePriceCents,
                        nowMs = now,
                        source = "CAMEL_TOP_DROP",
                    )
                    val snaps = dao.getSnapshotsForAsinOnce(drop.asin)
                    val listing = AmazonProductListing(
                        asin = drop.asin,
                        title = drop.title,
                        imageUrl = drop.imageUrl,
                        currentPriceCents = drop.currentPriceCents,
                        listPriceCents = drop.averagePriceCents,
                        amazonTypicalPriceCents = drop.averagePriceCents,
                        rating = null,
                        reviewCount = null,
                        dealBadge = drop.dropPercent?.let { "Camel -$it%" } ?: "Camel Top Drop",
                        categoryQuery = query ?: "Camel Top Drops",
                    )
                    val tracked = trackedMap[drop.asin]
                    val analysis = DiscountVerifier.analyze(
                        currentPriceCents = drop.currentPriceCents,
                        listPriceCents = drop.averagePriceCents,
                        amazonTypicalPriceCents = drop.averagePriceCents,
                        snapshots = snaps,
                        minDiscountPercent = threshold,
                        verifyAgainstHistory = settings.verifyAgainstHistory,
                        camelAvgCents = drop.averagePriceCents ?: tracked?.camelAvgPriceCents,
                        camelLowCents = tracked?.camelLowPriceCents,
                        camelHighCents = tracked?.camelHighPriceCents,
                    )
                    SearchListingWithAnalysis(
                        listing = listing,
                        snapshots = snaps,
                        analysis = analysis,
                        isTracked = tracked != null,
                    )
                }
                AmazonFetchResult.Success(enriched)
            }
        }
    }

    suspend fun enrichItemWithCamelHistory(asin: String): AmazonFetchResult<CamelProductHistory> {
        return when (val res = camelService.fetchProductHistory(asin)) {
            is AmazonFetchResult.CaptchaRequired -> res
            is AmazonFetchResult.Error -> res
            is AmazonFetchResult.Success -> {
                val history = res.data
                val now = System.currentTimeMillis()
                history.historyPoints.forEach { pt ->
                    recordHistoricalPointIfMissing(asin, pt.priceCents, pt.timestampMs, "CAMEL_HISTORY")
                }
                val existing = dao.getTrackedItemByAsin(asin)
                if (existing != null) {
                    dao.upsertTrackedItem(
                        existing.copy(
                            camelAvgPriceCents = history.averagePriceCents ?: existing.camelAvgPriceCents,
                            camelLowPriceCents = history.lowestPriceCents ?: existing.camelLowPriceCents,
                            camelHighPriceCents = history.highestPriceCents ?: existing.camelHighPriceCents,
                            camelLastFetchedAtMs = now,
                        )
                    )
                }
                AmazonFetchResult.Success(history)
            }
        }
    }

    suspend fun trackListing(listing: AmazonProductListing, targetPriceCents: Int? = null) {
        val now = System.currentTimeMillis()
        val existing = dao.getTrackedItemByAsin(listing.asin)
        val camelHistory = (camelService.fetchProductHistory(listing.asin) as? AmazonFetchResult.Success)?.data
        camelHistory?.historyPoints?.forEach { pt ->
            recordHistoricalPointIfMissing(listing.asin, pt.priceCents, pt.timestampMs, "CAMEL_HISTORY")
        }

        dao.upsertTrackedItem(
            TrackedItemEntity(
                asin = listing.asin,
                title = listing.title,
                imageUrl = listing.imageUrl,
                categoryQuery = listing.categoryQuery,
                currentPriceCents = listing.currentPriceCents,
                listPriceCents = listing.listPriceCents,
                amazonTypicalPriceCents = listing.amazonTypicalPriceCents,
                camelAvgPriceCents = camelHistory?.averagePriceCents ?: existing?.camelAvgPriceCents,
                camelLowPriceCents = camelHistory?.lowestPriceCents ?: existing?.camelLowPriceCents,
                camelHighPriceCents = camelHistory?.highestPriceCents ?: existing?.camelHighPriceCents,
                camelLastFetchedAtMs = if (camelHistory != null) now else existing?.camelLastFetchedAtMs,
                targetPriceCents = targetPriceCents ?: existing?.targetPriceCents,
                customMinDiscountPercent = existing?.customMinDiscountPercent,
                rating = listing.rating,
                reviewCount = listing.reviewCount,
                dealBadge = listing.dealBadge,
                isAlertActive = true,
                lastCheckedAtMs = now,
                createdAtMs = existing?.createdAtMs ?: now,
            )
        )
        recordSnapshotIfNeeded(
            asin = listing.asin,
            priceCents = listing.currentPriceCents,
            listPriceCents = listing.listPriceCents,
            nowMs = now,
            source = "AMAZON_PRODUCT",
        )
    }

    suspend fun trackAsinOrUrl(
        input: String,
        targetPriceDollars: Double?,
        customMinDiscountPercent: Int?,
    ): AmazonFetchResult<TrackedItemEntity> {
        val asin = AmazonAppNavigator.extractAsin(input)
            ?: return AmazonFetchResult.Error("Enter a valid Amazon product URL or 10-character ASIN (e.g. B00U26V4VQ).")

        val camelHistory = (camelService.fetchProductHistory(asin) as? AmazonFetchResult.Success)?.data
        camelHistory?.historyPoints?.forEach { pt ->
            recordHistoricalPointIfMissing(asin, pt.priceCents, pt.timestampMs, "CAMEL_HISTORY")
        }

        return when (val result = amazonService.fetchProductPage(asin)) {
            is AmazonFetchResult.CaptchaRequired -> result
            is AmazonFetchResult.Error -> {
                // If Amazon direct page fails but CamelCamelCamel returned current price & title, still track it!
                if (camelHistory != null && camelHistory.currentPriceCents != null) {
                    val now = System.currentTimeMillis()
                    val targetCents = targetPriceDollars?.takeIf { it > 0 }?.let { (it * 100.0).roundToInt() }
                    val existing = dao.getTrackedItemByAsin(asin)
                    val entity = TrackedItemEntity(
                        asin = asin,
                        title = camelHistory.title ?: "Amazon Product $asin",
                        imageUrl = existing?.imageUrl,
                        categoryQuery = "Tracked Item",
                        currentPriceCents = camelHistory.currentPriceCents,
                        listPriceCents = camelHistory.highestPriceCents,
                        amazonTypicalPriceCents = camelHistory.averagePriceCents,
                        camelAvgPriceCents = camelHistory.averagePriceCents,
                        camelLowPriceCents = camelHistory.lowestPriceCents,
                        camelHighPriceCents = camelHistory.highestPriceCents,
                        camelLastFetchedAtMs = now,
                        targetPriceCents = targetCents ?: existing?.targetPriceCents,
                        customMinDiscountPercent = customMinDiscountPercent ?: existing?.customMinDiscountPercent,
                        rating = existing?.rating,
                        reviewCount = existing?.reviewCount,
                        dealBadge = "Camel History",
                        isAlertActive = true,
                        lastCheckedAtMs = now,
                        createdAtMs = existing?.createdAtMs ?: now,
                    )
                    dao.upsertTrackedItem(entity)
                    recordSnapshotIfNeeded(asin, camelHistory.currentPriceCents, camelHistory.highestPriceCents, now, "CAMEL_PRODUCT")
                    evaluateAndNotifyIfQualifies(entity, settingsRepo.getSettingsOnce(), sendNotifications = true)
                    AmazonFetchResult.Success(entity)
                } else {
                    result
                }
            }
            is AmazonFetchResult.Success -> {
                val listing = result.data
                val now = System.currentTimeMillis()
                val targetCents = targetPriceDollars?.takeIf { it > 0 }?.let { (it * 100.0).roundToInt() }
                val existing = dao.getTrackedItemByAsin(asin)
                val entity = TrackedItemEntity(
                    asin = asin,
                    title = listing.title,
                    imageUrl = listing.imageUrl,
                    categoryQuery = listing.categoryQuery,
                    currentPriceCents = listing.currentPriceCents,
                    listPriceCents = listing.listPriceCents,
                    amazonTypicalPriceCents = listing.amazonTypicalPriceCents,
                    camelAvgPriceCents = camelHistory?.averagePriceCents ?: existing?.camelAvgPriceCents,
                    camelLowPriceCents = camelHistory?.lowestPriceCents ?: existing?.camelLowPriceCents,
                    camelHighPriceCents = camelHistory?.highestPriceCents ?: existing?.camelHighPriceCents,
                    camelLastFetchedAtMs = if (camelHistory != null) now else existing?.camelLastFetchedAtMs,
                    targetPriceCents = targetCents ?: existing?.targetPriceCents,
                    customMinDiscountPercent = customMinDiscountPercent ?: existing?.customMinDiscountPercent,
                    rating = listing.rating,
                    reviewCount = listing.reviewCount,
                    dealBadge = listing.dealBadge,
                    isAlertActive = true,
                    lastCheckedAtMs = now,
                    createdAtMs = existing?.createdAtMs ?: now,
                )
                dao.upsertTrackedItem(entity)
                recordSnapshotIfNeeded(
                    asin = asin,
                    priceCents = listing.currentPriceCents,
                    listPriceCents = listing.listPriceCents,
                    nowMs = now,
                    source = "MANUAL_CHECK",
                )
                evaluateAndNotifyIfQualifies(entity, settingsRepo.getSettingsOnce(), sendNotifications = true)
                AmazonFetchResult.Success(entity)
            }
        }
    }

    suspend fun setItemAlertActive(asin: String, active: Boolean) {
        dao.setItemAlertActive(asin, active)
    }

    suspend fun updateItemAlertThresholds(asin: String, targetPriceDollars: Double?, customMinDiscount: Int?) {
        val targetCents = targetPriceDollars?.takeIf { it > 0.0 }?.let { (it * 100.0).roundToInt() }
        dao.updateItemAlertThresholds(asin, targetCents, customMinDiscount?.coerceIn(5, 85))
    }

    suspend fun deleteTrackedItem(asin: String) {
        dao.deleteTrackedItem(asin)
    }

    suspend fun addWatchedQuery(query: String) {
        val clean = query.trim()
        if (clean.isBlank()) return
        val label = clean.split(" ").joinToString(" ") { word ->
            word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
        dao.upsertWatchedQuery(
            WatchedQueryEntity(
                query = clean.lowercase(),
                label = label,
                isActive = true,
                lastScannedAtMs = null,
                lastDealCount = 0,
            )
        )
    }

    suspend fun toggleWatchedQuery(query: WatchedQueryEntity) {
        dao.upsertWatchedQuery(query.copy(isActive = !query.isActive))
    }

    suspend fun deleteWatchedQuery(query: String) {
        dao.deleteWatchedQuery(query)
    }

    suspend fun markAllAlertsRead() {
        dao.markAllAlertsRead()
    }

    suspend fun markAlertRead(id: Long) {
        dao.markAlertRead(id)
    }

    suspend fun runFullDealScan(sendNotifications: Boolean): ScanSummary {
        val settings = settingsRepo.getSettingsOnce()
        val trackedItems = dao.getTrackedItemsOnce().filter { it.isAlertActive }
        val activeQueries = dao.getActiveWatchedQueriesOnce()

        var scannedItems = 0
        var scannedQueries = 0
        var alertsTriggered = 0
        val now = System.currentTimeMillis()
        val camelRefreshWindowMs = 24 * 60 * 60 * 1000L

        for (item in trackedItems) {
            when (val res = amazonService.fetchProductPage(item.asin, item.categoryQuery)) {
                is AmazonFetchResult.CaptchaRequired -> {
                    return ScanSummary(scannedItems, scannedQueries, alertsTriggered, captchaUrl = res.url)
                }
                is AmazonFetchResult.Error -> Unit
                is AmazonFetchResult.Success -> {
                    scannedItems++
                    val listing = res.data
                    val needsCamelRefresh = item.camelLastFetchedAtMs == null ||
                        (now - item.camelLastFetchedAtMs) > camelRefreshWindowMs
                    val camelHistory = if (needsCamelRefresh) {
                        (camelService.fetchProductHistory(item.asin) as? AmazonFetchResult.Success)?.data
                    } else null
                    camelHistory?.historyPoints?.forEach { pt ->
                        recordHistoricalPointIfMissing(item.asin, pt.priceCents, pt.timestampMs, "CAMEL_HISTORY")
                    }

                    val updated = item.copy(
                        title = listing.title,
                        imageUrl = listing.imageUrl ?: item.imageUrl,
                        currentPriceCents = listing.currentPriceCents,
                        listPriceCents = listing.listPriceCents ?: item.listPriceCents,
                        amazonTypicalPriceCents = listing.amazonTypicalPriceCents ?: item.amazonTypicalPriceCents,
                        camelAvgPriceCents = camelHistory?.averagePriceCents ?: item.camelAvgPriceCents,
                        camelLowPriceCents = camelHistory?.lowestPriceCents ?: item.camelLowPriceCents,
                        camelHighPriceCents = camelHistory?.highestPriceCents ?: item.camelHighPriceCents,
                        camelLastFetchedAtMs = if (camelHistory != null) now else item.camelLastFetchedAtMs,
                        rating = listing.rating ?: item.rating,
                        reviewCount = listing.reviewCount ?: item.reviewCount,
                        dealBadge = listing.dealBadge ?: item.dealBadge,
                        lastCheckedAtMs = now,
                    )
                    dao.upsertTrackedItem(updated)
                    recordSnapshotIfNeeded(
                        asin = updated.asin,
                        priceCents = updated.currentPriceCents,
                        listPriceCents = updated.listPriceCents,
                        nowMs = now,
                        source = "AMAZON_PRODUCT",
                    )
                    if (evaluateAndNotifyIfQualifies(updated, settings, sendNotifications)) {
                        alertsTriggered++
                    }
                }
            }
        }

        for (wq in activeQueries) {
            when (val res = amazonService.searchDeals(wq.query, settings.minDiscountPercent, filterByDiscountOnAmazon = true)) {
                is AmazonFetchResult.CaptchaRequired -> {
                    return ScanSummary(scannedItems, scannedQueries, alertsTriggered, captchaUrl = res.url)
                }
                is AmazonFetchResult.Error -> Unit
                is AmazonFetchResult.Success -> {
                    scannedQueries++
                    var dealMatches = 0
                    for (listing in res.data.take(15)) {
                        recordSnapshotIfNeeded(
                            asin = listing.asin,
                            priceCents = listing.currentPriceCents,
                            listPriceCents = listing.listPriceCents,
                            nowMs = now,
                            source = "AMAZON_SEARCH",
                        )
                        val existing = dao.getTrackedItemByAsin(listing.asin)
                        val camelHistory = if (existing?.camelAvgPriceCents == null) {
                            (camelService.fetchProductHistory(listing.asin) as? AmazonFetchResult.Success)?.data
                        } else null
                        camelHistory?.historyPoints?.forEach { pt ->
                            recordHistoricalPointIfMissing(listing.asin, pt.priceCents, pt.timestampMs, "CAMEL_HISTORY")
                        }

                        val snaps = dao.getSnapshotsForAsinOnce(listing.asin)
                        val analysis = DiscountVerifier.analyze(
                            currentPriceCents = listing.currentPriceCents,
                            listPriceCents = listing.listPriceCents,
                            amazonTypicalPriceCents = listing.amazonTypicalPriceCents,
                            snapshots = snaps,
                            minDiscountPercent = settings.minDiscountPercent,
                            verifyAgainstHistory = settings.verifyAgainstHistory,
                            camelAvgCents = camelHistory?.averagePriceCents ?: existing?.camelAvgPriceCents,
                            camelLowCents = camelHistory?.lowestPriceCents ?: existing?.camelLowPriceCents,
                            camelHighCents = camelHistory?.highestPriceCents ?: existing?.camelHighPriceCents,
                        )
                        if (analysis.meetsThreshold) {
                            dealMatches++
                            if (existing == null) {
                                val entity = TrackedItemEntity(
                                    asin = listing.asin,
                                    title = listing.title,
                                    imageUrl = listing.imageUrl,
                                    categoryQuery = wq.label,
                                    currentPriceCents = listing.currentPriceCents,
                                    listPriceCents = listing.listPriceCents,
                                    amazonTypicalPriceCents = listing.amazonTypicalPriceCents,
                                    camelAvgPriceCents = camelHistory?.averagePriceCents,
                                    camelLowPriceCents = camelHistory?.lowestPriceCents,
                                    camelHighPriceCents = camelHistory?.highestPriceCents,
                                    camelLastFetchedAtMs = if (camelHistory != null) now else null,
                                    targetPriceCents = null,
                                    customMinDiscountPercent = null,
                                    rating = listing.rating,
                                    reviewCount = listing.reviewCount,
                                    dealBadge = listing.dealBadge,
                                    isAlertActive = true,
                                    lastCheckedAtMs = now,
                                    createdAtMs = now,
                                )
                                dao.upsertTrackedItem(entity)
                                if (evaluateAndNotifyIfQualifies(entity, settings, sendNotifications)) {
                                    alertsTriggered++
                                }
                            }
                        }
                    }
                    dao.upsertWatchedQuery(
                        wq.copy(
                            lastScannedAtMs = now,
                            lastDealCount = dealMatches,
                        )
                    )
                }
            }
        }

        settingsRepo.updateLastBackgroundScan(now)
        return ScanSummary(scannedItems, scannedQueries, alertsTriggered)
    }

    private suspend fun evaluateAndNotifyIfQualifies(
        item: TrackedItemEntity,
        settings: UserSettings,
        sendNotifications: Boolean,
    ): Boolean {
        val snaps = dao.getSnapshotsForAsinOnce(item.asin)
        val minDiscount = item.customMinDiscountPercent ?: settings.minDiscountPercent
        val analysis = DiscountVerifier.analyze(
            currentPriceCents = item.currentPriceCents,
            listPriceCents = item.listPriceCents,
            amazonTypicalPriceCents = item.amazonTypicalPriceCents,
            snapshots = snaps,
            minDiscountPercent = minDiscount,
            verifyAgainstHistory = settings.verifyAgainstHistory,
            targetPriceCents = item.targetPriceCents,
            camelAvgCents = item.camelAvgPriceCents,
            camelLowCents = item.camelLowPriceCents,
            camelHighCents = item.camelHighPriceCents,
        )

        if (!analysis.meetsThreshold) return false

        val latestAlert = dao.getLatestAlertForAsin(item.asin)
        val twelveHoursMs = 12 * 60 * 60 * 1000L
        val now = System.currentTimeMillis()
        if (latestAlert != null &&
            latestAlert.currentPriceCents == item.currentPriceCents &&
            (now - latestAlert.triggeredAtMs) < twelveHoursMs
        ) {
            return false
        }

        val effectiveDiscount = maxOf(analysis.genuineDiscountPercent, analysis.claimedDiscountPercent)
        val histAvg = analysis.historicalAvgCents ?: item.listPriceCents ?: item.currentPriceCents

        dao.insertAlertEvent(
            AlertEventEntity(
                asin = item.asin,
                title = item.title,
                imageUrl = item.imageUrl,
                currentPriceCents = item.currentPriceCents,
                historicalAvgCents = histAvg,
                genuineDiscountPercent = analysis.genuineDiscountPercent,
                claimedDiscountPercent = analysis.claimedDiscountPercent,
                verificationStatus = analysis.status.name,
                triggeredAtMs = now,
                isRead = false,
            )
        )

        if (sendNotifications && settings.notificationsEnabled) {
            notificationHelper.postDealAlertNotification(
                asin = item.asin,
                title = item.title,
                currentPriceCents = item.currentPriceCents,
                historicalAvgCents = histAvg,
                discountPercent = effectiveDiscount,
                statusLabel = analysis.status.label,
            )
        }
        return true
    }

    private suspend fun recordSnapshotIfNeeded(
        asin: String,
        priceCents: Int,
        listPriceCents: Int?,
        nowMs: Long,
        source: String,
    ) {
        if (priceCents <= 0) return
        val latest = dao.getLatestSnapshotForAsin(asin)
        val minSnapshotGapMs = 15 * 60 * 1000L
        val priceChanged = latest == null || latest.priceCents != priceCents
        val enoughTimeElapsed = latest == null || (nowMs - latest.recordedAtMs) >= minSnapshotGapMs
        if (priceChanged || enoughTimeElapsed) {
            dao.insertSnapshot(
                PriceSnapshotEntity(
                    asin = asin,
                    priceCents = priceCents,
                    listPriceCents = listPriceCents,
                    recordedAtMs = nowMs,
                    source = source,
                )
            )
        }
    }

    private suspend fun recordHistoricalPointIfMissing(
        asin: String,
        priceCents: Int,
        timestampMs: Long,
        source: String,
    ) {
        if (priceCents <= 0) return
        val existing = dao.getSnapshotsForAsinOnce(asin)
        val alreadyHasNearTs = existing.any { kotlin.math.abs(it.recordedAtMs - timestampMs) < 6 * 60 * 60 * 1000L }
        if (!alreadyHasNearTs) {
            dao.insertSnapshot(
                PriceSnapshotEntity(
                    asin = asin,
                    priceCents = priceCents,
                    listPriceCents = null,
                    recordedAtMs = timestampMs,
                    source = source,
                )
            )
        }
    }

    fun sendTestNotificationForLatestOrSample(): Boolean {
        if (!notificationHelper.hasNotificationPermission()) return false
        notificationHelper.postDealAlertNotification(
            asin = "B00U26V4VQ",
            title = "DealScout Notification Verification — Tap to open Amazon",
            currentPriceCents = 2499,
            historicalAvgCents = 4499,
            discountPercent = 44,
            statusLabel = VerificationStatus.GENUINE_DEAL.label,
        )
        return true
    }
}
