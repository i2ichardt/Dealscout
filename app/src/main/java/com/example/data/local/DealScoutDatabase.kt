package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Database(
    entities = [
        TrackedItemEntity::class,
        PriceSnapshotEntity::class,
        WatchedQueryEntity::class,
        AlertEventEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class DealScoutDatabase : RoomDatabase() {
    abstract fun dealScoutDao(): DealScoutDao

    companion object {
        @Volatile
        private var INSTANCE: DealScoutDatabase? = null

        fun getInstance(context: Context): DealScoutDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun buildDatabase(appContext: Context): DealScoutDatabase {
            return Room.databaseBuilder(
                appContext,
                DealScoutDatabase::class.java,
                "deal_scout.db",
            )
                .fallbackToDestructiveMigration(dropAllTables = true)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        CoroutineScope(Dispatchers.IO).launch {
                            INSTANCE?.dealScoutDao()?.upsertWatchedQuery(
                                WatchedQueryEntity(
                                    query = "board games",
                                    label = "Board Games",
                                    isActive = true,
                                    lastScannedAtMs = null,
                                    lastDealCount = 0,
                                )
                            )
                        }
                    }
                })
                .build()
        }
    }
}
