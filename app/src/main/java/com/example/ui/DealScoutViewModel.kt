package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.DealScoutApplication
import com.example.data.local.AlertEventEntity
import com.example.data.local.UserSettings
import com.example.data.local.WatchedQueryEntity
import com.example.data.remote.AmazonFetchResult
import com.example.data.remote.AmazonProductListing
import com.example.data.remote.GoogleAiFetchOutcome
import com.example.data.remote.GoogleAiModeSearchResult
import com.example.data.repository.AiQueueState
import com.example.data.repository.TrackedItemWithHistory
import com.example.worker.PriceMonitorWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MonitorLookupState(
    val query: String = "",
    val isSearching: Boolean = false,
    val matches: List<AmazonProductListing> = emptyList(),
    val errorMessage: String? = null,
)

data class DashboardActionState(
    val isScanning: Boolean = false,
    val scanProgressText: String? = null,
    val isAddingItem: Boolean = false,
    val statusMessage: String? = null,
    val captchaUrl: String? = null,
    val aiModeSearchAsin: String? = null,
    val selectedTrendAsin: String? = null,
    val detailSheetAsin: String? = null,
)

class DealScoutViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as DealScoutApplication
    private val repository = app.container.dealRepository
    private val settingsRepo = app.container.settingsRepository

    val settings: StateFlow<UserSettings> = repository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    val trackedItems: StateFlow<List<TrackedItemWithHistory>> = repository.trackedItemsWithHistoryFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val watchedQueries: StateFlow<List<WatchedQueryEntity>> = repository.watchedQueriesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val alertEvents: StateFlow<List<AlertEventEntity>> = repository.alertEventsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val unreadAlertCount: StateFlow<Int> = repository.unreadAlertCountFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val aiQueueState: StateFlow<AiQueueState> = repository.aiQueueState

    private val _dashboardState = MutableStateFlow(DashboardActionState())
    val dashboardState: StateFlow<DashboardActionState> = _dashboardState.asStateFlow()

    private val _monitorLookupState = MutableStateFlow(MonitorLookupState())
    val monitorLookupState: StateFlow<MonitorLookupState> = _monitorLookupState.asStateFlow()

    private val _onlyAiVerified = MutableStateFlow(false)
    val onlyAiVerified: StateFlow<Boolean> = _onlyAiVerified.asStateFlow()

    private var autoVerifyJob: Job? = null
    private var monitorLookupJob: Job? = null
    @Volatile
    private var rescanAiRequested: Boolean = false

    init {
        viewModelScope.launch {
            delay(1200L)
            if (settingsRepo.getSettingsOnce().verifyAgainstHistory) {
                verifyUnverifiedItemsInBackground()
            }
        }
    }

    fun setOnlyAiVerified(enabled: Boolean) {
        _onlyAiVerified.value = enabled
        if (enabled && trackedItems.value.any { it.item.aiLastFetchedAtMs == null }) {
            verifyUnverifiedItemsInBackground()
        }
    }

    fun updateMonitorLookupQuery(query: String) {
        _monitorLookupState.update { it.copy(query = query) }
    }

    fun findSpecificItemsToMonitor() {
        val q = _monitorLookupState.value.query.trim()
        if (q.isBlank()) return
        monitorLookupJob?.cancel()
        _monitorLookupState.update { it.copy(isSearching = true, errorMessage = null) }
        monitorLookupJob = viewModelScope.launch {
            when (val res = repository.findSpecificItemsOnAmazon(q)) {
                is AmazonFetchResult.Success -> {
                    _monitorLookupState.update {
                        it.copy(isSearching = false, matches = res.data, errorMessage = null)
                    }
                }
                is AmazonFetchResult.CaptchaRequired -> {
                    _monitorLookupState.update {
                        it.copy(isSearching = false, errorMessage = "Amazon verification requested.")
                    }
                    _dashboardState.update { it.copy(captchaUrl = res.url) }
                }
                is AmazonFetchResult.Error -> {
                    _monitorLookupState.update {
                        it.copy(isSearching = false, errorMessage = res.message)
                    }
                }
            }
        }
    }

    fun saveSpecificListingToMonitor(listing: AmazonProductListing) {
        viewModelScope.launch {
            _dashboardState.update { it.copy(isAddingItem = true) }
            repository.saveSpecificListingToMonitor(listing)
            _dashboardState.update {
                it.copy(
                    isAddingItem = false,
                    statusMessage = "Saved \"${listing.title.take(30)}\" to monitored items.",
                )
            }
        }
    }

    fun verifyItemWithAiSearch(asin: String) {
        if (_dashboardState.value.isScanning) return
        viewModelScope.launch {
            _dashboardState.update { it.copy(isScanning = true, statusMessage = null) }
            when (val outcome = repository.verifyItemWithAiSearch(asin)) {
                is GoogleAiFetchOutcome.Success -> {
                    _dashboardState.update {
                        it.copy(
                            isScanning = false,
                            statusMessage = "AI Search verified price history for $asin.",
                        )
                    }
                }
                is GoogleAiFetchOutcome.InteractiveAuthRequired -> {
                    _dashboardState.update {
                        it.copy(
                            isScanning = false,
                            aiModeSearchAsin = asin,
                            statusMessage = "Complete Google check once to continue AI Search.",
                        )
                    }
                }
                is GoogleAiFetchOutcome.Error -> {
                    _dashboardState.update {
                        it.copy(isScanning = false, statusMessage = outcome.message)
                    }
                }
            }
        }
    }

    private fun verifyUnverifiedItemsInBackground() {
        if (autoVerifyJob?.isActive == true) {
            rescanAiRequested = true
            return
        }
        autoVerifyJob = viewModelScope.launch {
            do {
                rescanAiRequested = false
                val summary = repository.verifyUnverifiedItemsWithAi()
                _dashboardState.update {
                    it.copy(
                        aiModeSearchAsin = summary.aiAuthAsin ?: it.aiModeSearchAsin,
                        statusMessage = if (summary.aiAuthAsin != null) {
                            "Complete Google AI Mode verification to continue."
                        } else if (summary.scannedItems > 0) {
                            "AI Search verified ${summary.scannedItems} item(s) in background."
                        } else if (!summary.errorMessage.isNullOrBlank()) {
                            summary.errorMessage
                        } else {
                            it.statusMessage
                        },
                    )
                }
                if (summary.aiAuthAsin != null) break
            } while (rescanAiRequested)
        }
    }

    fun trackAsinOrUrl(input: String, targetPriceDollars: Double?, customMinDiscount: Int?) {
        viewModelScope.launch {
            _dashboardState.update { it.copy(isAddingItem = true, statusMessage = null) }
            when (val res = repository.trackAsinOrUrl(input, targetPriceDollars, customMinDiscount)) {
                is AmazonFetchResult.Success -> {
                    _dashboardState.update {
                        it.copy(
                            isAddingItem = false,
                            selectedTrendAsin = res.data.asin,
                            statusMessage = "Saved ${res.data.title.take(36)} to monitor",
                        )
                    }
                }
                is AmazonFetchResult.CaptchaRequired -> {
                    _dashboardState.update {
                        it.copy(isAddingItem = false, captchaUrl = res.url)
                    }
                }
                is AmazonFetchResult.Error -> {
                    _dashboardState.update {
                        it.copy(isAddingItem = false, statusMessage = res.message)
                    }
                }
            }
        }
    }

    fun runManualScan() {
        if (_dashboardState.value.isScanning) return
        viewModelScope.launch {
            _dashboardState.update {
                it.copy(
                    isScanning = true,
                    scanProgressText = "Preparing Amazon scan…",
                    statusMessage = null,
                )
            }
            val autoVerifyEnabled = settings.value.verifyAgainstHistory || _onlyAiVerified.value
            val summary = repository.runFullDealScan(
                sendNotifications = !autoVerifyEnabled,
                verifyHistory = false,
                bypassCache = true,
                onProgress = { step ->
                    _dashboardState.update { it.copy(scanProgressText = step) }
                },
            )
            if (summary.captchaUrl != null) {
                _dashboardState.update {
                    it.copy(
                        isScanning = false,
                        scanProgressText = null,
                        captchaUrl = summary.captchaUrl,
                        statusMessage = "Verification needed to complete Amazon scan.",
                    )
                }
            } else if (!summary.errorMessage.isNullOrBlank() && summary.scannedItems == 0) {
                _dashboardState.update {
                    it.copy(
                        isScanning = false,
                        scanProgressText = null,
                        statusMessage = summary.errorMessage,
                    )
                }
            } else {
                val msg = if (autoVerifyEnabled && summary.scannedItems > 0) {
                    "Found ${summary.scannedItems} item(s) across ${summary.scannedQueries} category(s). Auto-verifying with Google AI Search..."
                } else if (summary.scannedQueries == 0) {
                    "Enable at least one category in Settings to scan Amazon."
                } else {
                    "Found ${summary.scannedItems} deal(s) across ${summary.scannedQueries} category(s)."
                }
                _dashboardState.update {
                    it.copy(isScanning = false, scanProgressText = null, statusMessage = msg)
                }
                if (autoVerifyEnabled) {
                    verifyUnverifiedItemsInBackground()
                }
            }
        }
    }

    fun selectTrendAsin(asin: String) {
        _dashboardState.update { it.copy(selectedTrendAsin = asin) }
    }

    fun openDetailSheet(asin: String?) {
        _dashboardState.update { it.copy(detailSheetAsin = asin) }
    }

    fun openAiModeSearch(asin: String?) {
        _dashboardState.update { it.copy(aiModeSearchAsin = asin) }
    }

    fun saveAiModeResult(result: GoogleAiModeSearchResult) {
        viewModelScope.launch {
            repository.saveAiModePriceHistory(result)
            _dashboardState.update {
                it.copy(
                    aiModeSearchAsin = null,
                    statusMessage = "Parsed Google AI Mode history for ${result.asin}.",
                )
            }
            if (settingsRepo.getSettingsOnce().verifyAgainstHistory &&
                trackedItems.value.any { it.item.aiLastFetchedAtMs == null }
            ) {
                verifyUnverifiedItemsInBackground()
            }
        }
    }

    fun dismissCaptchaDialog(retryAfterSuccess: Boolean = false) {
        _dashboardState.update { it.copy(captchaUrl = null) }
        if (retryAfterSuccess) {
            runManualScan()
        }
    }

    fun clearStatusMessage() {
        _dashboardState.update { it.copy(statusMessage = null) }
    }

    fun toggleItemAlert(asin: String, active: Boolean) {
        viewModelScope.launch { repository.setItemAlertActive(asin, active) }
    }

    fun toggleSaveToMonitor(asin: String, saved: Boolean) {
        viewModelScope.launch {
            repository.setItemSpecificWatchlist(asin, saved)
            _dashboardState.update {
                it.copy(statusMessage = if (saved) "Saved to Monitor tab." else "Removed from Monitor tab.")
            }
        }
    }

    fun updateItemThreshold(asin: String, targetDollars: Double?, customMinDiscount: Int?) {
        viewModelScope.launch { repository.updateItemAlertThresholds(asin, targetDollars, customMinDiscount) }
    }

    fun deleteTrackedItem(asin: String) {
        viewModelScope.launch {
            repository.deleteTrackedItem(asin)
            if (_dashboardState.value.detailSheetAsin == asin) {
                _dashboardState.update { it.copy(detailSheetAsin = null) }
            }
        }
    }

    fun addWatchedQuery(query: String) {
        viewModelScope.launch { repository.addWatchedQuery(query) }
    }

    fun toggleWatchedQuery(query: WatchedQueryEntity) {
        viewModelScope.launch { repository.toggleWatchedQuery(query) }
    }

    fun deleteWatchedQuery(query: String) {
        viewModelScope.launch { repository.deleteWatchedQuery(query) }
    }

    fun markAllAlertsRead() {
        viewModelScope.launch { repository.markAllAlertsRead() }
    }

    fun markAlertRead(id: Long) {
        viewModelScope.launch { repository.markAlertRead(id) }
    }

    fun setMinDiscountPercent(percent: Int) {
        viewModelScope.launch { settingsRepo.setMinDiscountPercent(percent) }
    }

    fun setVerifyAgainstHistory(verify: Boolean) {
        viewModelScope.launch {
            settingsRepo.setVerifyAgainstHistory(verify)
            if (verify) {
                verifyUnverifiedItemsInBackground()
            }
        }
    }

    fun setCheckIntervalHours(hours: Int) {
        viewModelScope.launch {
            settingsRepo.setCheckIntervalHours(hours)
            PriceMonitorWorker.schedulePeriodic(app, hours, replaceExisting = true)
        }
    }

    fun setMaxResultsPerQuery(count: Int) {
        viewModelScope.launch { settingsRepo.setMaxResultsPerQuery(count) }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setNotificationsEnabled(enabled) }
    }

    fun setPreferAmazonApp(prefer: Boolean) {
        viewModelScope.launch { settingsRepo.setPreferAmazonApp(prefer) }
    }

    fun sendTestNotification(): Boolean = repository.sendTestNotificationForLatestOrSample()

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
            return DealScoutViewModel(application) as T
        }
    }
}
