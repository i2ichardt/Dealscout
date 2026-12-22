package com.example.ui.components

import android.annotation.SuppressLint
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.remote.GoogleAiFetchOutcome
import com.example.data.remote.GoogleAiModeParser
import com.example.data.remote.GoogleAiModeSearchResult
import com.example.data.remote.GoogleAiModeWebViewFetcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoogleAiModeWebViewDialog(
    asin: String,
    title: String,
    currentPriceCents: Int,
    onDismiss: () -> Unit,
    onResultParsed: (GoogleAiModeSearchResult) -> Unit,
) {
    val searchUrl = remember(asin, title, currentPriceCents) {
        GoogleAiModeParser.buildGoogleAiModeUrl(asin, title, currentPriceCents)
    }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageLoaded by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Opening Google Search AI Mode...") }
    var alreadyParsed by remember { mutableStateOf(false) }

    fun inspectDomText(forceAcceptUnstable: Boolean = false) {
        val wv = webViewRef ?: return
        if (alreadyParsed) return
        wv.evaluateJavascript("(function(){ return document.body ? document.body.innerText : ''; })()") { raw ->
            if (alreadyParsed || raw.isNullOrBlank() || raw == "null") return@evaluateJavascript
            val plainText = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return@evaluateJavascript
            val parsed = GoogleAiModeParser.parseFromPageText(
                pageText = plainText,
                expectedAsin = asin,
                expectedCurrentPriceCents = currentPriceCents,
            )
            if (parsed != null) {
                val isJsonResult = !parsed.summary.equals("Parsed from Google Search AI Mode.", ignoreCase = true)
                if (isJsonResult || forceAcceptUnstable || plainText.length > 260) {
                    alreadyParsed = true
                    onResultParsed(parsed)
                }
            }
        }
    }

    // Automatically poll Google AI Mode streamed response once page loads (faster initial cadence)
    LaunchedEffect(pageLoaded, webViewRef) {
        if (!pageLoaded) return@LaunchedEffect
        statusText = "Scanning Google AI Mode answer automatically..."
        var elapsed = 0L
        while (elapsed < 30_000L && !alreadyParsed) {
            inspectDomText(forceAcceptUnstable = elapsed >= 8_000L)
            val interval = if (elapsed < 6_000L) 600L else 1_100L
            delay(interval)
            elapsed += interval
        }
        if (!alreadyParsed) {
            statusText = "Sign in or wait for AI Mode to finish, then tap Extract Now."
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .padding(vertical = 20.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 4.dp,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Column {
                                Text("Google Search AI Mode", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Filled.Close, contentDescription = "Close AI Mode search")
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    AndroidView(
                        factory = { ctx ->
                            CookieManager.getInstance().setAcceptCookie(true)
                            WebView(ctx).apply {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                                    settings.safeBrowsingEnabled = false
                                }
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        CookieManager.getInstance().flush()
                                        pageLoaded = true
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?,
                                    ): Boolean {
                                        statusText = "WebView reset — close and tap Open WebView to retry."
                                        webViewRef = null
                                        runCatching {
                                            view?.stopLoading()
                                            (view?.parent as? ViewGroup)?.removeView(view)
                                            view?.destroy()
                                        }
                                        return true
                                    }
                                }
                                loadUrl(searchUrl)
                                webViewRef = this
                            }
                        },
                        onRelease = { wv ->
                            if (webViewRef === wv) webViewRef = null
                            runCatching {
                                wv.stopLoading()
                                (wv.parent as? ViewGroup)?.removeView(wv)
                                wv.removeAllViews()
                                wv.destroy()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(410.dp),
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = { inspectDomText(forceAcceptUnstable = true) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_mode_extract_button"),
                        ) {
                            if (!pageLoaded) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text("Extract Now")
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoogleAiBackgroundHost(
    fetcher: GoogleAiModeWebViewFetcher,
    modifier: Modifier = Modifier,
) {
    val activeRequest by fetcher.activeRequest.collectAsStateWithLifecycle()
    val currentRequestState by rememberUpdatedState(activeRequest)
    var hasStartedOnce by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageFinishedRequestId by remember { mutableLongStateOf(-1L) }
    var lastLoadedUrl by remember { mutableStateOf("") }

    DisposableEffect(fetcher) {
        fetcher.isHostAttached = true
        onDispose {
            fetcher.isHostAttached = false
            currentRequestState?.deferred?.complete(
                GoogleAiFetchOutcome.Error("App closed during AI verification."),
            )
        }
    }

    LaunchedEffect(activeRequest?.id) {
        val req = activeRequest
        if (req != null) {
            hasStartedOnce = true
        } else {
            runCatching { webViewRef?.stopLoading() }
        }
    }

    LaunchedEffect(activeRequest?.id, webViewRef) {
        val req = activeRequest ?: return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect

        pageFinishedRequestId = -1L
        lastLoadedUrl = req.url
        wv.loadUrl(req.url)

        var elapsed = 0L
        var lastPlainFallbackKey: String? = null
        while (elapsed < 18_000L && !req.deferred.isCompleted) {
            if (lastLoadedUrl.contains("accounts.google.com", ignoreCase = true) ||
                lastLoadedUrl.contains("google.com/sorry", ignoreCase = true)
            ) {
                req.deferred.complete(GoogleAiFetchOutcome.InteractiveAuthRequired(req.url))
                break
            }

            if (pageFinishedRequestId == req.id || elapsed >= 1800L) {
                val domText = evaluateDomTextSafe(wv)
                if (domText.contains("unusual traffic", ignoreCase = true) ||
                    domText.contains("verify you are human", ignoreCase = true)
                ) {
                    req.deferred.complete(GoogleAiFetchOutcome.InteractiveAuthRequired(req.url))
                    break
                }
                val parsed = GoogleAiModeParser.parseFromPageText(
                    pageText = domText,
                    expectedAsin = req.asin,
                    expectedCurrentPriceCents = req.currentPriceCents,
                )
                if (parsed != null) {
                    val isPlainFallback = parsed.summary.equals("Parsed from Google Search AI Mode.", ignoreCase = true)
                    if (!isPlainFallback) {
                        req.deferred.complete(GoogleAiFetchOutcome.Success(parsed))
                        break
                    }
                    // For streamed plain text, wait until parsed numbers stabilize across two polls
                    // so we never lock in a partial price like "$4" before "$44.99" finishes streaming.
                    val fallbackKey = "${parsed.averagePriceCents}|${parsed.lowestPriceCents}|${parsed.highestPriceCents}"
                    if (fallbackKey == lastPlainFallbackKey || elapsed >= 12_000L) {
                        req.deferred.complete(GoogleAiFetchOutcome.Success(parsed))
                        break
                    }
                    lastPlainFallbackKey = fallbackKey
                }
            }
            val pollMs = if (elapsed < 5_000L) 550L else 950L
            delay(pollMs)
            elapsed += pollMs
        }
    }

    if (hasStartedOnce) {
        Box(
            modifier = modifier
                .size(1.dp)
                .clipToBounds(),
        ) {
            AndroidView(
                factory = { ctx ->
                    CookieManager.getInstance().setAcceptCookie(true)
                    WebView(ctx).apply {
                        isFocusable = false
                        isFocusableInTouchMode = false
                        isClickable = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                        }
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(
                                view: WebView?,
                                url: String?,
                                favicon: android.graphics.Bitmap?,
                            ) {
                                super.onPageStarted(view, url, favicon)
                                if (!url.isNullOrBlank()) {
                                    lastLoadedUrl = url
                                    if (url.contains("accounts.google.com", ignoreCase = true) ||
                                        url.contains("google.com/sorry", ignoreCase = true)
                                    ) {
                                        currentRequestState?.let { req ->
                                            req.deferred.complete(GoogleAiFetchOutcome.InteractiveAuthRequired(req.url))
                                        }
                                    }
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (!url.isNullOrBlank()) lastLoadedUrl = url
                                CookieManager.getInstance().flush()
                                currentRequestState?.let { pageFinishedRequestId = it.id }
                            }

                            override fun onRenderProcessGone(
                                view: WebView?,
                                detail: RenderProcessGoneDetail?,
                            ): Boolean {
                                currentRequestState?.deferred?.complete(
                                    GoogleAiFetchOutcome.Error(
                                        message = "WebView renderer reset while checking AI Search.",
                                        isRendererFailure = true,
                                    ),
                                )
                                webViewRef = null
                                hasStartedOnce = false
                                runCatching {
                                    view?.stopLoading()
                                    (view?.parent as? ViewGroup)?.removeView(view)
                                    view?.destroy()
                                }
                                return true
                            }
                        }
                        webViewRef = this
                    }
                },
                onRelease = { wv ->
                    if (webViewRef === wv) webViewRef = null
                    runCatching {
                        wv.stopLoading()
                        (wv.parent as? ViewGroup)?.removeView(wv)
                        wv.removeAllViews()
                        wv.destroy()
                    }
                },
                modifier = Modifier.requiredSize(360.dp, 640.dp),
            )
        }
    }
}

private suspend fun evaluateDomTextSafe(webView: WebView): String {
    return withTimeoutOrNull(2500L) {
        suspendCancellableCoroutine { cont ->
            try {
                webView.evaluateJavascript("(function(){ return document.body ? document.body.innerText : ''; })()") { raw ->
                    val plain = if (!raw.isNullOrBlank() && raw != "null") {
                        runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
                    } else {
                        ""
                    }
                    if (cont.isActive) cont.resumeWith(Result.success(plain))
                }
            } catch (_: Throwable) {
                if (cont.isActive) cont.resumeWith(Result.success(""))
            }
        }
    }.orEmpty()
}
