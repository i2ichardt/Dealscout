package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "deal_scout_settings")

data class UserSettings(
    val minDiscountPercent: Int = 25,
    val verifyAgainstHistory: Boolean = true,
    val checkIntervalHours: Int = 6,
    val maxResultsPerQuery: Int = 25,
    val notificationsEnabled: Boolean = true,
    val preferAmazonApp: Boolean = true,
    val defaultSearchQuery: String = "board games",
    val lastBackgroundScanMs: Long = 0L,
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val MIN_DISCOUNT_PERCENT = intPreferencesKey("min_discount_percent")
        val VERIFY_AGAINST_HISTORY = booleanPreferencesKey("verify_against_history")
        val CHECK_INTERVAL_HOURS = intPreferencesKey("check_interval_hours")
        val MAX_RESULTS_PER_QUERY = intPreferencesKey("max_results_per_query")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val PREFER_AMAZON_APP = booleanPreferencesKey("prefer_amazon_app")
        val DEFAULT_SEARCH_QUERY = stringPreferencesKey("default_search_query")
        val LAST_BACKGROUND_SCAN_MS = longPreferencesKey("last_background_scan_ms")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        UserSettings(
            minDiscountPercent = (prefs[Keys.MIN_DISCOUNT_PERCENT] ?: 25).coerceIn(5, 85),
            verifyAgainstHistory = prefs[Keys.VERIFY_AGAINST_HISTORY] ?: true,
            checkIntervalHours = prefs[Keys.CHECK_INTERVAL_HOURS] ?: 6,
            maxResultsPerQuery = (prefs[Keys.MAX_RESULTS_PER_QUERY] ?: 25).coerceIn(10, 100),
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
            preferAmazonApp = prefs[Keys.PREFER_AMAZON_APP] ?: true,
            defaultSearchQuery = prefs[Keys.DEFAULT_SEARCH_QUERY]?.takeIf { it.isNotBlank() } ?: "board games",
            lastBackgroundScanMs = prefs[Keys.LAST_BACKGROUND_SCAN_MS] ?: 0L,
        )
    }

    suspend fun getSettingsOnce(): UserSettings = settingsFlow.first()

    suspend fun setMinDiscountPercent(percent: Int) {
        context.dataStore.edit { it[Keys.MIN_DISCOUNT_PERCENT] = percent.coerceIn(5, 85) }
    }

    suspend fun setVerifyAgainstHistory(verify: Boolean) {
        context.dataStore.edit { it[Keys.VERIFY_AGAINST_HISTORY] = verify }
    }

    suspend fun setCheckIntervalHours(hours: Int) {
        context.dataStore.edit { it[Keys.CHECK_INTERVAL_HOURS] = hours.coerceIn(1, 24) }
    }

    suspend fun setMaxResultsPerQuery(count: Int) {
        context.dataStore.edit { it[Keys.MAX_RESULTS_PER_QUERY] = count.coerceIn(10, 100) }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun setPreferAmazonApp(prefer: Boolean) {
        context.dataStore.edit { it[Keys.PREFER_AMAZON_APP] = prefer }
    }

    suspend fun setDefaultSearchQuery(query: String) {
        val clean = query.trim().ifBlank { "board games" }
        context.dataStore.edit { it[Keys.DEFAULT_SEARCH_QUERY] = clean }
    }

    suspend fun updateLastBackgroundScan(timestampMs: Long) {
        context.dataStore.edit { it[Keys.LAST_BACKGROUND_SCAN_MS] = timestampMs }
    }
}
