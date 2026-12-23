package com.example.ui.components

import android.annotation.SuppressLint
import android.os.Build
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Star
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.local.TrackedItemEntity
import com.example.data.repository.TrackedItemWithHistory
import com.example.domain.DiscountVerifier
import com.example.ui.theme.ErrorCrimson
import com.example.ui.theme.InflatedAmber
import com.example.ui.theme.VerifiedEmerald

@Composable
fun TrackAsinDialog(
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (input: String, targetPriceDollars: Double?, customDiscount: Int?) -> Unit,
) {
    var input by remember { mutableStateOf("") }
    var targetPriceText by remember { mutableStateOf("") }
    var discountOverrideText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.track_asin_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Paste an Amazon product link or 10-character ASIN to track its real price history.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("Amazon URL or ASIN") },
                    placeholder = { Text("B00U26V4VQ") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("track_asin_input"),
                )
                OutlinedTextField(
                    value = targetPriceText,
                    onValueChange = { targetPriceText = it },
                    label = { Text(stringResource(R.string.target_price_hint)) },
                    placeholder = { Text("e.g. 29.99") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("target_price_input"),
                )
                OutlinedTextField(
                    value = discountOverrideText,
                    onValueChange = { discountOverrideText = it },
                    label = { Text("Min % off override (optional)") },
                    placeholder = { Text("Uses Settings % by default") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("discount_override_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSubmit(
                        input,
                        targetPriceText.toDoubleOrNull(),
                        discountOverrideText.toIntOrNull(),
                    )
                },
                enabled = input.isNotBlank() && !isLoading,
                modifier = Modifier.testTag("submit_track_asin_button"),
            ) {
                Text(if (isLoading) "Checking Amazon..." else "Track Item")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemTrendBottomSheet(
    tracked: TrackedItemWithHistory,
    defaultMinDiscount: Int,
    onDismiss: () -> Unit,
    onOpenAmazon: () -> Unit,
    onAutoVerifyAiSearch: () -> Unit,
    onOpenGoogleAiModeSearch: () -> Unit,
    onToggleAlert: (Boolean) -> Unit,
    onUpdateThreshold: (Double?, Int?) -> Unit,
    onDelete: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var targetPriceText by remember(tracked.item.asin) {
        mutableStateOf(tracked.item.targetPriceCents?.let { "%.2f".format(it / 100.0) } ?: "")
    }
    var minDiscountText by remember(tracked.item.asin) {
        mutableStateOf(tracked.item.customMinDiscountPercent?.toString() ?: "")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    VerificationBadge(
                        status = tracked.analysis.status,
                        discountPercent = tracked.analysis.displayDiscountPercent,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = tracked.item.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "ASIN: ${tracked.item.asin} • ${tracked.analysis.historySourceLabel} • ${tracked.snapshots.size} pt(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (tracked.item.rating != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Star,
                                    contentDescription = "Rating",
                                    tint = InflatedAmber,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = "${tracked.item.rating}" + (tracked.item.reviewCount?.let { " ($it)" } ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    val listPrice = tracked.analysis.listPriceCents
                    if (listPrice != null && listPrice > 0) {
                        Text(
                            text = "Amazon List Price: ${DiscountVerifier.formatPrice(listPrice)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "Remove tracked item",
                        tint = ErrorCrimson,
                    )
                }
            }

            PriceHistoryChart(
                snapshots = tracked.snapshots,
                historicalAvgCents = tracked.analysis.historicalAvgCents,
                thresholdPriceCents = tracked.item.targetPriceCents,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MetricColumn("Current", DiscountVerifier.formatPrice(tracked.analysis.currentPriceCents))
                MetricColumn(
                    "Hist. Avg",
                    tracked.analysis.historicalAvgCents?.let(DiscountVerifier::formatPrice) ?: "—",
                )
                MetricColumn(
                    "Hist. Low",
                    tracked.analysis.historicalLowCents?.let(DiscountVerifier::formatPrice) ?: "—",
                )
                MetricColumn(
                    "Real % Off",
                    if (tracked.analysis.hasPriceHistory) "${tracked.analysis.genuineDiscountPercent}%" else "—",
                )
            }

            val diffCents = tracked.analysis.priceDiffFromAverageCents
            val histAvgCents = tracked.analysis.historicalAvgCents
            if (diffCents != null && histAvgCents != null) {
                val avgText = DiscountVerifier.formatPrice(histAvgCents)
                Surface(
                    color = if (diffCents > 0) {
                        VerifiedEmerald.copy(alpha = 0.14f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("item_savings_from_avg"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Real Savings vs. Typical ($avgText)",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (diffCents > 0) VerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = when {
                                diffCents > 0 ->
                                    "${DiscountVerifier.formatPrice(diffCents)} (${tracked.analysis.genuineDiscountPercent}% below avg)"
                                diffCents < 0 ->
                                    "${DiscountVerifier.formatPrice(-diffCents)} above avg"
                                else ->
                                    "At typical price"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (diffCents > 0) VerifiedEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Text(
                text = tracked.analysis.explanation,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            GoogleAiModeCard(
                item = tracked.item,
                aiVerified = tracked.analysis.aiSearchVerified,
                onAutoVerifyAiSearch = onAutoVerifyAiSearch,
                onOpenGoogleAiModeSearch = onOpenGoogleAiModeSearch,
            )

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("Push Notification Alert", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "Notify when verified drop meets threshold",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = tracked.item.isAlertActive,
                    onCheckedChange = onToggleAlert,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = targetPriceText,
                    onValueChange = { targetPriceText = it },
                    label = { Text("Target ($)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = minDiscountText,
                    onValueChange = { minDiscountText = it },
                    label = { Text("Min % (def $defaultMinDiscount%)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        onUpdateThreshold(
                            targetPriceText.toDoubleOrNull(),
                            minDiscountText.toIntOrNull(),
                        )
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Save Threshold")
                }
                Button(
                    onClick = onOpenAmazon,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Open Amazon")
                }
            }
        }
    }
}

@Composable
private fun GoogleAiModeCard(
    item: TrackedItemEntity,
    aiVerified: Boolean?,
    onAutoVerifyAiSearch: () -> Unit,
    onOpenGoogleAiModeSearch: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        ),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Google AI Price History",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (aiVerified != null) {
                    Surface(
                        color = (if (aiVerified) VerifiedEmerald else ErrorCrimson).copy(alpha = 0.14f),
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(
                            text = if (aiVerified) "Verified ✓" else "Not on Sale ✕",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (aiVerified) VerifiedEmerald else ErrorCrimson,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            Text(
                text = "Automatically searches Google AI Mode in the background for historical average/low prices and verifies the deal.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (item.aiAvgPriceCents != null) {
                val avgStr = DiscountVerifier.formatPrice(item.aiAvgPriceCents)
                val lowStr = item.aiLowPriceCents?.let(DiscountVerifier::formatPrice) ?: "—"
                val highStr = item.aiHighPriceCents?.let(DiscountVerifier::formatPrice) ?: "—"
                Text(
                    text = "AI Avg $avgStr • Low $lowStr • High $highStr",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!item.aiSummary.isNullOrBlank()) {
                    Text(
                        text = item.aiSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onAutoVerifyAiSearch,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("auto_verify_ai_button"),
                ) {
                    Text("Auto-Verify AI")
                }
                OutlinedButton(
                    onClick = onOpenGoogleAiModeSearch,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_price_history_button"),
                ) {
                    Text("Open WebView")
                }
            }
        }
    }
}

@Composable
private fun MetricColumn(label: String, value: String) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AmazonCaptchaWebViewDialog(
    url: String,
    onDismiss: () -> Unit,
    onVerificationCompleted: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .padding(vertical = 24.dp),
        ) {
            androidx.compose.material3.Surface(
                shape = MaterialTheme.shapes.large,
                tonalElevation = 4.dp,
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Verify Amazon Session", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Complete Amazon's check below, then tap Done to resume.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Filled.Close, contentDescription = "Close verification")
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
                                settings.userAgentString = com.example.data.remote.AmazonDirectService.MOBILE_USER_AGENT
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, pageUrl: String?) {
                                        super.onPageFinished(view, pageUrl)
                                        CookieManager.getInstance().flush()
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?,
                                    ): Boolean {
                                        runCatching {
                                            view?.stopLoading()
                                            (view?.parent as? ViewGroup)?.removeView(view)
                                            view?.destroy()
                                        }
                                        return true
                                    }
                                }
                                loadUrl(url)
                            }
                        },
                        onRelease = { wv ->
                            runCatching {
                                wv.stopLoading()
                                (wv.parent as? ViewGroup)?.removeView(wv)
                                wv.removeAllViews()
                                wv.destroy()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(380.dp),
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            CookieManager.getInstance().flush()
                            onVerificationCompleted()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Done — Retry Amazon Scan")
                    }
                }
            }
        }
    }
}
