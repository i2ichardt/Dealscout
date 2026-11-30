package com.example.ui.components

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.remote.GoogleAiModeParser
import com.example.data.remote.GoogleAiModeSearchResult
import kotlinx.coroutines.delay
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

    fun inspectDomText() {
        val wv = webViewRef ?: return
        if (alreadyParsed) return
        wv.evaluateJavascript("(function(){ return document.body ? document.body.innerText : ''; })()") { raw ->
            if (alreadyParsed || raw.isNullOrBlank() || raw == "null") return@evaluateJavascript
            val plainText = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return@evaluateJavascript
            val parsed = GoogleAiModeParser.parseFromPageText(plainText, asin)
            if (parsed != null) {
                alreadyParsed = true
                onResultParsed(parsed)
            }
        }
    }

    // Automatically poll Google AI Mode streamed response once page loads
    LaunchedEffect(pageLoaded, webViewRef) {
        if (!pageLoaded) return@LaunchedEffect
        statusText = "Scanning Google AI Mode answer automatically..."
        repeat(24) {
            if (alreadyParsed) return@LaunchedEffect
            inspectDomText()
            delay(1500L)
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
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        CookieManager.getInstance().flush()
                                        pageLoaded = true
                                    }
                                }
                                loadUrl(searchUrl)
                                webViewRef = this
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
                            onClick = { inspectDomText() },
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
