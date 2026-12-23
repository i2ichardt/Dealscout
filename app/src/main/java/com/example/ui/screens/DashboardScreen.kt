package com.example.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.TrackedItemEntity
import com.example.data.local.UserSettings
import com.example.data.local.WatchedQueryEntity
import com.example.data.repository.AiQueueState
import com.example.data.repository.TrackedItemWithHistory
import com.example.domain.DiscountVerifier
import com.example.domain.VerificationStatus
import com.example.ui.DashboardActionState
import com.example.ui.components.DealProductCard
import com.example.ui.theme.DealScoutTheme
import com.example.ui.theme.EmeraldBorderSubtle
import com.example.ui.theme.SpaceGroteskFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class DashboardFilter(val label: String, val tag: String) {
    ALL("All", "dashboard_tab_all"),
    ALL_TIME_LOWS("Lows", "dashboard_tab_all_time_lows"),
    VERIFIED_DEALS("Verified", "dashboard_tab_verified"),
}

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
    val dateFmt = remember { SimpleDateFormat("MMM d", Locale.US) }

    val availableCategoryLabels = remember(trackedItems, watchedQueries) {
        (watchedQueries.filter { it.isActive }.map { it.label } +
            trackedItems.map { it.item.categoryQuery.ifBlank { "Custom Tracked" } })
            .distinct()
    }

    val headerTitle = remember(selectedCategory, watchedQueries, availableCategoryLabels) {
        selectedCategory
            ?: watchedQueries.firstOrNull { it.isActive }?.label
            ?: availableCategoryLabels.firstOrNull()
            ?: "Boardgames"
    }

    val lastScanLabel = remember(settings.lastBackgroundScanMs) {
        if (settings.lastBackgroundScanMs > 0L) {
            "Last scan: ${dateFmt.format(Date(settings.lastBackgroundScanMs))}"
        } else {
            "Not scanned yet"
        }
    }

    val filteredItems = remember(trackedItems, activeFilter, selectedCategory, onlyAiVerified) {
        trackedItems.filter { entry ->
            val matchesStatus = when (activeFilter) {
                DashboardFilter.ALL -> true
                DashboardFilter.ALL_TIME_LOWS -> entry.analysis.status == VerificationStatus.ALL_TIME_LOW
                DashboardFilter.VERIFIED_DEALS ->
                    entry.analysis.isVerifiedByAi ||
                        entry.analysis.status == VerificationStatus.GENUINE_DEAL ||
                        entry.analysis.status == VerificationStatus.ALL_TIME_LOW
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

    val statusBannerText = when {
        dashboardState.isScanning ->
            dashboardState.scanProgressText?.takeIf { it.isNotBlank() } ?: stringResource(R.string.scanning_amazon)
        aiQueueState.totalPending > 0 ->
            "Verifying ${aiQueueState.totalPending} item${if (aiQueueState.totalPending == 1) "" else "s"}…"
        else -> null
    }

    val showCategoryHeaders = selectedCategory == null &&
        filteredItems.map { it.item.categoryQuery.ifBlank { "Custom Tracked" } }.distinct().size > 1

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
        orderedKeys.map { key -> key to grouped[key].orEmpty() }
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
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "compact_header") {
                DashboardCompactHeader(
                    categoryTitle = headerTitle,
                    lastScanText = lastScanLabel,
                    isScanning = dashboardState.isScanning,
                    onScanNow = onScanNow,
                )
            }

            if (statusBannerText != null) {
                item(key = "status_banner") {
                    VerificationStatusBanner(
                        text = statusBannerText,
                        isActive = true,
                    )
                }
            }

            if (!hasNotificationPermission) {
                item(key = "notification_banner") {
                    NotificationPermissionBanner(onAllow = onRequestNotificationPermission)
                }
            }

            item(key = "deals_filter_row") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DealsFilterRow(
                        activeFilter = activeFilter,
                        onFilterSelected = { filter ->
                            activeFilter = filter
                            // Clear legacy AI-only toggle when switching to All so nothing stays unexpectedly hidden
                            if (filter == DashboardFilter.ALL && onlyAiVerified) {
                                onToggleOnlyAiVerified(false)
                            }
                        },
                    )

                    if (availableCategoryLabels.size > 1) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 2.dp),
                        ) {
                            item {
                                CompactFilterPill(
                                    label = "All Categories",
                                    selected = selectedCategory == null,
                                    onClick = { selectedCategory = null },
                                )
                            }
                            items(availableCategoryLabels) { cat ->
                                CompactFilterPill(
                                    label = cat,
                                    selected = selectedCategory.equals(cat, ignoreCase = true),
                                    onClick = {
                                        selectedCategory = if (selectedCategory.equals(cat, ignoreCase = true)) null else cat
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (filteredItems.isEmpty()) {
                item(key = "empty_state") {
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
            } else if (showCategoryHeaders) {
                groupedByCategory.forEach { (categoryName, categoryItems) ->
                    item(key = "header_$categoryName") {
                        MinimalCategoryLabel(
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
            } else {
                items(filteredItems, key = { it.item.asin }) { tracked ->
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

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }
}

/**
 * Compact dashboard header showing the active category name, subtle last scan date,
 * and a primary teal-green Scan button with a scanner viewfinder icon.
 */
@Composable
fun DashboardCompactHeader(
    categoryTitle: String,
    lastScanText: String,
    isScanning: Boolean,
    onScanNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = categoryTitle,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 26.sp,
                    lineHeight = 30.sp,
                    letterSpacing = (-0.4).sp,
                ),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = lastScanText,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Button(
            onClick = onScanNow,
            enabled = !isScanning,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                disabledContentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            modifier = Modifier
                .height(48.dp)
                .widthIn(min = 108.dp)
                .testTag("scan_amazon_button"),
        ) {
            if (isScanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Scanning…",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.CenterFocusWeak,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.scan_button_label),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Thin, non-intrusive pale-green status strip for background verification or scan progress.
 */
@Composable
fun VerificationStatusBanner(
    text: String,
    isActive: Boolean,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "verify_sync_spin")
    val angle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sync_rotation",
    )

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, EmeraldBorderSubtle),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("ai_queue_banner"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Sync,
                contentDescription = "Syncing",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(20.dp)
                    .align(Alignment.CenterStart)
                    .rotate(if (isActive) angle else 0f),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                ),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp)
                    .align(Alignment.Center),
            )
        }
    }
}

@Composable
private fun DealsFilterRow(
    activeFilter: DashboardFilter,
    onFilterSelected: (DashboardFilter) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Deals",
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = SpaceGroteskFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
            ),
            color = MaterialTheme.colorScheme.onBackground,
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DashboardFilter.entries.forEach { filter ->
                CompactFilterPill(
                    label = filter.label,
                    selected = activeFilter == filter,
                    onClick = { onFilterSelected(filter) },
                    modifier = Modifier.testTag(filter.tag),
                )
            }
        }
    }
}

@Composable
private fun CompactFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val fgColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    val border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline)

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = bgColor,
            shape = CircleShape,
            border = border,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 14.sp,
                ),
                color = fgColor,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun MinimalCategoryLabel(
    categoryName: String,
    itemCount: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .testTag("category_header_$categoryName"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = categoryName,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "$itemCount",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NotificationPermissionBanner(onAllow: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.enable_notifications_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    text = stringResource(R.string.enable_notifications_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                    maxLines = 2,
                )
            }
            Button(
                onClick = onAllow,
                shape = RoundedCornerShape(10.dp),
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
    isScanning: Boolean,
    onScanNow: () -> Unit,
    onOpenSettings: () -> Unit,
    onClearFilters: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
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
                    .height(140.dp)
                    .clip(RoundedCornerShape(14.dp)),
            )
            Text(
                text = if (hasAnyItems) "No deals match this filter" else "No deals scanned yet",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = if (hasAnyItems) {
                    "Try switching back to All to see your tracked items."
                } else {
                    "Tap Scan above to check your categories for genuine Amazon discounts."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasAnyItems) {
                    Button(
                        onClick = onClearFilters,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("clear_dashboard_filters_button"),
                    ) {
                        Text("Show All")
                    }
                } else {
                    Button(
                        onClick = onScanNow,
                        enabled = !isScanning,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("empty_scan_amazon_button"),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Scan")
                    }
                }
                OutlinedButton(
                    onClick = onOpenSettings,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Categories")
                }
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFF8FAFB, widthDp = 412, heightDp = 915)
@Composable
private fun DashboardScreenPreview() {
    val sampleItem = TrackedItemWithHistory(
        item = TrackedItemEntity(
            asin = "B0SAMPLE01",
            title = "Who's The Bad Guy",
            imageUrl = null,
            categoryQuery = "Boardgames",
            currentPriceCents = 300,
            listPriceCents = 1105,
            aiAvgPriceCents = 1105,
            aiLowPriceCents = 250,
            aiHighPriceCents = 1499,
            aiSummary = "Typically $11.05; current price is 73% below average.",
            aiLastFetchedAtMs = System.currentTimeMillis(),
            targetPriceCents = null,
            customMinDiscountPercent = null,
            rating = 4.6f,
            reviewCount = 412,
            dealBadge = "Limited time deal",
            isAlertActive = false,
            isSpecificWatchlist = false,
            lastCheckedAtMs = System.currentTimeMillis(),
            createdAtMs = System.currentTimeMillis(),
        ),
        snapshots = emptyList(),
        analysis = DiscountVerifier.analyze(
            currentPriceCents = 300,
            listPriceCents = 1105,
            snapshots = emptyList(),
            minDiscountPercent = 20,
            verifyAgainstHistory = true,
            aiAvgCents = 1105,
            aiLowCents = 250,
            aiHighCents = 1499,
        ),
    )

    DealScoutTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            DashboardScreen(
                trackedItems = listOf(sampleItem),
                watchedQueries = listOf(
                    WatchedQueryEntity(
                        query = "board games deals",
                        label = "Boardgames",
                        isActive = true,
                    ),
                ),
                settings = UserSettings(lastBackgroundScanMs = System.currentTimeMillis()),
                dashboardState = DashboardActionState(),
                aiQueueState = AiQueueState(queuedAsins = (1..34).map { "B0QUEUE$it" }.toSet()),
                onlyAiVerified = false,
                hasNotificationPermission = true,
                onRequestNotificationPermission = {},
                onToggleOnlyAiVerified = {},
                onScanNow = {},
                onOpenSettings = {},
                onOpenProductInAmazon = {},
                onOpenItemSheet = {},
                onToggleItemAlert = { _, _ -> },
                onToggleSaveToMonitor = { _, _ -> },
            )
        }
    }
}
