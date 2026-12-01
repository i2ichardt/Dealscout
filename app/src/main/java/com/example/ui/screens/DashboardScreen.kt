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
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.UserSettings
import com.example.data.local.WatchedQueryEntity
import com.example.data.repository.AiQueueState
import com.example.data.repository.TrackedItemWithHistory
import com.example.domain.VerificationStatus
import com.example.ui.DashboardActionState
import com.example.ui.components.DealProductCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class DashboardFilter(val label: String, val tag: String) {
    ALL("All", "dashboard_tab_all"),
    ALL_TIME_LOWS("All-Time Lows", "dashboard_tab_all_time_lows"),
    VERIFIED_DEALS("Verified Deals", "dashboard_tab_verified"),
    WARNINGS("Inflated MSRP", "dashboard_tab_inflated"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    trackedItems: List<TrackedItemWithHistory>,
    watchedQueries: List<WatchedQueryEntity>,
    settings: UserSettings,
    dashboardState: DashboardActionState,
    aiQueueState: AiQueueState,
    onlyAiVerified: Boolean,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onToggleOnlyAiVerified: (Boolean) -> Unit,
    onScanNow: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProductInAmazon: (String) -> Unit,
    onOpenItemSheet: (String) -> Unit,
    onToggleItemAlert: (String, Boolean) -> Unit,
    onToggleSaveToMonitor: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeFilter by remember { mutableStateOf(DashboardFilter.ALL) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    val timeFmt = remember { SimpleDateFormat("MMM d, h:mm a", Locale.US) }

    val allTimeLowCount = remember(trackedItems) {
        trackedItems.count { it.analysis.status == VerificationStatus.ALL_TIME_LOW }
    }
    val verifiedDealsCount = remember(trackedItems) {
        trackedItems.count {
            it.analysis.status == VerificationStatus.GENUINE_DEAL ||
                it.analysis.status == VerificationStatus.ALL_TIME_LOW
        }
    }
    val inflatedCount = remember(trackedItems) {
        trackedItems.count { it.analysis.status == VerificationStatus.INFLATED_LIST_PRICE }
    }
    val aiVerifiedCount = remember(trackedItems) {
        trackedItems.count { it.analysis.isVerifiedByAi }
    }
    val activeAlertCount = remember(trackedItems) {
        trackedItems.count { it.item.isAlertActive }
    }

    val filteredItems = remember(trackedItems, activeFilter, selectedCategory, onlyAiVerified) {
        trackedItems.filter { entry ->
            val matchesStatus = when (activeFilter) {
                DashboardFilter.ALL -> true
                DashboardFilter.ALL_TIME_LOWS -> entry.analysis.status == VerificationStatus.ALL_TIME_LOW
                DashboardFilter.VERIFIED_DEALS -> entry.analysis.meetsThreshold
                DashboardFilter.WARNINGS -> entry.analysis.status == VerificationStatus.INFLATED_LIST_PRICE
            }
            val matchesCat = selectedCategory == null ||
                entry.item.categoryQuery.equals(selectedCategory, ignoreCase = true)
            val matchesAiVerified = !onlyAiVerified || entry.analysis.isVerifiedByAi
            matchesStatus && matchesCat && matchesAiVerified
        }.sortedWith(
            compareByDescending<TrackedItemWithHistory> { it.analysis.displayDiscountPercent }
                .thenByDescending { it.analysis.claimedDiscountPercent }
                .thenByDescending { it.item.lastCheckedAtMs },
        )
    }

    // Group separated by categories configured in Settings, ordered by biggest % off first
    val groupedByCategory = remember(filteredItems, watchedQueries) {
        val grouped = filteredItems.groupBy { it.item.categoryQuery.ifBlank { "Custom Tracked" } }
        val settingsOrder = watchedQueries.filter { it.isActive }.map { it.label }
        val orderedKeys = grouped.keys.sortedWith(
            compareByDescending<String> { key ->
                grouped[key]?.maxOfOrNull { it.analysis.displayDiscountPercent } ?: 0
            }.thenBy { key ->
                val idx = settingsOrder.indexOfFirst { it.equals(key, ignoreCase = true) }
                if (idx >= 0) idx else Int.MAX_VALUE
            },
        )
        orderedKeys.map { key ->
            key to grouped[key].orEmpty().sortedWith(
                compareByDescending<TrackedItemWithHistory> { it.analysis.displayDiscountPercent }
                    .thenByDescending { it.analysis.claimedDiscountPercent }
                    .thenByDescending { it.item.lastCheckedAtMs },
            )
        }
    }

    val availableCategoryLabels = remember(trackedItems, watchedQueries) {
        (watchedQueries.filter { it.isActive }.map { it.label } +
            trackedItems.map { it.item.categoryQuery.ifBlank { "Custom Tracked" } })
            .distinct()
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .testTag("dashboard_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                HeroBannerCard(
                    activeAlertCount = activeAlertCount,
                    verifiedDealsCount = verifiedDealsCount,
                    minDiscountPercent = settings.minDiscountPercent,
                    activeCategoriesLabel = watchedQueries
                        .filter { it.isActive }
                        .joinToString(", ") { it.label }
                        .ifBlank { "No categories selected" },
                    lastScanMs = settings.lastBackgroundScanMs,
                    onlyAiVerified = onlyAiVerified,
                    isScanning = dashboardState.isScanning,
                    scanProgressText = dashboardState.scanProgressText,
                    timeFormat = timeFmt,
                    onScanNow = onScanNow,
                )
            }

            if (!hasNotificationPermission) {
                item {
                    NotificationPermissionBanner(onAllow = onRequestNotificationPermission)
                }
            }

            if (aiQueueState.totalPending > 0) {
                item {
                    AiVerificationQueueBanner(
                        remainingCount = aiQueueState.totalPending,
                        activeAsin = aiQueueState.activeAsin,
                    )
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
                            text = "Verified Deals & Alerts",
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            text = "${trackedItems.size} tracked",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    FilterChip(
                        selected = onlyAiVerified,
                        onClick = { onToggleOnlyAiVerified(!onlyAiVerified) },
                        leadingIcon = {
                            Icon(
                                imageVector = if (onlyAiVerified) Icons.Filled.Check else Icons.Filled.VerifiedUser,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        label = {
                            Text("AI Verified Only ($aiVerifiedCount)")
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("filter_verified_any_source_toggle"),
                    )

                    val selectedTabIdx = DashboardFilter.entries.indexOf(activeFilter).coerceAtLeast(0)
                    SecondaryScrollableTabRow(
                        selectedTabIndex = selectedTabIdx,
                        edgePadding = 0.dp,
                        containerColor = Color.Transparent,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        DashboardFilter.entries.forEach { filter ->
                            val tabCount = when (filter) {
                                DashboardFilter.ALL -> trackedItems.size
                                DashboardFilter.ALL_TIME_LOWS -> allTimeLowCount
                                DashboardFilter.VERIFIED_DEALS -> trackedItems.count { it.analysis.meetsThreshold }
                                DashboardFilter.WARNINGS -> inflatedCount
                            }
                            Tab(
                                selected = activeFilter == filter,
                                onClick = { activeFilter = filter },
                                text = {
                                    Text(
                                        text = "${filter.label} ($tabCount)",
                                        maxLines = 1,
                                    )
                                },
                                modifier = Modifier.testTag(filter.tag),
                            )
                        }
                    }

                    if (availableCategoryLabels.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                FilterChip(
                                    selected = selectedCategory == null,
                                    onClick = { selectedCategory = null },
                                    label = { Text("All Categories") },
                                )
                            }
                            items(availableCategoryLabels) { cat ->
                                FilterChip(
                                    selected = selectedCategory.equals(cat, ignoreCase = true),
                                    onClick = {
                                        selectedCategory = if (selectedCategory.equals(cat, ignoreCase = true)) null else cat
                                    },
                                    label = { Text(cat) },
                                )
                            }
                        }
                    }
                }
            }

            if (groupedByCategory.isEmpty()) {
                item {
                    EmptyDashboardCard(
                        hasAnyItems = trackedItems.isNotEmpty(),
                        isScanning = dashboardState.isScanning,
                        onScanNow = onScanNow,
                        onOpenSettings = onOpenSettings,
                        onClearFilters = {
                            activeFilter = DashboardFilter.ALL
                            selectedCategory = null
                            onToggleOnlyAiVerified(false)
                        },
                    )
                }
            } else {
                groupedByCategory.forEach { (categoryName, categoryItems) ->
                    item(key = "header_$categoryName") {
                        CategorySectionHeader(
                            categoryName = categoryName,
                            itemCount = categoryItems.size,
                        )
                    }
                    items(categoryItems, key = { "${categoryName}_${it.item.asin}" }) { tracked ->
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
            }

            item { Spacer(modifier = Modifier.height(72.dp)) }
        }
    }
}

@Composable
private fun CategorySectionHeader(
    categoryName: String,
    itemCount: Int,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("category_header_$categoryName"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Category,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = categoryName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Text(
                text = "$itemCount item(s)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun HeroBannerCard(
    activeAlertCount: Int,
    verifiedDealsCount: Int,
    minDiscountPercent: Int,
    activeCategoriesLabel: String,
    lastScanMs: Long,
    onlyAiVerified: Boolean,
    isScanning: Boolean,
    scanProgressText: String?,
    timeFormat: SimpleDateFormat,
    onScanNow: () -> Unit,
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
                    .height(232.dp),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(232.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xCC092622),
                                Color(0xEB081D1A),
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
                        "Categories: $activeCategoriesLabel • Last scan ${timeFormat.format(Date(lastScanMs))}"
                    } else if (onlyAiVerified) {
                        "Categories: $activeCategoriesLabel • Auto-verifies deals via Google AI Search"
                    } else {
                        "Categories: $activeCategoriesLabel • Shows all ${minDiscountPercent}%+ Amazon deals (unverified)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.88f),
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

                Button(
                    onClick = onScanNow,
                    enabled = !isScanning,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF10B981),
                        contentColor = Color(0xFF04261D),
                        disabledContainerColor = Color(0xFF475569),
                        disabledContentColor = Color.White.copy(alpha = 0.92f),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("scan_amazon_button"),
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White.copy(alpha = 0.92f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = scanProgressText?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.scanning_amazon),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.scan_now), fontWeight = FontWeight.Bold)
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
private fun AiVerificationQueueBanner(
    remainingCount: Int,
    activeAsin: String?,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ai_queue_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.2.dp,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (activeAsin != null) {
                        "Auto-verifying $activeAsin via Google AI Search"
                    } else {
                        "Queued $remainingCount item(s) for Google AI verification"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    text = "$remainingCount item(s) remaining in background queue",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
                )
            }
        }
    }
}

@Composable
private fun EmptyDashboardCard(
    hasAnyItems: Boolean,
    isScanning: Boolean,
    onScanNow: () -> Unit,
    onOpenSettings: () -> Unit,
    onClearFilters: () -> Unit,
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
                text = if (hasAnyItems) "No items match active filters" else "Scan Amazon for Verified Sales",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = if (hasAnyItems) {
                    "Reset your dashboard filters or wait for AI Search verification."
                } else {
                    "Tap Scan Amazon to search your Settings categories for deals at your target % off, and use AI Verified Only to auto-verify each deal via Google AI Search."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasAnyItems) {
                    Button(
                        onClick = onClearFilters,
                        modifier = Modifier.testTag("clear_dashboard_filters_button"),
                    ) {
                        Text("Show All Items")
                    }
                } else {
                    Button(
                        onClick = onScanNow,
                        enabled = !isScanning,
                        modifier = Modifier.testTag("empty_scan_amazon_button"),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Scan Amazon")
                    }
                }
                OutlinedButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Categories")
                }
            }
        }
    }
}
