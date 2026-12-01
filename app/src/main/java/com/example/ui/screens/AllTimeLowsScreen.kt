package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.repository.AiQueueState
import com.example.data.repository.TrackedItemWithHistory
import com.example.domain.VerificationStatus
import com.example.ui.components.DealProductCard
import com.example.ui.theme.AllTimeLowCyan

@Composable
fun AllTimeLowsScreen(
    trackedItems: List<TrackedItemWithHistory>,
    aiQueueState: AiQueueState,
    isScanning: Boolean,
    onScanNow: () -> Unit,
    onBackToDashboard: () -> Unit,
    onOpenProductInAmazon: (String) -> Unit,
    onOpenItemSheet: (String) -> Unit,
    onToggleItemAlert: (String, Boolean) -> Unit,
    onToggleSaveToMonitor: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val allTimeLowItems = remember(trackedItems) {
        trackedItems
            .filter { it.analysis.status == VerificationStatus.ALL_TIME_LOW }
            .sortedWith(
                compareByDescending<TrackedItemWithHistory> { it.analysis.savingsFromAverageCents ?: 0 }
                    .thenByDescending { it.analysis.displayDiscountPercent }
                    .thenByDescending { it.item.lastCheckedAtMs },
            )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Surface(
                    color = AllTimeLowCyan.copy(alpha = 0.12f),
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Verified,
                            contentDescription = "All-Time Lows",
                            tint = AllTimeLowCyan,
                            modifier = Modifier.size(28.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "All-Time Lows",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Deals verified at or below their lowest recorded historical price.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "${allTimeLowItems.size} low(s)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = AllTimeLowCyan,
                        )
                    }
                }
            }

            if (allTimeLowItems.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "No All-Time Lows Verified Yet",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "Scan Amazon and let Google AI Search verify price histories. Deals matching or beating their historical low appear here automatically.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = onScanNow,
                                    enabled = !isScanning,
                                    modifier = Modifier.testTag("all_time_lows_scan_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isScanning) "Scanning…" else "Scan Amazon")
                                }
                                OutlinedButton(onClick = onBackToDashboard) {
                                    Text("View Dashboard")
                                }
                            }
                        }
                    }
                }
            } else {
                items(allTimeLowItems, key = { "atl_${it.item.asin}" }) { tracked ->
                    DealProductCard(
                        asin = tracked.item.asin,
                        title = tracked.item.title,
                        imageUrl = tracked.item.imageUrl,
                        rating = tracked.item.rating,
                        reviewCount = tracked.item.reviewCount,
                        analysis = tracked.analysis,
                        isAlertActive = tracked.item.isAlertActive,
                        isSavedToMonitor = tracked.item.isSpecificWatchlist,
                        aiVerificationInProgress = aiQueueState.activeAsin == tracked.item.asin,
                        aiVerificationQueued = aiQueueState.queuedAsins.contains(tracked.item.asin),
                        onOpenAmazon = { onOpenProductInAmazon(tracked.item.asin) },
                        onViewTrends = { onOpenItemSheet(tracked.item.asin) },
                        onToggleTrackOrAlert = {
                            onToggleItemAlert(tracked.item.asin, !tracked.item.isAlertActive)
                        },
                        onToggleSaveToMonitor = {
                            onToggleSaveToMonitor(tracked.item.asin, !tracked.item.isSpecificWatchlist)
                        },
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(72.dp)) }
        }
    }
}
