package com.example.data.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

sealed interface GoogleAiFetchOutcome {
    data class Success(val result: GoogleAiModeSearchResult) : GoogleAiFetchOutcome
    data class InteractiveAuthRequired(val url: String) : GoogleAiFetchOutcome
    data class Error(
        val message: String,
        val isRendererFailure: Boolean = false,
    ) : GoogleAiFetchOutcome
}

data class PendingAiSearchRequest(
    val id: Long,
    val asin: String,
    val currentPriceCents: Int,
    val url: String,
    val deferred: CompletableDeferred<GoogleAiFetchOutcome>,
)

/**
 * Coordinates automated background Google Search AI Mode (google.com/search?udm=50) requests
 * through a Compose-hosted AndroidView WebView attached to the foreground Activity Window.
 * Skips headless execution when no Activity host is attached so WorkManager never spawns
 * unattached background Chromium renderer processes.
 */
class GoogleAiModeWebViewFetcher {
    private val fetchMutex = Mutex()
    private val requestCounter = AtomicLong(0L)

    private val _activeRequest = MutableStateFlow<PendingAiSearchRequest?>(null)
    val activeRequest: StateFlow<PendingAiSearchRequest?> = _activeRequest.asStateFlow()

    @Volatile
    var isHostAttached: Boolean = false

    @Volatile
    private var consecutiveRendererCrashes = 0

    @Volatile
    private var rendererCooldownUntilMs = 0L

    suspend fun fetchPriceHistory(
        asin: String,
        title: String,
        currentPriceCents: Int,
        timeoutMs: Long = 18_000L,
    ): GoogleAiFetchOutcome {
        if (!isHostAttached) {
            return GoogleAiFetchOutcome.Error(
                message = "AI Search runs while the app is open.",
                isRendererFailure = false,
            )
        }

        return fetchMutex.withLock {
            val now = System.currentTimeMillis()
            if (now < rendererCooldownUntilMs) {
                return@withLock GoogleAiFetchOutcome.Error(
                    message = "WebView AI Search is cooling down; tap Open WebView to verify manually.",
                    isRendererFailure = true,
                )
            }
            if (!isHostAttached) {
                return@withLock GoogleAiFetchOutcome.Error(
                    message = "AI Search runs while the app is open.",
                    isRendererFailure = false,
                )
            }

            val targetUrl = GoogleAiModeParser.buildGoogleAiModeUrl(asin, title, currentPriceCents)
            val request = PendingAiSearchRequest(
                id = requestCounter.incrementAndGet(),
                asin = asin,
                currentPriceCents = currentPriceCents,
                url = targetUrl,
                deferred = CompletableDeferred(),
            )
            _activeRequest.value = request

            val outcome = try {
                withTimeoutOrNull(timeoutMs) {
                    request.deferred.await()
                } ?: GoogleAiFetchOutcome.Error(
                    message = "Google AI Search timed out before returning price history.",
                    isRendererFailure = false,
                )
            } finally {
                if (_activeRequest.value?.id == request.id) {
                    _activeRequest.value = null
                }
            }

            if (outcome is GoogleAiFetchOutcome.Success) {
                consecutiveRendererCrashes = 0
                rendererCooldownUntilMs = 0L
            } else if (outcome is GoogleAiFetchOutcome.Error && outcome.isRendererFailure) {
                consecutiveRendererCrashes++
                if (consecutiveRendererCrashes >= 2) {
                    rendererCooldownUntilMs = System.currentTimeMillis() + 90_000L
                }
            }

            outcome
        }
    }
}
