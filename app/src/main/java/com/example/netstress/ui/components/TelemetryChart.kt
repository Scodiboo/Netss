package com.example.netstress.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.netstress.core.model.TestSeriesPayload
import java.util.Locale
import kotlin.math.max

@Composable
fun TelemetryChart(
    payload: TestSeriesPayload,
    modifier: Modifier = Modifier,
    barMode: Boolean = false
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.tertiary
    val loadedTint = MaterialTheme.colorScheme.error.copy(alpha = 0.08f)
    val idleTint = MaterialTheme.colorScheme.secondary.copy(alpha = 0.06f)
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val errorColor = MaterialTheme.colorScheme.error
    val baselineColor = MaterialTheme.colorScheme.secondary

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        // Legend row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendChip(color = primaryColor, label = payload.primarySeriesName)
                if (!payload.secondarySeriesName.isNullOrBlank() &&
                    payload.points.any { it.ySecondary != null }
                ) {
                    LegendChip(color = secondaryColor, label = payload.secondarySeriesName)
                }
            }
            Text(
                text = payload.yLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (payload.points.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Awaiting telemetry samples…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val validY = payload.points.map { it.y }
            val maxY = max(validY.maxOrNull() ?: 1f, (payload.baselineMean ?: 0f) * 1.2f).coerceAtLeast(1f) * 1.15f
            val maxSecondaryY = payload.points.mapNotNull { it.ySecondary }.maxOrNull()?.coerceAtLeast(1f)?.times(1.15f) ?: 100f

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
            ) {
                // Y-axis scale labels
                Column(
                    modifier = Modifier.padding(end = 6.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = String.format(Locale.US, "%.0f", maxY),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = String.format(Locale.US, "%.0f", maxY / 2f),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "0",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                ) {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@Canvas

                    // Grid lines
                    for (i in 0..4) {
                        val y = h * (i / 4f)
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1f
                        )
                    }

                    val pts = payload.points
                    val minX = pts.minOf { it.x }
                    val maxX = pts.maxOf { it.x }
                    val spanX = (maxX - minX).takeIf { it > 0.001f } ?: 1f

                    fun mapX(index: Int, xVal: Float): Float {
                        return if (pts.size == 1) w / 2f
                        else if (barMode) {
                            val step = w / pts.size.toFloat()
                            step * index + step / 2f
                        } else {
                            ((xVal - minX) / spanX) * w
                        }
                    }

                    fun mapY(yVal: Float, scaleMax: Float): Float {
                        val norm = (yVal / scaleMax).coerceIn(0f, 1f)
                        return h - (norm * h)
                    }

                    // Phase background shading (IDLE vs LOADED for Bufferbloat)
                    val firstLoadedIdx = pts.indexOfFirst { it.phase == "LOADED" }
                    if (firstLoadedIdx > 0) {
                        val splitX = mapX(firstLoadedIdx, pts[firstLoadedIdx].x)
                        drawRect(color = idleTint, topLeft = Offset.Zero, size = Size(splitX, h))
                        drawRect(color = loadedTint, topLeft = Offset(splitX, 0f), size = Size((w - splitX).coerceAtLeast(0f), h))
                    }

                    // Baseline dashed line
                    payload.baselineMean?.let { base ->
                        val by = mapY(base, maxY)
                        drawLine(
                            color = baselineColor.copy(alpha = 0.85f),
                            start = Offset(0f, by),
                            end = Offset(w, by),
                            strokeWidth = 2.5f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                        )
                    }

                    if (barMode) {
                        val barWidth = (w / pts.size.toFloat()) * 0.56f
                        pts.forEachIndexed { idx, p ->
                            val cx = mapX(idx, p.x)
                            val topY = mapY(p.y, maxY)
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(primaryColor, primaryColor.copy(alpha = 0.35f)),
                                    startY = topY,
                                    endY = h
                                ),
                                topLeft = Offset(cx - barWidth / 2f, topY),
                                size = Size(barWidth, (h - topY).coerceAtLeast(2f))
                            )
                        }
                    }

                    // Primary line + gradient fill
                    if (pts.size >= 2) {
                        val linePath = Path()
                        val fillPath = Path()
                        pts.forEachIndexed { idx, p ->
                            val px = mapX(idx, p.x)
                            val py = mapY(p.y, maxY)
                            if (idx == 0) {
                                linePath.moveTo(px, py)
                                fillPath.moveTo(px, h)
                                fillPath.lineTo(px, py)
                            } else {
                                linePath.lineTo(px, py)
                                fillPath.lineTo(px, py)
                            }
                            if (idx == pts.lastIndex) {
                                fillPath.lineTo(px, h)
                                fillPath.close()
                            }
                        }

                        if (!barMode) {
                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(primaryColor.copy(alpha = 0.32f), Color.Transparent),
                                    startY = 0f,
                                    endY = h
                                )
                            )
                        }
                        drawPath(
                            path = linePath,
                            color = primaryColor,
                            style = Stroke(width = 4.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    } else if (!barMode) {
                        val px = mapX(0, pts[0].x)
                        val py = mapY(pts[0].y, maxY)
                        drawCircle(color = primaryColor, radius = 6f, center = Offset(px, py))
                    }

                    // Secondary line (Loss %, Load Mbps, CPU %)
                    val secPts = pts.mapIndexedNotNull { idx, p -> p.ySecondary?.let { idx to it } }
                    if (secPts.size >= 2) {
                        val secPath = Path()
                        secPts.forEachIndexed { sIdx, (origIdx, yVal) ->
                            val px = mapX(origIdx, pts[origIdx].x)
                            val py = mapY(yVal, maxSecondaryY)
                            if (sIdx == 0) secPath.moveTo(px, py) else secPath.lineTo(px, py)
                        }
                        drawPath(
                            path = secPath,
                            color = secondaryColor,
                            style = Stroke(
                                width = 3.5f,
                                cap = StrokeCap.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 6f))
                            )
                        )
                    }

                    // Packet loss markers
                    pts.forEachIndexed { idx, p ->
                        if (p.isLoss) {
                            val px = mapX(idx, p.x)
                            drawCircle(color = errorColor, radius = 6f, center = Offset(px, h - 8f))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (barMode) payload.points.joinToString("  •  ") { "${it.x.toInt()}S" }
                    else "${payload.xLabel}: ${String.format(Locale.US, "%.1f", payload.points.first().x)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!barMode && payload.points.size > 1) {
                    Text(
                        text = String.format(Locale.US, "%.1f", payload.points.last().x),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun LegendChip(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
