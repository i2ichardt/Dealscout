package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.UserSettings
import com.example.data.repository.TrackedItemWithHistory
import com.example.domain.VerificationStatus
import com.example.ui.DashboardActionState
import com.example.ui.components.DealProductCard
import com.example.ui.components.PriceHistoryChart
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class DashboardFilter(val label: String) {
    ALL("All Tracked"),
    VERIFIED_DEALS("Verified Deals"),
    WARNINGS("Inflated MSRP"),
}

@Composable
fun DashboardScreen(
    trackedItems: List<TrackedItemWithHistory>,
    settings: UserSettings,
    dashboardState: DashboardActionState,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onScanNow: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenTrackDialog: () -> Unit,
    onSelectTrendAsin: (String) -> Unit,
    onOpenProductInAmazon: (String) -> Unit,
    onOpenItemSheet: (String) -> Unit,
    onToggleItemAlert: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeFilter by remember { mutableStateOf(DashboardFilter.ALL) }
    val timeFmt = remember { SimpleDateFormat("MMM d, h:mm a", Locale.US) }

    val verifiedDealsCount = remember(trackedItems) {
        trackedItems.count {
            it.analysis.status == VerificationStatus.GENUINE_DEAL ||
                it.analysis.status == VerificationStatus.ALL_TIME_LOW
        }
    }
    val activeAlertCount = remember(trackedItems) {
        trackedItems.count { it.item.isAlertActive }
    }

    val filteredItems = remember(trackedItems, activeFilter) {
        when (activeFilter) {
            DashboardFilter.ALL -> trackedItems
            DashboardFilter.VERIFIED_DEALS -> trackedItems.filter { it.analysis.meetsThreshold }
            DashboardFilter.WARNINGS -> trackedItems.filter {
                it.analysis.status == VerificationStatus.INFLATED_LIST_PRICE
            }
        }
    }

    val spotlightItem = remember(trackedItems, dashboardState.selectedTrendAsin) {
        trackedItems.firstOrNull { it.item.asin == dashboardState.selectedTrendAsin }
            ?: trackedItems.firstOrNull()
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                HeroBannerCard(
                    activeAlertCount = activeAlertCount,
                    verifiedDealsCount = verifiedDealsCount,
                    minDiscountPercent = settings.minDiscountPercent,
                    lastScanMs = settings.lastBackgroundScanMs,
                    isScanning = dashboardState.isScanning,
                    timeFormat = timeFmt,
                    onScanNow = onScanNow,
                    onOpenTrackDialog = onOpenTrackDialog,
                )
            }

            if (!hasNotificationPermission) {
                item {
                    NotificationPermissionBanner(onAllow = onRequestNotificationPermission)
                }
            }

            if (spotlightItem != null) {
                item {
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Historical Price Trends",
                                    style = MaterialTheme.typography.titleLarge,
                                )
                                Text(
                                    text = "${spotlightItem.snapshots.size} pts",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }

                            if (trackedItems.size > 1) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(trackedItems, key = { it.item.asin }) { entry ->
                                        FilterChip(
                                            selected = entry.item.asin == spotlightItem.item.asin,
                                            onClick = { onSelectTrendAsin(entry.item.asin) },
                                            label = {
                                                Text(
                                                    text = entry.item.title.take(20),
                                                    maxLines = 1,
                                                )
                                            },
                                        )
                                    }
                                }
                            }

                            PriceHistoryChart(
                                snapshots = spotlightItem.snapshots,
                                historicalAvgCents = spotlightItem.analysis.historicalAvgCents,
                                thresholdPriceCents = spotlightItem.item.targetPriceCents,
                            )
                        }
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Active Price Alerts",
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = "${trackedItems.size} tracked",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(DashboardFilter.entries) { filter ->
                            FilterChip(
                                selected = activeFilter == filter,
                                onClick = { activeFilter = filter },
                                label = { Text(filter.label) },
                            )
                        }
                    }
                }
            }

            if (filteredItems.isEmpty()) {
                item {
                    EmptyDashboardCard(
                        hasAnyItems = trackedItems.isNotEmpty(),
                        onSearchBoardGames = onOpenSearch,
                        onTrackAsin = onOpenTrackDialog,
                    )
                }
            } else {
                items(filteredItems, key = { it.item.asin }) { tracked ->
                    DealProductCard(
                        asin = tracked.item.asin,
                        title = tracked.item.title,
                        imageUrl = tracked.item.imageUrl,
                        rating = tracked.item.rating,
                        reviewCount = tracked.item.reviewCount,
                        snapshots = tracked.snapshots,
                        analysis = tracked.analysis,
                        isAlertActive = tracked.item.isAlertActive,
                        onOpenAmazon = { onOpenProductInAmazon(tracked.item.asin) },
                        onViewTrends = { onOpenItemSheet(tracked.item.asin) },
                        onToggleTrackOrAlert = {
                            onToggleItemAlert(tracked.item.asin, !tracked.item.isAlertActive)
                        },
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(72.dp)) }
        }
    }
}

@Composable
private fun HeroBannerCard(
    activeAlertCount: Int,
    verifiedDealsCount: Int,
    minDiscountPercent: Int,
    lastScanMs: Long,
    isScanning: Boolean,
    timeFormat: SimpleDateFormat,
    onScanNow: () -> Unit,
    onOpenTrackDialog: () -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.large,
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Image(
                painter = painterResource(id = R.drawable.img_hero_boardgames),
                contentDescription = "Amazon board games deal radar banner",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xCC092622),
                                Color(0xE6081D1A),
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.hero_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                )
                Text(
                    text = if (lastScanMs > 0L) {
                        "Last Amazon scan: ${timeFormat.format(Date(lastScanMs))}"
                    } else {
                        stringResource(R.string.hero_subtitle)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.86f),
                    maxLines = 2,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HeroStatPill("Alerts", activeAlertCount.toString(), Modifier.weight(1f))
                    HeroStatPill("Verified", verifiedDealsCount.toString(), Modifier.weight(1f))
                    HeroStatPill("Threshold", "$minDiscountPercent%+", Modifier.weight(1f))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onScanNow,
                        enabled = !isScanning,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF10B981),
                            contentColor = Color(0xFF04261D),
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("scan_amazon_button"),
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFF04261D),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.scanning_amazon))
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.scan_now), fontWeight = FontWeight.Bold)
                        }
                    }

                    OutlinedButton(
                        onClick = onOpenTrackDialog,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        modifier = Modifier.testTag("hero_track_asin_button"),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("ASIN")
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroStatPill(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        color = Color.White.copy(alpha = 0.12f),
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.78f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
        }
    }
}

@Composable
private fun NotificationPermissionBanner(onAllow: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.enable_notifications_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    text = stringResource(R.string.enable_notifications_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            Button(
                onClick = onAllow,
                modifier = Modifier.testTag("grant_notifications_button"),
            ) {
                Text(stringResource(R.string.enable_notifications_action))
            }
        }
    }
}

@Composable
private fun EmptyDashboardCard(
    hasAnyItems: Boolean,
    onSearchBoardGames: () -> Unit,
    onTrackAsin: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_alerts),
                contentDescription = "No tracked deals yet",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .clip(MaterialTheme.shapes.medium),
            )
            Text(
                text = if (hasAnyItems) "No items match this filter" else "Start Tracking Amazon Deals",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = if (hasAnyItems) {
                    "Switch to All Tracked or run another Amazon scan."
                } else {
                    "Search Amazon for board games or custom items, or paste any Amazon URL/ASIN to verify real discounts over time."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onSearchBoardGames,
                    modifier = Modifier.testTag("empty_search_amazon_button"),
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Search Amazon")
                }
                OutlinedButton(onClick = onTrackAsin) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add ASIN")
                }
            }
        }
    }
}
