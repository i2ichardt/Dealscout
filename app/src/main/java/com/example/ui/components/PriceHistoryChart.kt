package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.PriceSnapshotEntity
import com.example.domain.DiscountVerifier
import com.example.ui.theme.AllTimeLowCyan
import com.example.ui.theme.InflatedAmber
import com.example.ui.theme.VerifiedEmerald
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun PriceHistoryChart(
    snapshots: List<PriceSnapshotEntity>,
    historicalAvgCents: Int?,
    thresholdPriceCents: Int?,
    modifier: Modifier = Modifier,
) {
    if (snapshots.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(170.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Run a scan or check items to build tracked price history.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    var selectedIndex by remember(snapshots) { mutableStateOf<Int?>(null) }
    val dateFormat = remember { SimpleDateFormat("MMM d, h:mm a", Locale.US) }

    val lineColor = MaterialTheme.colorScheme.primary
    val avgColor = InflatedAmber
    val thresholdColor = VerifiedEmerald
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)

    val allValues = buildList {
        snapshots.forEach { add(it.priceCents) }
        if (historicalAvgCents != null) add(historicalAvgCents)
        if (thresholdPriceCents != null) add(thresholdPriceCents)
    }
    val rawMin = allValues.minOrNull() ?: 0
    val rawMax = allValues.maxOrNull() ?: 100
    val padding = ((rawMax - rawMin) * 0.18f).roundToInt().coerceAtLeast(200)
    val minPrice = (rawMin - padding).coerceAtLeast(0)
    val maxPrice = rawMax + padding
    val range = (maxPrice - minPrice).coerceAtLeast(100)

    Column(modifier = modifier.fillMaxWidth()) {
        val activeSnapshot = selectedIndex?.let { snapshots.getOrNull(it) } ?: snapshots.last()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = DiscountVerifier.formatPrice(activeSnapshot.priceCents),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = dateFormat.format(Date(activeSnapshot.recordedAtMs)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (historicalAvgCents != null) {
                    LegendChip(label = "Avg ${DiscountVerifier.formatPrice(historicalAvgCents)}", color = avgColor)
                }
                if (thresholdPriceCents != null) {
                    LegendChip(label = "Target ${DiscountVerifier.formatPrice(thresholdPriceCents)}", color = thresholdColor)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(175.dp),
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(snapshots) {
                        detectTapGestures { offset ->
                            if (snapshots.size == 1) {
                                selectedIndex = 0
                            } else {
                                val stepX = size.width / (snapshots.size - 1).coerceAtLeast(1).toFloat()
                                val idx = (offset.x / stepX).roundToInt().coerceIn(0, snapshots.lastIndex)
                                selectedIndex = idx
                            }
                        }
                    },
            ) {
                val w = size.width
                val h = size.height
                val topPad = 14f
                val bottomPad = 14f
                val plotH = (h - topPad - bottomPad).coerceAtLeast(1f)

                fun yForCents(cents: Int): Float {
                    val norm = (cents - minPrice).toFloat() / range.toFloat()
                    return topPad + plotH * (1f - norm)
                }

                // Subtle horizontal grid lines
                for (i in 0..3) {
                    val y = topPad + (plotH * i / 3f)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1.5f,
                    )
                }

                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)

                // Historical average reference line
                if (historicalAvgCents != null) {
                    val yAvg = yForCents(historicalAvgCents)
                    drawLine(
                        color = avgColor.copy(alpha = 0.85f),
                        start = Offset(0f, yAvg),
                        end = Offset(w, yAvg),
                        strokeWidth = 3f,
                        pathEffect = dashEffect,
                    )
                }

                // Threshold target reference line
                if (thresholdPriceCents != null) {
                    val yTarget = yForCents(thresholdPriceCents)
                    drawLine(
                        color = thresholdColor.copy(alpha = 0.9f),
                        start = Offset(0f, yTarget),
                        end = Offset(w, yTarget),
                        strokeWidth = 3f,
                        pathEffect = dashEffect,
                    )
                }

                val points = if (snapshots.size == 1) {
                    val y = yForCents(snapshots.first().priceCents)
                    listOf(Offset(w * 0.15f, y), Offset(w * 0.85f, y))
                } else {
                    snapshots.mapIndexed { index, snap ->
                        val x = w * (index.toFloat() / (snapshots.size - 1).toFloat())
                        Offset(x, yForCents(snap.priceCents))
                    }
                }

                val linePath = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (i in 1 until points.size) {
                        val prev = points[i - 1]
                        val curr = points[i]
                        val midX = (prev.x + curr.x) / 2f
                        cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                    }
                }

                val fillPath = Path().apply {
                    addPath(linePath)
                    lineTo(points.last().x, h - bottomPad)
                    lineTo(points.first().x, h - bottomPad)
                    close()
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(lineColor.copy(alpha = 0.28f), Color.Transparent),
                        startY = topPad,
                        endY = h - bottomPad,
                    ),
                )

                drawPath(
                    path = linePath,
                    color = lineColor,
                    style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // Draw points
                if (snapshots.size == 1) {
                    val pt = Offset(w * 0.5f, points.first().y)
                    drawCircle(color = Color.White, radius = 11f, center = pt)
                    drawCircle(color = lineColor, radius = 8f, center = pt)
                } else {
                    points.forEachIndexed { idx, pt ->
                        val isSelected = selectedIndex == idx || (selectedIndex == null && idx == points.lastIndex)
                        if (isSelected) {
                            drawCircle(color = lineColor.copy(alpha = 0.22f), radius = 16f, center = pt)
                            drawCircle(color = Color.White, radius = 10f, center = pt)
                            drawCircle(color = lineColor, radius = 7f, center = pt)
                        } else {
                            drawCircle(color = lineColor, radius = 4.5f, center = pt)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MiniPriceSparkline(
    snapshots: List<PriceSnapshotEntity>,
    modifier: Modifier = Modifier,
) {
    val lineColor = AllTimeLowCyan
    Canvas(modifier = modifier) {
        if (snapshots.isEmpty()) return@Canvas
        val w = size.width
        val h = size.height
        val prices = snapshots.map { it.priceCents }
        val min = prices.min()
        val max = prices.max()
        val span = (max - min).coerceAtLeast(100)

        val points = if (prices.size == 1) {
            val y = h * 0.5f
            listOf(Offset(0f, y), Offset(w, y))
        } else {
            prices.mapIndexed { idx, p ->
                val x = w * (idx.toFloat() / (prices.size - 1).toFloat())
                val y = h - ((p - min).toFloat() / span.toFloat()) * (h * 0.8f) - (h * 0.1f)
                Offset(x, y)
            }
        }

        val path = Path().apply {
            moveTo(points.first().x, points.first().y)
            for (i in 1 until points.size) {
                lineTo(points[i].x, points[i].y)
            }
        }
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun LegendChip(label: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.12f),
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
