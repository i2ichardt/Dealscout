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
import com.example.data.remote.GoogleAiFetchOutcome
import com.example.data.remote.GoogleAiModeSearchResult
import com.example.data.remote.GoogleAiModeWebViewFetcher
import com.example.domain.AmazonAppNavigator
import com.example.domain.DiscountVerifier
import com.example.domain.VerificationStatus
import com.example.domain.VerifiedDealAnalysis
import com.example.worker.NotificationHelper
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

data class TrackedItemWithHistory(
    val item: TrackedItemEntity,
    val snapshots: List<PriceSnapshotEntity>,
    val analysis: VerifiedDealAnalysis,
)

data class AiQueueState(
    val activeAsin: String? = null,
    val queuedAsins: Set<String> = emptySet(),
) {
    val totalPending: Int
        get() = queuedAsins.size + (if (activeAsin != null) 1 else 0)
}

data class ScanSummary(
    val scannedItems: Int,
    val scannedQueries: Int,
    val alertsTriggered: Int,
    val captchaUrl: String? = null,
    val aiAuthAsin: String? = null,
    val errorMessage: String? = null,
)

class DealRepository(
    private val dao: DealScoutDao,
    private val settingsRepo: SettingsRepository,
    private val amazonService: AmazonDirectService,
    private val googleAiFetcher: GoogleAiModeWebViewFetcher,
    private val notificationHelper: NotificationHelper,
) {
    companion object {
        private val BADGE_PCT_REGEX = Regex("""(\d{1,2})%""")
    }

    private val aiQueueMutex = Mutex()
    private val _aiQueueState = MutableStateFlow(AiQueueState())
    val aiQueueState: StateFlow<AiQueueState> = _aiQueueState.asStateFlow()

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
                snapshots = snaps,
                minDiscountPercent = minDiscount,
                verifyAgainstHistory = settings.verifyAgainstHistory,
                targetPriceCents = item.targetPriceCents,
                aiAvgCents = item.aiAvgPriceCents,
                aiLowCents = item.aiLowPriceCents,
                aiHighCents = item.aiHighPriceCents,
            )
                val resolvedItem = if (AmazonDirectService.normalizeImageUrl(item.imageUrl) != null) {
                    item.copy(imageUrl = AmazonDirectService.normalizeImageUrl(item.imageUrl))
                } else {
                    item.copy(imageUrl = AmazonDirectService.asinFallbackImageUrl(item.asin))
                }
                TrackedItemWithHistory(
                    item = resolvedItem,
                    snapshots = snaps,
                    analysis = analysis,
                )
            }.sortedWith(
                compareByDescending<TrackedItemWithHistory> { it.analysis.displayDiscountPercent }
                    .thenByDescending { it.analysis.claimedDiscountPercent }
                    .thenByDescending { it.item.lastCheckedAtMs },
            )
        }

    suspend fun findSpecificItemsOnAmazon(query: String): AmazonFetchResult<List<AmazonProductListing>> {
        val clean = query.trim()
        if (clean.isBlank()) return AmazonFetchResult.Error("Enter an item name, URL, or ASIN to search Amazon.")
        val directAsin = AmazonAppNavigator.extractAsin(clean)
        if (directAsin != null) {
            return when (val res = amazonService.fetchProductPage(directAsin, "Monitored Items")) {
                is AmazonFetchResult.Success -> AmazonFetchResult.Success(listOf(res.data))
                is AmazonFetchResult.CaptchaRequired -> res
                is AmazonFetchResult.Error -> res
            }
        }
        return amazonService.searchDeals(clean, minDiscountPercent = 0, filterByDiscountOnAmazon = false)
    }

    suspend fun saveSpecificListingToMonitor(
        listing: AmazonProductListing,
        targetPriceDollars: Double? = null,
        customMinDiscountPercent: Int? = null,
    ): AmazonFetchResult<TrackedItemEntity> {
        val now = System.currentTimeMillis()
        val existing = dao.getTrackedItemByAsin(listing.asin)
        val detailed = (amazonService.fetchProductPage(listing.asin, "Monitored Items") as? AmazonFetchResult.Success)?.data
            ?: listing
        val aiHistory = (googleAiFetcher.fetchPriceHistory(
            asin = detailed.asin,
            title = detailed.title,
            currentPriceCents = detailed.currentPriceCents,
        ) as? GoogleAiFetchOutcome.Success)?.result

        val resolvedPriceCents = detailed.currentPriceCents.takeIf { it > 0 }
            ?: listing.currentPriceCents.takeIf { it > 0 }
            ?: existing?.currentPriceCents
            ?: 0
        val targetCents = targetPriceDollars?.takeIf { it > 0.0 }?.let { (it * 100.0).roundToInt() }
        val entity = TrackedItemEntity(
            asin = detailed.asin,
            title = detailed.title,
            imageUrl = AmazonDirectService.normalizeImageUrl(detailed.imageUrl)
                ?: AmazonDirectService.normalizeImageUrl(listing.imageUrl)
                ?: AmazonDirectService.normalizeImageUrl(existing?.imageUrl)
                ?: AmazonDirectService.asinFallbackImageUrl(detailed.asin),
            categoryQuery = existing?.categoryQuery ?: "Monitored Items",
            currentPriceCents = resolvedPriceCents,
            listPriceCents = detailed.listPriceCents ?: existing?.listPriceCents,
            aiAvgPriceCents = aiHistory?.averagePriceCents ?: existing?.aiAvgPriceCents,
            aiLowPriceCents = aiHistory?.lowestPriceCents ?: existing?.aiLowPriceCents,
            aiHighPriceCents = aiHistory?.highestPriceCents ?: existing?.aiHighPriceCents,
            aiSummary = aiHistory?.summary ?: existing?.aiSummary,
            aiLastFetchedAtMs = if (aiHistory != null) now else existing?.aiLastFetchedAtMs,
            targetPriceCents = targetCents ?: existing?.targetPriceCents,
            customMinDiscountPercent = customMinDiscountPercent ?: existing?.customMinDiscountPercent,
            rating = detailed.rating ?: existing?.rating,
            reviewCount = detailed.reviewCount ?: existing?.reviewCount,
            dealBadge = detailed.dealBadge ?: existing?.dealBadge,
            isAlertActive = true,
            isSpecificWatchlist = true,
            lastCheckedAtMs = now,
            createdAtMs = existing?.createdAtMs ?: now,
        )
        dao.upsertTrackedItem(entity)
        recordSnapshotIfNeeded(
            asin = entity.asin,
            priceCents = entity.currentPriceCents,
            listPriceCents = entity.listPriceCents,
            nowMs = now,
            source = "AMAZON_PRODUCT",
        )
        evaluateAndNotifyIfQualifies(entity, settingsRepo.getSettingsOnce(), sendNotifications = true)
        return AmazonFetchResult.Success(entity)
    }

    suspend fun verifyItemWithAiSearch(asin: String): GoogleAiFetchOutcome {
        val existing = dao.getTrackedItemByAsin(asin)
            ?: return GoogleAiFetchOutcome.Error("Item $asin is not tracked.")
        _aiQueueState.value = _aiQueueState.value.copy(
            activeAsin = asin,
            queuedAsins = _aiQueueState.value.queuedAsins - asin,
        )
        return try {
            val outcome = googleAiFetcher.fetchPriceHistory(
                asin = existing.asin,
                title = existing.title,
                currentPriceCents = existing.currentPriceCents,
            )
            if (outcome is GoogleAiFetchOutcome.Success) {
                saveAiModePriceHistory(outcome.result)
            }
            outcome
        } finally {
            if (_aiQueueState.value.activeAsin == asin) {
                _aiQueueState.value = _aiQueueState.value.copy(activeAsin = null)
            }
        }
    }

    suspend fun verifyUnverifiedItemsWithAi(): ScanSummary = aiQueueMutex.withLock {
        val settings = settingsRepo.getSettingsOnce()
        // Wait briefly if Activity Compose GoogleAiBackgroundHost is still attaching on startup
        if (!googleAiFetcher.isHostAttached) {
            repeat(12) {
                if (googleAiFetcher.isHostAttached) return@repeat
                delay(250L)
            }
        }
        if (!googleAiFetcher.isHostAttached) {
            return@withLock ScanSummary(scannedItems = 0, scannedQueries = 0, alertsTriggered = 0)
        }

        val unverified = dao.getTrackedItemsOnce()
            .filter { it.aiLastFetchedAtMs == null }
            .sortedByDescending { item ->
                val list = item.listPriceCents
                if (list != null && list > item.currentPriceCents && list > 0) {
                    (((list - item.currentPriceCents) * 100.0) / list).roundToInt()
                } else {
                    0
                }
            }
            .take(maxOf(settings.maxResultsPerQuery * 2, 50))

        if (unverified.isEmpty()) {
            _aiQueueState.value = AiQueueState()
            return@withLock ScanSummary(scannedItems = 0, scannedQueries = 0, alertsTriggered = 0)
        }

        var verifiedCount = 0
        var alertsTriggered = 0
        var rendererFailures = 0
        val now = System.currentTimeMillis()
        val remaining = unverified.map { it.asin }.toMutableSet()

        try {
            _aiQueueState.value = AiQueueState(activeAsin = null, queuedAsins = remaining.toSet())
            for (item in unverified) {
                if (rendererFailures >= 2 || !googleAiFetcher.isHostAttached) break
                remaining.remove(item.asin)
                _aiQueueState.value = AiQueueState(
                    activeAsin = item.asin,
                    queuedAsins = remaining.toSet(),
                )
                when (val outcome = googleAiFetcher.fetchPriceHistory(item.asin, item.title, item.currentPriceCents)) {
                    is GoogleAiFetchOutcome.InteractiveAuthRequired -> {
                        return@withLock ScanSummary(
                            scannedItems = verifiedCount,
                            scannedQueries = 0,
                            alertsTriggered = alertsTriggered,
                            aiAuthAsin = item.asin,
                        )
                    }
                    is GoogleAiFetchOutcome.Error -> {
                        if (outcome.isRendererFailure) rendererFailures++
                    }
                    is GoogleAiFetchOutcome.Success -> {
                        rendererFailures = 0
                        verifiedCount++
                        val r = outcome.result
                        val updated = item.copy(
                            aiAvgPriceCents = r.averagePriceCents,
                            aiLowPriceCents = r.lowestPriceCents ?: item.aiLowPriceCents,
                            aiHighPriceCents = r.highestPriceCents ?: item.aiHighPriceCents,
                            aiSummary = r.summary ?: item.aiSummary,
                            aiLastFetchedAtMs = now,
                        )
                        dao.upsertTrackedItem(updated)
                        if (updated.isAlertActive && evaluateAndNotifyIfQualifies(updated, settings, sendNotifications = true)) {
                            alertsTriggered++
                        }
                    }
                }
                delay(300L)
            }
        } finally {
            _aiQueueState.value = AiQueueState()
        }

        return@withLock ScanSummary(
            scannedItems = verifiedCount,
            scannedQueries = 0,
            alertsTriggered = alertsTriggered,
            errorMessage = if (rendererFailures >= 2) {
                "Background WebView reset repeatedly; tap an item to open Google AI Mode directly."
            } else {
                null
            },
        )
    }

    suspend fun saveAiModePriceHistory(result: GoogleAiModeSearchResult) {
        if (result.averagePriceCents <= 0) return
        val existing = dao.getTrackedItemByAsin(result.asin) ?: return
        val now = System.currentTimeMillis()
        val updated = existing.copy(
            aiAvgPriceCents = result.averagePriceCents,
            aiLowPriceCents = result.lowestPriceCents ?: existing.aiLowPriceCents,
            aiHighPriceCents = result.highestPriceCents ?: existing.aiHighPriceCents,
            aiSummary = result.summary ?: existing.aiSummary,
            aiLastFetchedAtMs = now,
        )
        dao.upsertTrackedItem(updated)
        evaluateAndNotifyIfQualifies(updated, settingsRepo.getSettingsOnce(), sendNotifications = false)
    }

    suspend fun trackAsinOrUrl(
        input: String,
        targetPriceDollars: Double?,
        customMinDiscountPercent: Int?,
    ): AmazonFetchResult<TrackedItemEntity> {
        val asin = AmazonAppNavigator.extractAsin(input)
            ?: return AmazonFetchResult.Error("Enter a valid Amazon product URL or 10-character ASIN (e.g. B00U26V4VQ).")

        return when (val result = amazonService.fetchProductPage(asin, "Monitored Items")) {
            is AmazonFetchResult.CaptchaRequired -> result
            is AmazonFetchResult.Error -> result
            is AmazonFetchResult.Success -> {
                val listing = result.data
                val now = System.currentTimeMillis()
                val aiHistory = (googleAiFetcher.fetchPriceHistory(
                    asin = asin,
                    title = listing.title,
                    currentPriceCents = listing.currentPriceCents,
                ) as? GoogleAiFetchOutcome.Success)?.result
                val targetCents = targetPriceDollars?.takeIf { it > 0 }?.let { (it * 100.0).roundToInt() }
                val existing = dao.getTrackedItemByAsin(asin)
                val entity = TrackedItemEntity(
                    asin = asin,
                    title = listing.title,
                    imageUrl = AmazonDirectService.normalizeImageUrl(listing.imageUrl)
                        ?: AmazonDirectService.normalizeImageUrl(existing?.imageUrl)
                        ?: AmazonDirectService.asinFallbackImageUrl(asin),
                    categoryQuery = existing?.categoryQuery ?: "Monitored Items",
                    currentPriceCents = listing.currentPriceCents,
                    listPriceCents = listing.listPriceCents,
                    aiAvgPriceCents = aiHistory?.averagePriceCents ?: existing?.aiAvgPriceCents,
                    aiLowPriceCents = aiHistory?.lowestPriceCents ?: existing?.aiLowPriceCents,
                    aiHighPriceCents = aiHistory?.highestPriceCents ?: existing?.aiHighPriceCents,
                    aiSummary = aiHistory?.summary ?: existing?.aiSummary,
                    aiLastFetchedAtMs = if (aiHistory != null) now else existing?.aiLastFetchedAtMs,
                    targetPriceCents = targetCents ?: existing?.targetPriceCents,
                    customMinDiscountPercent = customMinDiscountPercent ?: existing?.customMinDiscountPercent,
                    rating = listing.rating,
                    reviewCount = listing.reviewCount,
                    dealBadge = listing.dealBadge,
                    isAlertActive = true,
                    isSpecificWatchlist = true,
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

    suspend fun setItemSpecificWatchlist(asin: String, saved: Boolean) {
        dao.setItemSpecificWatchlist(asin, saved)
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

    suspend fun runFullDealScan(
        sendNotifications: Boolean,
        verifyHistory: Boolean? = null,
        bypassCache: Boolean = false,
        onProgress: (String) -> Unit = {},
    ): ScanSummary {
        if (bypassCache) {
            amazonService.clearCaches()
        }
        val settings = settingsRepo.getSettingsOnce()
        val shouldVerify = verifyHistory ?: settings.verifyAgainstHistory
        val trackedItems = dao.getTrackedItemsOnce().filter {
            it.isAlertActive && (shouldVerify || it.isSpecificWatchlist)
        }
        val activeQueries = dao.getActiveWatchedQueriesOnce()

        var scannedItems = 0
        var scannedQueries = 0
        var alertsTriggered = 0
        var rendererFailures = 0
        val now = System.currentTimeMillis()
        val aiRefreshWindowMs = 12 * 60 * 60 * 1000L
        val fetchedDpAsins = mutableSetOf<String>()
        val seenSearchAsins = mutableSetOf<String>()

        // Fetch watchlist product pages concurrently (bounded to 3) for much faster refresh times
        if (trackedItems.isNotEmpty()) {
            val captchaRef = AtomicReference<String?>(null)
            val completedCount = AtomicInteger(0)
            val semaphore = Semaphore(3)
            val fetchedListings = coroutineScope {
                trackedItems.map { item ->
                    async {
                        semaphore.withPermit {
                            if (captchaRef.get() != null) return@withPermit item to null
                            val res = amazonService.fetchProductPage(
                                asin = item.asin,
                                categoryQuery = item.categoryQuery,
                                bypassCache = bypassCache,
                            )
                            val done = completedCount.incrementAndGet()
                            onProgress("Checking watchlist ($done/${trackedItems.size})…")
                            when (res) {
                                is AmazonFetchResult.CaptchaRequired -> {
                                    captchaRef.compareAndSet(null, res.url)
                                    item to null
                                }
                                is AmazonFetchResult.Error -> item to null
                                is AmazonFetchResult.Success -> item to res.data
                            }
                        }
                    }
                }.awaitAll()
            }

            captchaRef.get()?.let { captchaUrl ->
                return ScanSummary(scannedItems, scannedQueries, alertsTriggered, captchaUrl = captchaUrl)
            }

            for ((item, listing) in fetchedListings) {
                if (listing == null) continue
                fetchedDpAsins.add(item.asin)
                scannedItems++
                val needsAiRefresh = shouldVerify &&
                    rendererFailures < 2 &&
                    (item.aiLastFetchedAtMs == null || (now - item.aiLastFetchedAtMs) > aiRefreshWindowMs)
                val aiOutcome = if (needsAiRefresh) {
                    googleAiFetcher.fetchPriceHistory(item.asin, listing.title, listing.currentPriceCents)
                } else null
                if (aiOutcome is GoogleAiFetchOutcome.InteractiveAuthRequired) {
                    return ScanSummary(
                        scannedItems = scannedItems,
                        scannedQueries = scannedQueries,
                        alertsTriggered = alertsTriggered,
                        aiAuthAsin = item.asin,
                    )
                }
                if (aiOutcome is GoogleAiFetchOutcome.Error && aiOutcome.isRendererFailure) {
                    rendererFailures++
                } else if (aiOutcome is GoogleAiFetchOutcome.Success) {
                    rendererFailures = 0
                }
                val aiResult = (aiOutcome as? GoogleAiFetchOutcome.Success)?.result

                val updated = item.copy(
                    title = listing.title,
                    imageUrl = AmazonDirectService.normalizeImageUrl(listing.imageUrl)
                        ?: AmazonDirectService.normalizeImageUrl(item.imageUrl)
                        ?: AmazonDirectService.asinFallbackImageUrl(item.asin),
                    currentPriceCents = listing.currentPriceCents,
                    listPriceCents = listing.listPriceCents ?: item.listPriceCents,
                    aiAvgPriceCents = aiResult?.averagePriceCents ?: item.aiAvgPriceCents,
                    aiLowPriceCents = aiResult?.lowestPriceCents ?: item.aiLowPriceCents,
                    aiHighPriceCents = aiResult?.highestPriceCents ?: item.aiHighPriceCents,
                    aiSummary = aiResult?.summary ?: item.aiSummary,
                    aiLastFetchedAtMs = if (aiResult != null) now else item.aiLastFetchedAtMs,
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

        var lastQueryError: String? = null
        var captchaUrlNeeded: String? = null
        val backfillQueue = mutableListOf<TrackedItemEntity>()
        val pagesPerQuery = ((settings.maxResultsPerQuery + 15) / 16).coerceIn(1, 5)
        for ((qIdx, wq) in activeQueries.withIndex()) {
            onProgress("Scanning ${wq.label} (${qIdx + 1}/${activeQueries.size})…")
            when (
                val res = amazonService.searchDeals(
                    query = wq.query,
                    minDiscountPercent = settings.minDiscountPercent,
                    filterByDiscountOnAmazon = true,
                    maxPages = pagesPerQuery,
                    bypassCache = bypassCache,
                    onProgress = { step -> onProgress("${wq.label}: $step") },
                )
            ) {
                is AmazonFetchResult.CaptchaRequired -> {
                    if (captchaUrlNeeded == null) {
                        captchaUrlNeeded = res.url
                    }
                    lastQueryError = "Amazon requested verification for ${wq.label}."
                }
                is AmazonFetchResult.Error -> {
                    lastQueryError = res.message
                }
                is AmazonFetchResult.Success -> {
                    scannedQueries++
                    var dealMatches = 0
                    onProgress("${wq.label}: Checking ${res.data.size} results…")

                    val primaryDeals = res.data.filter { listing ->
                        val ref = listing.listPriceCents
                        val claimedPct = if (ref != null && ref > listing.currentPriceCents && listing.currentPriceCents > 0) {
                            (((ref - listing.currentPriceCents) * 100.0) / ref).roundToInt()
                        } else {
                            0
                        }
                        val badgePct = listing.dealBadge?.let {
                            BADGE_PCT_REGEX.find(it)?.groupValues?.getOrNull(1)?.toIntOrNull()
                        } ?: 0
                        claimedPct >= settings.minDiscountPercent ||
                            badgePct >= settings.minDiscountPercent ||
                            (listing.dealBadge != null && claimedPct == 0 && badgePct == 0)
                    }
                    val secondaryDeals = res.data.filter { (it.listPriceCents ?: 0) > it.currentPriceCents }
                    val candidateLimit = settings.maxResultsPerQuery
                    val orderedCandidates = LinkedHashMap<String, AmazonProductListing>()
                    primaryDeals.forEach { orderedCandidates[it.asin] = it }
                    if (orderedCandidates.size < candidateLimit) {
                        secondaryDeals.forEach { orderedCandidates.putIfAbsent(it.asin, it) }
                    }
                    if (orderedCandidates.size < minOf(candidateLimit, 12)) {
                        res.data.forEach { orderedCandidates.putIfAbsent(it.asin, it) }
                    }

                    for (candidate in orderedCandidates.values.take(candidateLimit)) {
                        if (!seenSearchAsins.add(candidate.asin)) continue
                        scannedItems++
                        val existing = dao.getTrackedItemByAsin(candidate.asin)

                        recordSnapshotIfNeeded(
                            asin = candidate.asin,
                            priceCents = candidate.currentPriceCents,
                            listPriceCents = candidate.listPriceCents,
                            nowMs = now,
                            source = "AMAZON_SEARCH",
                        )

                        val needsAiRefresh = shouldVerify &&
                            rendererFailures < 2 &&
                            (existing?.aiLastFetchedAtMs == null || (now - existing.aiLastFetchedAtMs) > aiRefreshWindowMs)
                        val aiOutcome = if (needsAiRefresh) {
                            googleAiFetcher.fetchPriceHistory(
                                asin = candidate.asin,
                                title = candidate.title,
                                currentPriceCents = candidate.currentPriceCents,
                            )
                        } else null

                        if (aiOutcome is GoogleAiFetchOutcome.InteractiveAuthRequired) {
                            return ScanSummary(
                                scannedItems = scannedItems,
                                scannedQueries = scannedQueries,
                                alertsTriggered = alertsTriggered,
                                aiAuthAsin = candidate.asin,
                            )
                        }
                        if (aiOutcome is GoogleAiFetchOutcome.Error && aiOutcome.isRendererFailure) {
                            rendererFailures++
                        } else if (aiOutcome is GoogleAiFetchOutcome.Success) {
                            rendererFailures = 0
                        }
                        val aiResult = (aiOutcome as? GoogleAiFetchOutcome.Success)?.result

                        val snaps = dao.getSnapshotsForAsinOnce(candidate.asin)
                        val analysis = DiscountVerifier.analyze(
                            currentPriceCents = candidate.currentPriceCents,
                            listPriceCents = candidate.listPriceCents ?: existing?.listPriceCents,
                            snapshots = snaps,
                            minDiscountPercent = settings.minDiscountPercent,
                            verifyAgainstHistory = if (shouldVerify) settings.verifyAgainstHistory else false,
                            aiAvgCents = aiResult?.averagePriceCents ?: existing?.aiAvgPriceCents,
                            aiLowCents = aiResult?.lowestPriceCents ?: existing?.aiLowPriceCents,
                            aiHighCents = aiResult?.highestPriceCents ?: existing?.aiHighPriceCents,
                        )

                        val shouldSave = !shouldVerify ||
                            analysis.isVerifiedByAi ||
                            analysis.meetsThreshold ||
                            analysis.status == VerificationStatus.INFLATED_LIST_PRICE ||
                            existing != null

                        if (shouldSave) {
                            if (analysis.meetsThreshold || (!shouldVerify && analysis.claimedDiscountPercent >= settings.minDiscountPercent)) {
                                dealMatches++
                            }
                            val existingNormalized = AmazonDirectService.normalizeImageUrl(existing?.imageUrl)
                            val candidateNormalized = AmazonDirectService.normalizeImageUrl(candidate.imageUrl)
                            val resolvedNonFallback = when {
                                candidateNormalized != null && !AmazonDirectService.isFallbackAsinUrl(candidateNormalized) -> candidateNormalized
                                existingNormalized != null && !AmazonDirectService.isFallbackAsinUrl(existingNormalized) -> existingNormalized
                                else -> null
                            }
                            val initialImageUrl = resolvedNonFallback
                                ?: candidateNormalized
                                ?: existingNormalized
                                ?: AmazonDirectService.asinFallbackImageUrl(candidate.asin)

                            val entity = TrackedItemEntity(
                                asin = candidate.asin,
                                title = candidate.title,
                                imageUrl = initialImageUrl,
                                categoryQuery = wq.label,
                                currentPriceCents = candidate.currentPriceCents,
                                listPriceCents = candidate.listPriceCents ?: existing?.listPriceCents,
                                aiAvgPriceCents = aiResult?.averagePriceCents ?: existing?.aiAvgPriceCents,
                                aiLowPriceCents = aiResult?.lowestPriceCents ?: existing?.aiLowPriceCents,
                                aiHighPriceCents = aiResult?.highestPriceCents ?: existing?.aiHighPriceCents,
                                aiSummary = aiResult?.summary ?: existing?.aiSummary,
                                aiLastFetchedAtMs = if (aiResult != null) now else existing?.aiLastFetchedAtMs,
                                targetPriceCents = existing?.targetPriceCents,
                                customMinDiscountPercent = existing?.customMinDiscountPercent,
                                rating = candidate.rating ?: existing?.rating,
                                reviewCount = candidate.reviewCount ?: existing?.reviewCount,
                                dealBadge = candidate.dealBadge ?: existing?.dealBadge,
                                isAlertActive = existing?.isAlertActive ?: true,
                                isSpecificWatchlist = existing?.isSpecificWatchlist ?: false,
                                lastCheckedAtMs = now,
                                createdAtMs = existing?.createdAtMs ?: now,
                            )
                            dao.upsertTrackedItem(entity)
                            if (resolvedNonFallback == null) {
                                backfillQueue.add(entity)
                            }
                            if (shouldVerify && entity.isAlertActive && evaluateAndNotifyIfQualifies(entity, settings, sendNotifications)) {
                                alertsTriggered++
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

        val filteredBackfill = backfillQueue.filterNot { it.asin in fetchedDpAsins }
        if (filteredBackfill.isNotEmpty() && captchaUrlNeeded == null) {
            backfillMissingProductDetails(filteredBackfill, onProgress)
        }

        settingsRepo.updateLastBackgroundScan(now)
        return ScanSummary(
            scannedItems = scannedItems,
            scannedQueries = scannedQueries,
            alertsTriggered = alertsTriggered,
            captchaUrl = if (scannedQueries == 0) captchaUrlNeeded else null,
            errorMessage = if (scannedQueries == 0) lastQueryError else null,
        )
    }

    private suspend fun backfillMissingProductDetails(
        items: List<TrackedItemEntity>,
        onProgress: (String) -> Unit = {},
    ) = coroutineScope {
        val uniqueItems = items.distinctBy { it.asin }
        val completed = AtomicInteger(0)
        val captchaHit = AtomicBoolean(false)
        onProgress("Loading ${uniqueItems.size} product photo(s)…")
        val semaphore = Semaphore(3)
        uniqueItems.map { item ->
            async {
                semaphore.withPermit {
                    if (captchaHit.get()) return@withPermit
                    delay(60L)
                    val prodRes = amazonService.fetchProductImageAndPartialDetails(item.asin, item.categoryQuery)
                    val done = completed.incrementAndGet()
                    onProgress("Loading photos ($done/${uniqueItems.size})…")
                    when (prodRes) {
                        is AmazonFetchResult.CaptchaRequired -> {
                            captchaHit.set(true)
                        }
                        is AmazonFetchResult.Error -> Unit
                        is AmazonFetchResult.Success -> {
                            val listing = prodRes.data ?: return@withPermit
                            val dpImage = AmazonDirectService.normalizeImageUrl(listing.imageUrl)
                            val updatedImage = if (dpImage != null && !AmazonDirectService.isFallbackAsinUrl(dpImage)) {
                                dpImage
                            } else {
                                dpImage ?: item.imageUrl
                            }
                            val updated = item.copy(
                                imageUrl = updatedImage,
                                currentPriceCents = if (listing.currentPriceCents > 0) listing.currentPriceCents else item.currentPriceCents,
                                listPriceCents = listing.listPriceCents ?: item.listPriceCents,
                                rating = item.rating ?: listing.rating,
                                reviewCount = item.reviewCount ?: listing.reviewCount,
                                dealBadge = item.dealBadge ?: listing.dealBadge,
                            )
                            if (updated != item) {
                                dao.upsertTrackedItem(updated)
                            }
                        }
                    }
                }
            }
        }.awaitAll()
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
            snapshots = snaps,
            minDiscountPercent = minDiscount,
            verifyAgainstHistory = settings.verifyAgainstHistory,
            targetPriceCents = item.targetPriceCents,
            aiAvgCents = item.aiAvgPriceCents,
            aiLowCents = item.aiLowPriceCents,
            aiHighCents = item.aiHighPriceCents,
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
                imageUrl = AmazonDirectService.normalizeImageUrl(item.imageUrl)
                    ?: AmazonDirectService.asinFallbackImageUrl(item.asin),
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
