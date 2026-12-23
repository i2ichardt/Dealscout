package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.remote.AmazonDirectService
import com.example.domain.DiscountVerifier
import com.example.domain.VerificationStatus
import com.example.domain.VerifiedDealAnalysis
import com.example.ui.theme.AllTimeLowCyan
import com.example.ui.theme.DealScoutTheme
import com.example.ui.theme.DiscountBlue
import com.example.ui.theme.ErrorCrimson
import com.example.ui.theme.InflatedAmber
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.VerifiedEmerald
import java.util.Locale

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

/**
 * Formats a cent value concisely: omits `.00` for whole dollar amounts (e.g., `$15`),
 * otherwise keeps two decimal places (e.g., `$8.05`).
 */
internal fun formatCompactDollars(cents: Int): String {
    val absCents = kotlin.math.abs(cents)
    val prefix = if (cents < 0) "-" else ""
    return if (absCents % 100 == 0) {
        "$prefix$${absCents / 100}"
    } else {
        "$prefix$" + String.format(Locale.US, "%.2f", absCents / 100.0)
    }
}

/**
 * Streamlined, scannable deal card featuring strong price hierarchy, a single
 * concise verification status line, one short savings line, and compact actions.
 * Tapping anywhere on the card opens the detail bottom sheet for full metrics.
 */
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
    val hasHistory = analysis.hasPriceHistory
    val displayDiscountPct = analysis.displayDiscountPercent
    val isRealDrop = hasHistory && displayDiscountPct > 0 &&
        analysis.status != VerificationStatus.INFLATED_LIST_PRICE

    val priceColor = when {
        analysis.status == VerificationStatus.ALL_TIME_LOW -> MaterialTheme.colorScheme.primary
        isRealDrop -> MaterialTheme.colorScheme.primary
        analysis.status == VerificationStatus.INFLATED_LIST_PRICE -> InflatedAmber
        else -> MaterialTheme.colorScheme.onSurface
    }

    val struckPriceCents = if (hasHistory) {
        analysis.historicalAvgCents
    } else {
        analysis.listPriceCents
    }

    val cardShape = RoundedCornerShape(18.dp)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 6.dp,
                shape = cardShape,
                ambientColor = Color.Black.copy(alpha = 0.06f),
                spotColor = Color.Black.copy(alpha = 0.08f),
            )
            .testTag("deal_card_$asin")
            .clip(cardShape)
            .clickable(onClick = onViewTrends),
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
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
                    size = 104.dp,
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            lineHeight = 22.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    // Primary visual: large current price + discount percentage pill
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = DiscountVerifier.formatPrice(analysis.currentPriceCents),
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontFamily = SpaceGroteskFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 28.sp,
                                lineHeight = 32.sp,
                                letterSpacing = (-0.5).sp,
                            ),
                            color = priceColor,
                        )

                        if (displayDiscountPct > 0) {
                            val badgeColor = when {
                                isRealDrop -> DiscountBlue
                                analysis.status == VerificationStatus.INFLATED_LIST_PRICE -> InflatedAmber
                                else -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.78f)
                            }
                            Surface(
                                color = badgeColor,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.testTag("discount_percent_big_$asin"),
                            ) {
                                Text(
                                    text = "-${displayDiscountPct}%",
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                    ),
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }

                    if (struckPriceCents != null && struckPriceCents > analysis.currentPriceCents) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = DiscountVerifier.formatPrice(struckPriceCents),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 14.sp,
                                textDecoration = TextDecoration.LineThrough,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Single compact verification status indicator
                    CompactVerificationStatusLine(
                        analysis = analysis,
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

                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    // Single short savings line
                    val diffCents = analysis.priceDiffFromAverageCents
                    val histAvgCents = analysis.historicalAvgCents
                    val (savingsText, savingsTint) = when {
                        diffCents != null && histAvgCents != null && diffCents > 0 ->
                            "Save ${formatCompactDollars(diffCents)} vs avg" to MaterialTheme.colorScheme.primary
                        diffCents != null && histAvgCents != null && diffCents < 0 ->
                            "${formatCompactDollars(-diffCents)} above avg" to InflatedAmber
                        diffCents != null && histAvgCents != null ->
                            "At typical avg" to MaterialTheme.colorScheme.onSurfaceVariant
                        analysis.listPriceCents != null && analysis.listPriceCents > analysis.currentPriceCents ->
                            "Checking price history" to MaterialTheme.colorScheme.onSurfaceVariant
                        else ->
                            "Tap for price history" to MaterialTheme.colorScheme.onSurfaceVariant
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.testTag("deal_real_savings_$asin"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LocalOffer,
                            contentDescription = null,
                            tint = savingsTint,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = savingsText,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Medium,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onOpenAmazon,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("open_amazon_button_$asin"),
                ) {
                    Text(
                        text = "Open",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                        ),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }

                if (onToggleSaveToMonitor != null) {
                    CircularActionIconButton(
                        onClick = onToggleSaveToMonitor,
                        icon = if (isSavedToMonitor) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                        contentDescription = if (isSavedToMonitor) "Saved to Monitor" else "Save to Monitor",
                        active = isSavedToMonitor,
                        testTag = "monitor_save_button_$asin",
                    )
                }

                if (onToggleTrackOrAlert != null) {
                    val active = isAlertActive ?: isTracked
                    CircularActionIconButton(
                        onClick = onToggleTrackOrAlert,
                        icon = if (active) Icons.Filled.NotificationsActive else Icons.Outlined.Notifications,
                        contentDescription = if (active) "Alert active" else "Enable alert",
                        active = active,
                        testTag = "alert_toggle_button_$asin",
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactVerificationStatusLine(
    analysis: VerifiedDealAnalysis,
    isLoading: Boolean,
    isQueued: Boolean,
    modifier: Modifier = Modifier,
) {
    val label: String
    val tint: Color
    val icon: ImageVector?

    when {
        isLoading -> {
            label = "Verifying…"
            tint = MaterialTheme.colorScheme.primary
            icon = null
        }
        analysis.status == VerificationStatus.ALL_TIME_LOW -> {
            label = "All-Time Low"
            tint = AllTimeLowCyan
            icon = Icons.Filled.Verified
        }
        analysis.aiSearchVerified == true -> {
            label = "AI Verified"
            tint = VerifiedEmerald
            icon = Icons.Filled.VerifiedUser
        }
        analysis.status == VerificationStatus.GENUINE_DEAL -> {
            label = "Verified Deal"
            tint = VerifiedEmerald
            icon = Icons.Filled.VerifiedUser
        }
        analysis.status == VerificationStatus.INFLATED_LIST_PRICE -> {
            label = "Inflated List"
            tint = InflatedAmber
            icon = Icons.Filled.Warning
        }
        isQueued -> {
            label = "Queued"
            tint = MaterialTheme.colorScheme.onSurfaceVariant
            icon = Icons.Outlined.Schedule
        }
        analysis.status == VerificationStatus.REGULAR_PRICE -> {
            label = "Typical Price"
            tint = MaterialTheme.colorScheme.onSurfaceVariant
            icon = Icons.Filled.ShowChart
        }
        else -> {
            label = "Unverified"
            tint = MaterialTheme.colorScheme.onSurfaceVariant
            icon = Icons.Outlined.HourglassEmpty
        }
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon == null) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = tint,
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
            ),
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CircularActionIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    testTag: String,
) {
    val borderColor = if (active) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val bgColor = if (active) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val tint = if (active) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = CircleShape,
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.minimumInteractiveComponentSize(),
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(48.dp)
                .testTag(testTag),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(21.dp),
            )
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

    val shape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                if (!showImageFallback) Color.White else MaterialTheme.colorScheme.surfaceVariant,
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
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
                    .padding(6.dp),
            )
        } else {
            Icon(
                imageVector = Icons.Filled.ShowChart,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.36f),
            )
        }
    }
}

/**
 * Sample fixture used exclusively by Compose Previews so the streamlined layout
 * can be inspected without inserting fake records into the live Room database.
 */
object SampleDealData {
    val whosTheBadGuyAnalysis: VerifiedDealAnalysis = DiscountVerifier.analyze(
        currentPriceCents = 300,
        listPriceCents = 1105,
        snapshots = emptyList(),
        minDiscountPercent = 20,
        verifyAgainstHistory = true,
        aiAvgCents = 1105,
        aiLowCents = 300,
        aiHighCents = 1499,
    )
}

@Preview(showBackground = true, backgroundColor = 0xFFF8FAFB)
@Composable
private fun DealProductCardPreview() {
    DealScoutTheme {
        Box(modifier = Modifier.padding(16.dp)) {
            DealProductCard(
                asin = "B0SAMPLE01",
                title = "Who's The Bad Guy",
                imageUrl = null,
                rating = 4.6f,
                reviewCount = 412,
                analysis = SampleDealData.whosTheBadGuyAnalysis,
                isAlertActive = false,
                isSavedToMonitor = false,
                onOpenAmazon = {},
                onViewTrends = {},
                onToggleTrackOrAlert = {},
                onToggleSaveToMonitor = {},
            )
        }
    }
}
