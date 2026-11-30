package com.example.data.remote

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import java.util.concurrent.atomic.AtomicBoolean

sealed interface GoogleAiFetchOutcome {
    data class Success(val result: GoogleAiModeSearchResult) : GoogleAiFetchOutcome
    data class InteractiveAuthRequired(val url: String) : GoogleAiFetchOutcome
    data class Error(val message: String) : GoogleAiFetchOutcome
}

/**
 * Automates Google Search AI Mode (google.com/search?udm=50) in the background using an
 * off-screen Android WebView on the main looper with persisted CookieManager cookies.
 */
class GoogleAiModeWebViewFetcher(
    private val appContext: Context,
) {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchPriceHistory(
        asin: String,
        title: String,
        currentPriceCents: Int,
        timeoutMs: Long = 22_000L,
    ): GoogleAiFetchOutcome = withContext(Dispatchers.Main) {
        val targetUrl = GoogleAiModeParser.buildGoogleAiModeUrl(asin, title, currentPriceCents)
        val pageFinished = AtomicBoolean(false)
        var currentUrl = targetUrl
        var webView: WebView? = null

        try {
            CookieManager.getInstance().setAcceptCookie(true)
            val wv = WebView(appContext.applicationContext).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (!url.isNullOrBlank()) currentUrl = url
                        CookieManager.getInstance().flush()
                        pageFinished.set(true)
                    }
                }
                layout(0, 0, 1080, 1920)
                onResume()
                resumeTimers()
                loadUrl(targetUrl)
            }
            webView = wv

            val outcome = withTimeoutOrNull(timeoutMs) {
                var elapsed = 0L
                val pollIntervalMs = 1200L

                while (elapsed < timeoutMs) {
                    if (currentUrl.contains("accounts.google.com", ignoreCase = true) ||
                        currentUrl.contains("google.com/sorry", ignoreCase = true)
                    ) {
                        return@withTimeoutOrNull GoogleAiFetchOutcome.InteractiveAuthRequired(targetUrl)
                    }

                    if (pageFinished.get() || elapsed >= 3000L) {
                        val text = readDomText(wv)
                        if (text.contains("unusual traffic", ignoreCase = true) ||
                            text.contains("verify you are human", ignoreCase = true)
                        ) {
                            return@withTimeoutOrNull GoogleAiFetchOutcome.InteractiveAuthRequired(targetUrl)
                        }
                        val parsed = GoogleAiModeParser.parseFromPageText(text, asin)
                        if (parsed != null) {
                            return@withTimeoutOrNull GoogleAiFetchOutcome.Success(parsed)
                        }
                    }

                    delay(pollIntervalMs)
                    elapsed += pollIntervalMs
                }
                null
            }

            outcome ?: GoogleAiFetchOutcome.Error("Google AI Search timed out before returning price history.")
        } catch (e: Exception) {
            GoogleAiFetchOutcome.Error(e.localizedMessage ?: "Google AI Search failed.")
        } finally {
            runCatching {
                webView?.stopLoading()
                webView?.onPause()
                webView?.destroy()
            }
        }
    }

    private suspend fun readDomText(webView: WebView): String =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            webView.evaluateJavascript("(function(){ return document.body ? document.body.innerText : ''; })()") { raw ->
                val plain = if (!raw.isNullOrBlank() && raw != "null") {
                    runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
                } else {
                    ""
                }
                if (cont.isActive) cont.resumeWith(Result.success(plain))
            }
        }
}
