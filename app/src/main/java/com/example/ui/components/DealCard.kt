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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.local.PriceSnapshotEntity
import com.example.domain.DiscountVerifier
import com.example.domain.VerificationStatus
import com.example.domain.VerifiedDealAnalysis
import com.example.ui.theme.AllTimeLowCyan
import com.example.ui.theme.InflatedAmber
import com.example.ui.theme.VerifiedEmerald

@Composable
fun VerificationBadge(
    status: VerificationStatus,
    discountPercent: Int,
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

    val text = if (discountPercent > 0 &&
        (status == VerificationStatus.ALL_TIME_LOW || status == VerificationStatus.GENUINE_DEAL)
    ) {
        "${status.label} • -$discountPercent%"
    } else {
        status.label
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
fun DealProductCard(
    asin: String,
    title: String,
    imageUrl: String?,
    rating: Float?,
    reviewCount: Int?,
    snapshots: List<PriceSnapshotEntity>,
    analysis: VerifiedDealAnalysis,
    isAlertActive: Boolean?,
    onOpenAmazon: () -> Unit,
    onViewTrends: () -> Unit,
    onToggleTrackOrAlert: (() -> Unit)? = null,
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
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!imageUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = imageUrl,
                            contentDescription = title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(76.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.ShowChart,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    VerificationBadge(
                        status = analysis.status,
                        discountPercent = maxOf(analysis.genuineDiscountPercent, analysis.claimedDiscountPercent),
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
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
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
                        val struckPrice = analysis.listPriceCents ?: analysis.historicalAvgCents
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
                        Text(
                            text = "Hist. Avg ${DiscountVerifier.formatPrice(analysis.historicalAvgCents)}" +
                                (analysis.historicalLowCents?.let { " • Low ${DiscountVerifier.formatPrice(it)}" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (snapshots.isNotEmpty()) {
                    MiniPriceSparkline(
                        snapshots = snapshots,
                        modifier = Modifier
                            .width(84.dp)
                            .height(32.dp),
                    )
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
