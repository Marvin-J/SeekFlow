package com.deepseek.balance.ui.components

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepseek.balance.R
import com.deepseek.balance.ui.screens.BudgetExecution
import java.util.Locale

/**
 * 预算执行记录：按月列出「实际消耗 / 当月预算」
 */
@Composable
fun BudgetExecutionCard(
    executions: List<BudgetExecution>,
    modifier: Modifier = Modifier
) {
    GlassPanel(modifier = modifier.fillMaxWidth(), radius = 22) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.budget_exec_title),
                    color = Color(0xFF1A1A1A),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    stringResource(R.string.budget_exec_count, executions.size),
                    color = Color(0xFF999999),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.height(10.dp))

            if (executions.isEmpty()) {
                Text(
                    stringResource(R.string.budget_exec_empty),
                    color = Color(0xFF999999),
                    style = MaterialTheme.typography.bodySmall
                )
                return@Column
            }

            executions.take(12).forEachIndexed { index, item ->
                if (index > 0) Spacer(Modifier.height(12.dp))
                val over = item.cost > item.budget
                val percent = if (item.budget > 0.0) (item.cost / item.budget * 100).toInt() else 0
                val barColor = if (over) Color(0xFFFF6B6B) else Color(0xFF22A06B)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        monthLabel(item.month),
                        color = Color(0xFF333333),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        String.format(Locale.US, "¥%.2f / ¥%.2f", item.cost, item.budget),
                        color = Color(0xFF999999),
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "$percent%",
                        color = barColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(5.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0xFFE8ECF0))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((item.cost / item.budget).toFloat().coerceIn(0f, 1f))
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(barColor)
                    )
                }
            }
        }
    }
}

/** "2026-12" → "2026年12月" */
@Composable
private fun monthLabel(month: String): String {
    val parts = month.split("-")
    if (parts.size < 2) return month
    return stringResource(R.string.budget_exec_month, parts[0], parts[1])
}
