package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "tracked_items")
data class TrackedItemEntity(
    @PrimaryKey val asin: String,
    val title: String,
    val imageUrl: String?,
    val categoryQuery: String,
    val currentPriceCents: Int,
    val listPriceCents: Int?,
    val amazonTypicalPriceCents: Int?,
    val camelAvgPriceCents: Int? = null,
    val camelLowPriceCents: Int? = null,
    val camelHighPriceCents: Int? = null,
    val camelLastFetchedAtMs: Long? = null,
    val aiAvgPriceCents: Int? = null,
    val aiLowPriceCents: Int? = null,
    val aiHighPriceCents: Int? = null,
    val aiSummary: String? = null,
    val aiLastFetchedAtMs: Long? = null,
    val targetPriceCents: Int?,
    val customMinDiscountPercent: Int?,
    val rating: Float?,
    val reviewCount: Int?,
    val dealBadge: String?,
    val isAlertActive: Boolean = true,
    val isSpecificWatchlist: Boolean = false,
    val lastCheckedAtMs: Long,
    val createdAtMs: Long,
)

@Entity(
    tableName = "price_snapshots",
    indices = [Index(value = ["asin", "recordedAtMs"])],
)
data class PriceSnapshotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val asin: String,
    val priceCents: Int,
    val listPriceCents: Int?,
    val recordedAtMs: Long,
    val source: String,
)

@Entity(tableName = "watched_queries")
data class WatchedQueryEntity(
    @PrimaryKey val query: String,
    val label: String,
    val isActive: Boolean = true,
    val lastScannedAtMs: Long? = null,
    val lastDealCount: Int = 0,
)

@Entity(
    tableName = "alert_events",
    indices = [Index(value = ["triggeredAtMs"])],
)
data class AlertEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val asin: String,
    val title: String,
    val imageUrl: String?,
    val currentPriceCents: Int,
    val historicalAvgCents: Int,
    val genuineDiscountPercent: Int,
    val claimedDiscountPercent: Int,
    val verificationStatus: String,
    val triggeredAtMs: Long,
    val isRead: Boolean = false,
)
