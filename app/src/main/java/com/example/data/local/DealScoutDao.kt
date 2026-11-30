package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DealScoutDao {

    @Query("SELECT * FROM tracked_items ORDER BY isAlertActive DESC, lastCheckedAtMs DESC")
    fun observeTrackedItems(): Flow<List<TrackedItemEntity>>

    @Query("SELECT * FROM tracked_items")
    suspend fun getTrackedItemsOnce(): List<TrackedItemEntity>

    @Query("SELECT * FROM tracked_items WHERE asin = :asin LIMIT 1")
    suspend fun getTrackedItemByAsin(asin: String): TrackedItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrackedItem(item: TrackedItemEntity)

    @Query("UPDATE tracked_items SET isAlertActive = :active WHERE asin = :asin")
    suspend fun setItemAlertActive(asin: String, active: Boolean)

    @Query("UPDATE tracked_items SET isSpecificWatchlist = :saved WHERE asin = :asin")
    suspend fun setItemSpecificWatchlist(asin: String, saved: Boolean)

    @Query("UPDATE tracked_items SET targetPriceCents = :targetPriceCents, customMinDiscountPercent = :minDiscount WHERE asin = :asin")
    suspend fun updateItemAlertThresholds(asin: String, targetPriceCents: Int?, minDiscount: Int?)

    @Query("DELETE FROM tracked_items WHERE asin = :asin")
    suspend fun deleteTrackedItem(asin: String)

    @Query("SELECT * FROM price_snapshots WHERE asin = :asin ORDER BY recordedAtMs ASC")
    fun observeSnapshotsForAsin(asin: String): Flow<List<PriceSnapshotEntity>>

    @Query("SELECT * FROM price_snapshots ORDER BY recordedAtMs ASC")
    fun observeAllSnapshots(): Flow<List<PriceSnapshotEntity>>

    @Query("SELECT * FROM price_snapshots WHERE asin = :asin ORDER BY recordedAtMs ASC")
    suspend fun getSnapshotsForAsinOnce(asin: String): List<PriceSnapshotEntity>

    @Query("SELECT * FROM price_snapshots WHERE asin = :asin ORDER BY recordedAtMs DESC LIMIT 1")
    suspend fun getLatestSnapshotForAsin(asin: String): PriceSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSnapshot(snapshot: PriceSnapshotEntity)

    @Query("SELECT * FROM watched_queries ORDER BY isActive DESC, label ASC")
    fun observeWatchedQueries(): Flow<List<WatchedQueryEntity>>

    @Query("SELECT * FROM watched_queries WHERE isActive = 1")
    suspend fun getActiveWatchedQueriesOnce(): List<WatchedQueryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWatchedQuery(query: WatchedQueryEntity)

    @Query("DELETE FROM watched_queries WHERE `query` = :query")
    suspend fun deleteWatchedQuery(query: String)

    @Query("SELECT * FROM alert_events ORDER BY triggeredAtMs DESC")
    fun observeAlertEvents(): Flow<List<AlertEventEntity>>

    @Query("SELECT COUNT(*) FROM alert_events WHERE isRead = 0")
    fun observeUnreadAlertCount(): Flow<Int>

    @Query("SELECT * FROM alert_events WHERE asin = :asin ORDER BY triggeredAtMs DESC LIMIT 1")
    suspend fun getLatestAlertForAsin(asin: String): AlertEventEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlertEvent(event: AlertEventEntity)

    @Query("UPDATE alert_events SET isRead = 1")
    suspend fun markAllAlertsRead()

    @Query("UPDATE alert_events SET isRead = 1 WHERE id = :id")
    suspend fun markAlertRead(id: Long)
}
