package com.deepseek.balance.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepseek.balance.R
import com.deepseek.balance.data.db.DailyUsageSummary
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** 概览页用的紧凑柱状图：近 14 天，金额单位（人民币），宽度自适应、无需横向滚动 */
@Composable
fun DailyBarChart(
    dailyData: List<DailyUsageSummary>,
    modifier: Modifier = Modifier
) {
    val visibleData = rememberRecentDaysData(dailyData, 14)
    val total = visibleData.sumOf { it.costAmount }
    val maxCost = visibleData.maxOfOrNull { it.costAmount }?.coerceAtLeast(0.01) ?: 0.01
    val barMaxHeight = 84.dp

    GlassPanel(modifier = modifier.fillMaxWidth(), radius = 22) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.chart_consumption_trend),
                    color = Color(0xFF1A1A1A),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.chart_recent_days, 14),
                    color = Color(0xFF9A9A9A),
                    fontSize = 10.sp
                )
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(R.string.year_trend_total, String.format(Locale.US, "%.2f", total)),
                    color = Color(0xFF333333),
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                visibleData.forEachIndexed { index, item ->
                    val ratio = (item.costAmount / maxCost).toFloat().coerceIn(0f, 1f)
                    val isToday = index == visibleData.lastIndex
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(barMaxHeight),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                // 金额紧贴柱顶，0 不显示
                                if (item.costAmount > 0.0) {
                                    Text(
                                        formatDayCost(item.costAmount),
                                        color = Color(0xFF666666),
                                        fontSize = 8.sp,
                                        maxLines = 1
                                    )
                                    Spacer(Modifier.height(2.dp))
                                }
                                Box(
                                    modifier = Modifier
                                        .width(11.dp)
                                        .height(((barMaxHeight - 14.dp) * ratio).coerceAtLeast(3.dp))
                                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                        .background(
                                            if (isToday) {
                                                Brush.verticalGradient(
                                                    listOf(Color(0xFF8EEAFF), Color(0xFF355BFF))
                                                )
                                            } else {
                                                Brush.verticalGradient(
                                                    listOf(Color(0xFFD5DEFF), Color(0xFF9FB2FF))
                                                )
                                            }
                                        )
                                )
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            dayOfMonth(item.date),
                            color = if (isToday) Color(0xFF4D6BFE) else Color(0xFF666666),
                            fontSize = 10.sp,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            weekdayOf(item.date),
                            color = Color(0xFF9A9A9A),
                            fontSize = 9.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** 最近 N 天，缺数据的日期补 0 */
private fun rememberRecentDaysData(
    dailyData: List<DailyUsageSummary>,
    days: Int
): List<DailyUsageSummary> {
    val formatter = DateTimeFormatter.ISO_LOCAL_DATE
    val byDate = dailyData.associateBy { it.date }
    val today = LocalDate.now()

    return ((days - 1) downTo 0).map { daysAgo ->
        val date = today.minusDays(daysAgo.toLong()).format(formatter)
        byDate[date] ?: DailyUsageSummary(
            date = date,
            totalTokens = 0,
            costAmount = 0.0
        )
    }
}

/** 柱子上方的当日消耗（人民币），控制宽度 */
private fun formatDayCost(cost: Double): String = when {
    cost <= 0.0 -> "0"
    cost >= 1000 -> String.format(Locale.US, "%.1fk", cost / 1000.0)
    cost >= 100 -> String.format(Locale.US, "%.0f", cost)
    cost >= 10 -> String.format(Locale.US, "%.1f", cost)
    else -> String.format(Locale.US, "%.2f", cost)
}

/** 只显示日，月份由标题「近 14 天」体现，避免标签被挤断 */
private fun dayOfMonth(date: String): String {
    return runCatching { LocalDate.parse(date).dayOfMonth.toString() }.getOrElse { "" }
}

/** 周一 / Tue …（跟随系统语言） */
private fun weekdayOf(date: String): String {
    return runCatching {
        LocalDate.parse(date).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
    }.getOrElse { "" }
}
