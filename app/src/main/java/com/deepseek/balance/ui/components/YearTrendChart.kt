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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepseek.balance.R
import java.time.LocalDate
import java.util.Locale

/** 柱子上的紧凑金额，控制标签宽度 */
private fun formatMonthCost(cost: Double): String {
    return when {
        cost <= 0.0 -> ""
        cost >= 1000 -> String.format(Locale.US, "%.1fk", cost / 1000.0)
        cost >= 100 -> String.format(Locale.US, "%.0f", cost)
        cost >= 10 -> String.format(Locale.US, "%.1f", cost)
        else -> String.format(Locale.US, "%.2f", cost)
    }
}
data class MonthlyCost(
    val month: Int,
    val cost: Double
)

@Composable
fun YearTrendChart(
    monthlyCosts: List<MonthlyCost>,
    modifier: Modifier = Modifier,
    chartHeight: Dp = 112.dp
) {
    val total = monthlyCosts.sumOf { it.cost }
    val maxCost = monthlyCosts.maxOfOrNull { it.cost }?.coerceAtLeast(0.01) ?: 0.01
    val currentMonth = LocalDate.now().monthValue

    GlassPanel(modifier = modifier.fillMaxWidth(), radius = 22) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.year_trend_title),
                    color = Color(0xFF1A1A1A),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(R.string.year_trend_total, String.format("%.2f", total)),
                    color = Color(0xFF333333),
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                monthlyCosts.forEach { item ->
                    val ratio = (item.cost / maxCost).toFloat()
                    val isCurrent = item.month == currentMonth
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(chartHeight),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    formatMonthCost(item.cost),
                                    color = Color(0xFF8A8A8A),
                                    fontSize = 8.sp,
                                    maxLines = 1
                                )
                                Spacer(Modifier.height(2.dp))
                                Box(
                                    modifier = Modifier
                                        .width(12.dp)
                                        .height((chartHeight * 0.82f * ratio).coerceAtLeast(3.dp))
                                        .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                        .background(
                                            if (isCurrent) {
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
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.year_month_label, item.month),
                            color = if (isCurrent) Color(0xFF4D6BFE) else Color(0xFF8A8A8A),
                            fontSize = 9.sp,
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
