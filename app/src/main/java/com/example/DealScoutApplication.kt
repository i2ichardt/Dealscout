package com.example

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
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
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(application: Application) {
    private val sharedHttpClient = AmazonDirectService.defaultOkHttpClient()
    val database = DealScoutDatabase.getInstance(application)
    val settingsRepository = SettingsRepository(application)
    val amazonService = AmazonDirectService(sharedHttpClient)
    val googleAiFetcher = GoogleAiModeWebViewFetcher()
    val notificationHelper = NotificationHelper(application)
    val dealRepository = DealRepository(
        dao = database.dealScoutDao(),
        settingsRepo = settingsRepository,
        amazonService = amazonService,
        googleAiFetcher = googleAiFetcher,
        notificationHelper = notificationHelper,
    )
}

class DealScoutApplication : Application(), ImageLoaderFactory {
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

    override fun newImageLoader(): ImageLoader {
        val imageHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", AmazonDirectService.MOBILE_USER_AGENT)
                    .header("Accept", "image/jpeg,image/png,image/webp,*/*;q=0.8")
                    .header("Referer", "https://www.amazon.com/")
                    .build()
                chain.proceed(request)
            }
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(imageHttpClient)
            .allowHardware(false)
            .crossfade(true)
            .respectCacheHeaders(false)
            .build()
    }
}
