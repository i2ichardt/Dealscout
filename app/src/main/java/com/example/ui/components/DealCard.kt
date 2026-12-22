package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.remote.AmazonDirectService
import com.example.domain.DiscountVerifier
import com.example.domain.VerificationStatus
import com.example.domain.VerifiedDealAnalysis
import com.example.ui.theme.AllTimeLowCyan
import com.example.ui.theme.ErrorCrimson
import com.example.ui.theme.InflatedAmber
import com.example.ui.theme.VerifiedEmerald

@Composable
fun VerificationBadge(
    status: VerificationStatus,
    discountPercent: Int = 0,
    showDiscount: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val (bg, fg, icon) = when (status) {
        VerificationStatus.ALL_TIME_LOW -> Triple(
            AllTimeLowCyan.copy(alpha = 0.14f),
            AllTimeLowCyan,
            Icons.Filled.Verified,
        )
        VerificationStatus.GENUINE_DEAL -> Triple(
            VerifiedEmerald.copy(alpha = 0.14f),
            VerifiedEmerald,
            Icons.Filled.CheckCircle,
        )
        VerificationStatus.INFLATED_LIST_PRICE -> Triple(
            InflatedAmber.copy(alpha = 0.16f),
            InflatedAmber,
            Icons.Filled.Warning,
        )
        VerificationStatus.TRACKING_BASELINE -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            Icons.Filled.ShowChart,
        )
        VerificationStatus.REGULAR_PRICE -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Filled.ShowChart,
        )
    }

    val text = when {
        showDiscount && discountPercent > 0 && (status == VerificationStatus.ALL_TIME_LOW || status == VerificationStatus.GENUINE_DEAL) ->
            "${status.label} • -${discountPercent}% real"
        showDiscount && discountPercent > 0 && status == VerificationStatus.TRACKING_BASELINE ->
            "Unverified • Amz List -${discountPercent}%"
        else -> status.label
    }

    Surface(
        color = bg,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = status.label,
                tint = fg,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun SourceVerificationIconPill(
    sourceName: String,
    verified: Boolean?,
    verifiedIcon: ImageVector,
    isLoading: Boolean = false,
    isQueued: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val bgColor = when {
        isLoading -> MaterialTheme.colorScheme.primaryContainer
        isQueued && verified == null -> MaterialTheme.colorScheme.secondaryContainer
        verified == true -> VerifiedEmerald.copy(alpha = 0.14f)
        verified == false -> ErrorCrimson.copy(alpha = 0.12f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val fgColor = when {
        isLoading -> MaterialTheme.colorScheme.onPrimaryContainer
        isQueued && verified == null -> MaterialTheme.colorScheme.onSecondaryContainer
        verified == true -> VerifiedEmerald
        verified == false -> ErrorCrimson
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val iconVec = when {
        isQueued && verified == null -> Icons.Outlined.Schedule
        verified == true -> verifiedIcon
        verified == false -> Icons.Filled.Cancel
        else -> Icons.Outlined.HourglassEmpty
    }
    val description = when {
        isLoading -> "$sourceName Fetching"
        isQueued && verified == null -> "$sourceName Queued"
        verified == true -> "$sourceName Verified"
        verified == false -> "$sourceName Failed"
        else -> "$sourceName Pending"
    }
    val shortLabel = when {
        isLoading -> "AI Fetching..."
        isQueued && verified == null -> "AI Queued"
        verified == true -> "$sourceName ✓"
        verified == false -> "$sourceName ✕"
        else -> "$sourceName —"
    }

    Surface(
        color = bgColor,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 2.dp,
                    color = fgColor,
                )
            } else {
                Icon(
                    imageVector = iconVec,
                    contentDescription = description,
                    tint = fgColor,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = shortLabel,
                style = MaterialTheme.typography.labelSmall,
                color = fgColor,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun DealProductCard(
    asin: String,
    title: String,
    imageUrl: String?,
    rating: Float?,
    reviewCount: Int?,
    analysis: VerifiedDealAnalysis,
    isAlertActive: Boolean?,
    isSavedToMonitor: Boolean = false,
    aiVerificationInProgress: Boolean = false,
    aiVerificationQueued: Boolean = false,
    onOpenAmazon: () -> Unit,
    onViewTrends: () -> Unit,
    onToggleTrackOrAlert: (() -> Unit)? = null,
    onToggleSaveToMonitor: (() -> Unit)? = null,
    isTracked: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("deal_card_$asin")
            .clickable(onClick = onOpenAmazon),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                AmazonProductThumbnail(
                    asin = asin,
                    imageUrl = imageUrl,
                    contentDescription = title,
                    size = 76.dp,
                )

                Column(modifier = Modifier.weight(1f)) {
                    VerificationBadge(
                        status = analysis.status,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = asin,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (rating != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.Star,
                                    contentDescription = "Rating",
                                    tint = InflatedAmber,
                                    modifier = Modifier.size(13.dp),
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Text(
                                    text = "$rating" + (reviewCount?.let { " ($it)" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                val hasHistory = analysis.hasPriceHistory
                val displayDiscountPct = analysis.displayDiscountPercent
                if (hasHistory || displayDiscountPct > 0) {
                    val accentColor = when {
                        hasHistory && (analysis.status == VerificationStatus.ALL_TIME_LOW) -> AllTimeLowCyan
                        hasHistory && (analysis.aiSearchVerified == true || analysis.meetsThreshold) && displayDiscountPct > 0 -> VerifiedEmerald
                        hasHistory && analysis.status == VerificationStatus.INFLATED_LIST_PRICE -> InflatedAmber
                        hasHistory && displayDiscountPct > 0 -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Column(
                        horizontalAlignment = Alignment.End,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .testTag("discount_percent_big_$asin"),
                    ) {
                        Text(
                            text = if (displayDiscountPct > 0) "-${displayDiscountPct}%" else "0%",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = accentColor,
                        )
                        Text(
                            text = if (hasHistory) "REAL OFF" else "AMZ LIST",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (hasHistory) accentColor.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Verification badge from Google Search AI Mode
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SourceVerificationIconPill(
                    sourceName = "AI Verified",
                    verified = analysis.aiSearchVerified,
                    verifiedIcon = Icons.Filled.AutoAwesome,
                    isLoading = aiVerificationInProgress,
                    isQueued = aiVerificationQueued,
                    modifier = Modifier.testTag(
                        when {
                            aiVerificationInProgress -> "ai_loading_badge_$asin"
                            aiVerificationQueued && analysis.aiSearchVerified == null -> "ai_queued_badge_$asin"
                            else -> "ai_verified_badge_$asin"
                        },
                    ),
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = DiscountVerifier.formatPrice(analysis.currentPriceCents),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (analysis.meetsThreshold) VerifiedEmerald else MaterialTheme.colorScheme.onSurface,
                        )
                        val struckPrice = if (analysis.hasPriceHistory) {
                            analysis.historicalAvgCents
                        } else {
                            analysis.listPriceCents
                        }
                        if (struckPrice != null && struckPrice > analysis.currentPriceCents) {
                            Text(
                                text = DiscountVerifier.formatPrice(struckPrice),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    textDecoration = TextDecoration.LineThrough,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (analysis.historicalAvgCents != null) {
                        val parts = buildList {
                            add("Typical ${DiscountVerifier.formatPrice(analysis.historicalAvgCents)}")
                            analysis.historicalLowCents?.let { add("Low ${DiscountVerifier.formatPrice(it)}") }
                            if (analysis.listPriceCents != null &&
                                analysis.listPriceCents > analysis.currentPriceCents &&
                                analysis.listPriceCents != analysis.historicalAvgCents
                            ) {
                                add("Amz list ${DiscountVerifier.formatPrice(analysis.listPriceCents)}")
                            }
                        }
                        Text(
                            text = parts.joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (analysis.listPriceCents != null && analysis.listPriceCents > analysis.currentPriceCents) {
                        Text(
                            text = "Amz list ${DiscountVerifier.formatPrice(analysis.listPriceCents)} • checking price history",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                val diffCents = analysis.priceDiffFromAverageCents
                val histAvgCents = analysis.historicalAvgCents
                if (diffCents != null && histAvgCents != null) {
                    val savingsBg = when {
                        diffCents > 0 && analysis.status == VerificationStatus.ALL_TIME_LOW ->
                            AllTimeLowCyan.copy(alpha = 0.14f)
                        diffCents > 0 ->
                            VerifiedEmerald.copy(alpha = 0.14f)
                        analysis.status == VerificationStatus.INFLATED_LIST_PRICE ->
                            InflatedAmber.copy(alpha = 0.14f)
                        else ->
                            MaterialTheme.colorScheme.surfaceVariant
                    }
                    val savingsFg = when {
                        diffCents > 0 && analysis.status == VerificationStatus.ALL_TIME_LOW ->
                            AllTimeLowCyan
                        diffCents > 0 ->
                            VerifiedEmerald
                        analysis.status == VerificationStatus.INFLATED_LIST_PRICE ->
                            InflatedAmber
                        else ->
                            MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val avgText = DiscountVerifier.formatPrice(histAvgCents)
                    val headlineText = when {
                        diffCents > 0 -> "Save ${DiscountVerifier.formatPrice(diffCents)}"
                        diffCents < 0 -> "${DiscountVerifier.formatPrice(-diffCents)} above avg"
                        else -> "Typical price"
                    }
                    val sublineText = when {
                        diffCents > 0 -> "vs. $avgText avg"
                        diffCents < 0 -> "vs. $avgText avg"
                        else -> "no savings vs. avg"
                    }
                    Surface(
                        color = savingsBg,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.testTag("deal_real_savings_$asin"),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text(
                                text = headlineText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = savingsFg,
                            )
                            Text(
                                text = sublineText,
                                style = MaterialTheme.typography.labelSmall,
                                color = savingsFg.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = analysis.explanation,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = onOpenAmazon,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("open_amazon_button_$asin"),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open Amazon")
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onViewTrends,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("trend_button_$asin"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ShowChart,
                            contentDescription = "View price history chart",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (onToggleSaveToMonitor != null) {
                        IconButton(
                            onClick = onToggleSaveToMonitor,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("monitor_save_button_$asin"),
                        ) {
                            Icon(
                                imageVector = if (isSavedToMonitor) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                contentDescription = if (isSavedToMonitor) "Saved to Monitor" else "Save to Monitor",
                                tint = if (isSavedToMonitor) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (onToggleTrackOrAlert != null) {
                        IconButton(
                            onClick = onToggleTrackOrAlert,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("alert_toggle_button_$asin"),
                        ) {
                            val active = isAlertActive ?: isTracked
                            Icon(
                                imageVector = if (active) Icons.Filled.NotificationsActive else Icons.Filled.NotificationsOff,
                                contentDescription = if (active) "Alert active" else "Enable alert",
                                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AmazonProductThumbnail(
    asin: String,
    imageUrl: String?,
    contentDescription: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val primaryUrl = remember(asin, imageUrl) {
        AmazonDirectService.normalizeImageUrl(imageUrl)
            ?: AmazonDirectService.asinFallbackImageUrl(asin)
    }
    val fallbackAsinUrl = remember(asin) {
        AmazonDirectService.asinFallbackImageUrl(asin)
    }
    val secondaryFallbackUrl = remember(asin) {
        AmazonDirectService.secondaryAsinFallbackImageUrl(asin)
    }
    var activeUrl by remember(primaryUrl) { mutableStateOf(primaryUrl) }
    var showImageFallback by remember(primaryUrl) { mutableStateOf(primaryUrl.isNullOrBlank()) }

    fun handleInvalidOrFailedLoad() {
        when {
            fallbackAsinUrl != null && activeUrl != fallbackAsinUrl && activeUrl != secondaryFallbackUrl -> {
                activeUrl = fallbackAsinUrl
            }
            secondaryFallbackUrl != null && activeUrl != secondaryFallbackUrl -> {
                activeUrl = secondaryFallbackUrl
            }
            else -> {
                showImageFallback = true
            }
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(MaterialTheme.shapes.small)
            .background(
                if (!showImageFallback) Color.White else MaterialTheme.colorScheme.surfaceVariant,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (!activeUrl.isNullOrBlank() && !showImageFallback) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(activeUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                onSuccess = { state ->
                    val drawable = state.result.drawable
                    if (drawable.intrinsicWidth in 1..4 && drawable.intrinsicHeight in 1..4) {
                        handleInvalidOrFailedLoad()
                    }
                },
                onError = { handleInvalidOrFailedLoad() },
                modifier = Modifier
                    .size(size)
                    .padding(3.dp),
            )
        } else {
            Icon(
                imageVector = Icons.Filled.ShowChart,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.38f),
            )
        }
    }
}
