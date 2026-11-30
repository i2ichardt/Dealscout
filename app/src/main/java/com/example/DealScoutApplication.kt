package com.example

import android.app.Application
import com.example.data.local.DealScoutDatabase
import com.example.data.local.SettingsRepository
import com.example.data.remote.AmazonDirectService
import com.example.data.remote.GoogleAiModeWebViewFetcher
import com.example.data.repository.DealRepository
import com.example.worker.NotificationHelper
import com.example.worker.PriceMonitorWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
    private val sharedHttpClient = AmazonDirectService.defaultOkHttpClient()
    val database = DealScoutDatabase.getInstance(application)
    val settingsRepository = SettingsRepository(application)
    val amazonService = AmazonDirectService(sharedHttpClient)
    val googleAiFetcher = GoogleAiModeWebViewFetcher(application)
    val notificationHelper = NotificationHelper(application)
    val dealRepository = DealRepository(
        dao = database.dealScoutDao(),
        settingsRepo = settingsRepository,
        amazonService = amazonService,
        googleAiFetcher = googleAiFetcher,
        notificationHelper = notificationHelper,
    )
}

class DealScoutApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notificationHelper.ensureNotificationChannel()

        CoroutineScope(Dispatchers.IO).launch {
            val settings = container.settingsRepository.getSettingsOnce()
            PriceMonitorWorker.schedulePeriodic(this@DealScoutApplication, settings.checkIntervalHours)
        }
    }
}
