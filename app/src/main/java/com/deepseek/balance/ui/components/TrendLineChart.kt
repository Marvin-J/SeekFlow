package com.deepseek.balance.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepseek.balance.R
import com.deepseek.balance.data.db.DailyUsageSummary
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

@Composable
fun TrendLineChart(
    dailyData: List<DailyUsageSummary>,
    modifier: Modifier = Modifier,
    chartHeight: Dp = 128.dp,
    startDate: LocalDate? = null,
    endDate: LocalDate? = null,
    isCount: Boolean = false,
    title: String? = null
) {
    val visibleData = buildChartData(dailyData, startDate, endDate)
    val total = visibleData.sumOf { it.costAmount }
    val avg = if (visibleData.isNotEmpty()) total / visibleData.size else 0.0
    val peak = visibleData.maxByOrNull { it.costAmount }
    val peakCost = peak?.costAmount ?: 0.0
    val maxCost = visibleData.maxOfOrNull { it.costAmount }?.coerceAtLeast(0.01) ?: 0.01

    GlassPanel(modifier = modifier.fillMaxWidth(), radius = 22) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title ?: stringResource(R.string.trend_title),
                    color = Color(0xFF1A1A1A),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.weight(1f))
                Text(
                    if (isCount) {
                        stringResource(R.string.trend_total_count, formatCount(total.toLong()))
                    } else {
                        stringResource(R.string.trend_total, String.format("%.2f", total))
                    },
                    color = Color(0xFF333333),
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.height(8.dp))

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(chartHeight)
            ) {
                if (visibleData.size < 2) return@Canvas

                val valueTextSize = 8.sp.toPx()
                val axisTextSize = 9.sp.toPx()
                val topPadding = valueTextSize * 3.4f
                val bottomPadding = axisTextSize * 2.2f
                val plotTop = topPadding
                val plotBottom = size.height - bottomPadding
                val plotHeight = (plotBottom - plotTop).coerceAtLeast(1f)
                val edge = 10.dp.toPx()
                val stepX = (size.width - edge * 2f) / (visibleData.size - 1)

                // 网格线
                repeat(3) { line ->
                    val y = plotTop + line * plotHeight / 2f
                    drawLine(
                        color = Color.Black.copy(alpha = 0.08f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1f
                    )
                }

                val points = visibleData.mapIndexed { index, item ->
                    val x = edge + index * stepX
                    val y = plotBottom - (item.costAmount.toFloat() / maxCost.toFloat() * plotHeight)
                    Offset(x, y)
                }

                // 渐变填充
                val fillPath = Path().apply {
                    moveTo(points.first().x, plotBottom)
                    points.forEach { lineTo(it.x, it.y) }
                    lineTo(points.last().x, plotBottom)
                    close()
                }
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        listOf(Color(0xFF4D6BFE).copy(alpha = 0.25f), Color.Transparent)
                    )
                )

                // 折线
                val linePath = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    points.drop(1).forEach { lineTo(it.x, it.y) }
                }
                drawPath(
                    path = linePath,
                    color = Color(0xFF4D6BFE),
                    style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                val valuePaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.argb(220, 45, 45, 45)
                    textSize = valueTextSize
                    textAlign = android.graphics.Paint.Align.CENTER
                    isAntiAlias = true
                }
                val axisPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.argb(160, 110, 110, 110)
                    textSize = axisTextSize
                    textAlign = android.graphics.Paint.Align.CENTER
                    isAntiAlias = true
                }

                // 数据点
                points.forEach { point ->
                    drawCircle(color = Color(0xFF4D6BFE), radius = 3.5f, center = point)
                    drawCircle(color = Color.White, radius = 1.6f, center = point)
                }

                // 数值标注：本周/上周这类短区间逐点标注；长区间标峰值、局部凸起和明显偏高的点
                val peakIndex = visibleData.indices.maxByOrNull { visibleData[it].costAmount } ?: 0
                val candidates = if (visibleData.size <= 7) {
                    visibleData.indices.toList()
                } else {
                    visibleData.indices.filter { i ->
                        val v = visibleData[i].costAmount
                        if (v <= 0.0) return@filter false
                        val prev = visibleData.getOrNull(i - 1)?.costAmount ?: 0.0
                        val next = visibleData.getOrNull(i + 1)?.costAmount ?: 0.0
                        val isLocalPeak = v >= prev && v >= next
                        i == peakIndex || v >= maxCost * 0.6 || (isLocalPeak && v >= maxCost * 0.25)
                    }
                }
                val minGap = 20.dp.toPx()
                val rowLastX = floatArrayOf(-1e5f, -1e5f)
                candidates.forEach { index ->
                    val x = points[index].x
                    val row = when {
                        x - rowLastX[0] >= minGap -> 0
                        x - rowLastX[1] >= minGap -> 1
                        else -> return@forEach
                    }
                    rowLastX[row] = x
                    val text = if (isCount) {
                        formatCount(visibleData[index].costAmount.toLong())
                    } else {
                        formatChartCost(visibleData[index].costAmount)
                    }
                    val extraOffset = if (row == 1) 14.dp.toPx() else 0f
                    drawContext.canvas.nativeCanvas.drawText(
                        text,
                        x,
                        (points[index].y - 6f - extraOffset).coerceAtLeast(topPadding * 0.78f),
                        valuePaint
                    )
                }

                // 稀疏刻度：最多约 6 个标签，避免日期糊成一片
                val maxLabels = 6
                val labelStep = ceil(visibleData.size / maxLabels.toFloat()).toInt().coerceAtLeast(1)
                var index = 0
                while (index < visibleData.size) {
                    drawContext.canvas.nativeCanvas.drawText(
                        formatMonthDay(visibleData[index].date),
                        points[index].x,
                        size.height - axisTextSize * 0.4f,
                        axisPaint
                    )
                    index += labelStep
                }
                // 保证最后一个日期可见
                val lastIndex = visibleData.size - 1
                if (lastIndex % labelStep != 0) {
                    drawContext.canvas.nativeCanvas.drawText(
                        formatMonthDay(visibleData[lastIndex].date),
                        points[lastIndex].x,
                        size.height - axisTextSize * 0.4f,
                        axisPaint
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (isCount) {
                        stringResource(R.string.trend_daily_avg_count, formatCount(avg.toLong()))
                    } else {
                        stringResource(R.string.trend_daily_avg, String.format("%.2f", avg))
                    },
                    color = Color(0xFF666666),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (peak != null) {
                    Text(
                        if (isCount) {
                            stringResource(
                                R.string.trend_peak_count,
                                peak.date.takeLast(5),
                                formatCount(peakCost.toLong())
                            )
                        } else {
                            stringResource(
                                R.string.trend_peak,
                                peak.date.takeLast(5),
                                String.format("%.2f", peakCost)
                            )
                        },
                        color = Color(0xFFFF6B6B),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/**
 * 补齐缺失日期：给定起止日期时按天补齐；否则直接使用全部历史
 */
private fun buildChartData(
    dailyData: List<DailyUsageSummary>,
    startDate: LocalDate?,
    endDate: LocalDate?
): List<DailyUsageSummary> {
    if (startDate == null || endDate == null) return dailyData.sortedBy { it.date }

    val formatter = DateTimeFormatter.ISO_LOCAL_DATE
    val byDate = dailyData.associateBy { it.date }
    val result = mutableListOf<DailyUsageSummary>()
    var cursor: LocalDate = startDate
    while (!cursor.isAfter(endDate)) {
        val date = cursor.format(formatter)
        result.add(byDate[date] ?: DailyUsageSummary(date = date, totalTokens = 0, costAmount = 0.0))
        cursor = cursor.plusDays(1)
    }
    return result
}

/** 图表上的紧凑金额，控制标签宽度 */
private fun formatChartCost(cost: Double): String {
    return when {
        cost >= 1000 -> String.format(Locale.US, "%.1fk", cost / 1000.0)
        cost >= 100 -> String.format(Locale.US, "%.0f", cost)
        cost >= 10 -> String.format(Locale.US, "%.1f", cost)
        else -> String.format(Locale.US, "%.2f", cost)
    }
}

/** 请求次数的紧凑展示 */
private fun formatCount(count: Long): String {
    return if (count >= 1000) {
        String.format(Locale.US, "%.1fk", count / 1000.0)
    } else {
        count.toString()
    }
}

/** M/d */
private fun formatMonthDay(date: String): String {
    return runCatching {
        val parsed = LocalDate.parse(date)
        "${parsed.monthValue}/${parsed.dayOfMonth}"
    }.getOrElse { date.takeLast(5) }
}
