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
import com.example.data.repository.SearchListingWithAnalysis
import com.example.data.repository.TrackedItemWithHistory
import com.example.worker.PriceMonitorWorker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "board games",
    val discountFilterOverride: Int? = null,
    val isLoading: Boolean = false,
    val results: List<SearchListingWithAnalysis> = emptyList(),
    val errorMessage: String? = null,
    val hasSearched: Boolean = false,
)

data class DashboardActionState(
    val isScanning: Boolean = false,
    val isAddingItem: Boolean = false,
    val statusMessage: String? = null,
    val captchaUrl: String? = null,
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

    private val _searchState = MutableStateFlow(SearchUiState())
    val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

    private val _dashboardState = MutableStateFlow(DashboardActionState())
    val dashboardState: StateFlow<DashboardActionState> = _dashboardState.asStateFlow()

    fun updateSearchQuery(query: String) {
        _searchState.update { it.copy(query = query) }
    }

    fun updateSearchDiscountOverride(percent: Int?) {
        _searchState.update { it.copy(discountFilterOverride = percent) }
    }

    fun executeAmazonSearch(queryOverride: String? = null) {
        val targetQuery = (queryOverride ?: _searchState.value.query).trim().ifBlank { "board games" }
        _searchState.update {
            it.copy(query = targetQuery, isLoading = true, errorMessage = null, hasSearched = true)
        }
        viewModelScope.launch {
            when (val res = repository.searchAmazon(targetQuery, _searchState.value.discountFilterOverride)) {
                is AmazonFetchResult.Success -> {
                    _searchState.update {
                        it.copy(isLoading = false, results = res.data, errorMessage = null)
                    }
                }
                is AmazonFetchResult.CaptchaRequired -> {
                    _searchState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = "Amazon requested quick browser verification.",
                        )
                    }
                    _dashboardState.update { it.copy(captchaUrl = res.url) }
                }
                is AmazonFetchResult.Error -> {
                    _searchState.update {
                        it.copy(isLoading = false, errorMessage = res.message)
                    }
                }
            }
        }
    }

    fun fetchCamelTopDrops() {
        val filterQuery = _searchState.value.query.trim()
        _searchState.update {
            it.copy(isLoading = true, errorMessage = null, hasSearched = true)
        }
        viewModelScope.launch {
            when (val res = repository.fetchCamelTopDrops(filterQuery, _searchState.value.discountFilterOverride)) {
                is AmazonFetchResult.Success -> {
                    _searchState.update {
                        it.copy(isLoading = false, results = res.data, errorMessage = null)
                    }
                }
                is AmazonFetchResult.CaptchaRequired -> {
                    _searchState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = "CamelCamelCamel requested quick browser verification.",
                        )
                    }
                    _dashboardState.update { it.copy(captchaUrl = res.url) }
                }
                is AmazonFetchResult.Error -> {
                    _searchState.update {
                        it.copy(isLoading = false, errorMessage = res.message)
                    }
                }
            }
        }
    }

    fun refreshCamelHistoryForItem(asin: String) {
        viewModelScope.launch {
            when (val res = repository.enrichItemWithCamelHistory(asin)) {
                is AmazonFetchResult.Success -> {
                    _dashboardState.update {
                        it.copy(statusMessage = "Updated CamelCamelCamel price history for $asin.")
                    }
                }
                is AmazonFetchResult.CaptchaRequired -> {
                    _dashboardState.update { it.copy(captchaUrl = res.url) }
                }
                is AmazonFetchResult.Error -> {
                    _dashboardState.update { it.copy(statusMessage = res.message) }
                }
            }
        }
    }

    fun trackSearchListing(listing: AmazonProductListing) {
        viewModelScope.launch {
            repository.trackListing(listing)
            // Reflect updated tracking state in current search list
            _searchState.update { state ->
                state.copy(
                    results = state.results.map {
                        if (it.listing.asin == listing.asin) it.copy(isTracked = true) else it
                    }
                )
            }
            _dashboardState.update { it.copy(statusMessage = "Tracking ${listing.title.take(32)}...") }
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
                            statusMessage = "Now tracking ${res.data.title.take(36)}",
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
            _dashboardState.update { it.copy(isScanning = true, statusMessage = null) }
            val summary = repository.runFullDealScan(sendNotifications = true)
            if (summary.captchaUrl != null) {
                _dashboardState.update {
                    it.copy(
                        isScanning = false,
                        captchaUrl = summary.captchaUrl,
                        statusMessage = "Amazon verification needed to complete scan.",
                    )
                }
            } else {
                val msg = "Scanned ${summary.scannedItems} items & ${summary.scannedQueries} searches. " +
                    "${summary.alertsTriggered} new verified deal alert(s)."
                _dashboardState.update {
                    it.copy(isScanning = false, statusMessage = msg)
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

    fun dismissCaptchaDialog(retryAfterSuccess: Boolean = false) {
        _dashboardState.update { it.copy(captchaUrl = null) }
        if (retryAfterSuccess) {
            if (_searchState.value.hasSearched) {
                executeAmazonSearch()
            } else {
                runManualScan()
            }
        }
    }

    fun clearStatusMessage() {
        _dashboardState.update { it.copy(statusMessage = null) }
    }

    fun toggleItemAlert(asin: String, active: Boolean) {
        viewModelScope.launch { repository.setItemAlertActive(asin, active) }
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
        viewModelScope.launch { settingsRepo.setVerifyAgainstHistory(verify) }
    }

    fun setCheckIntervalHours(hours: Int) {
        viewModelScope.launch {
            settingsRepo.setCheckIntervalHours(hours)
            PriceMonitorWorker.schedulePeriodic(app, hours)
        }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setNotificationsEnabled(enabled) }
    }

    fun setPreferAmazonApp(prefer: Boolean) {
        viewModelScope.launch { settingsRepo.setPreferAmazonApp(prefer) }
    }

    fun setDefaultSearchQuery(query: String) {
        viewModelScope.launch { settingsRepo.setDefaultSearchQuery(query) }
    }

    fun sendTestNotification(): Boolean = repository.sendTestNotificationForLatestOrSample()

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
            return DealScoutViewModel(application) as T
        }
    }
}
