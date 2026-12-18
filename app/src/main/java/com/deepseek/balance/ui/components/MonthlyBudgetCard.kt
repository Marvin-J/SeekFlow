package com.deepseek.balance.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.sp
import com.deepseek.balance.R

/**
 * 本月预算进度条；未设置预算时提示去设置
 */
@Composable
fun MonthlyBudgetCard(
    monthlyCost: Double,
    budget: Double?,
    onSetBudget: () -> Unit,
    modifier: Modifier = Modifier
) {
    GlassPanel(modifier = modifier.fillMaxWidth(), radius = 22) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            if (budget == null || budget <= 0.0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onSetBudget)
                ) {
                    Text(
                        stringResource(R.string.budget_title),
                        color = Color(0xFF1A1A1A),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.budget_unset),
                        color = Color(0xFF4D6BFE),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                return@Column
            }

            val ratio = (monthlyCost / budget).toFloat().coerceIn(0f, 1f)
            val over = monthlyCost > budget
            val usedPercent = (monthlyCost / budget * 100).toInt()
            val monthProgress = runCatching {
                val today = java.time.LocalDate.now()
                (today.dayOfMonth * 100.0 / today.lengthOfMonth()).toInt()
            }.getOrDefault(0)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.budget_title),
                    color = Color(0xFF1A1A1A),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    stringResource(R.string.budget_used_percent, usedPercent),
                    color = if (usedPercent > monthProgress) Color(0xFFFF5B5B) else Color(0xFF22C55E),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.budget_time_percent, monthProgress),
                    color = Color(0xFF999999),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            }

            Spacer(Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFFE8ECF0))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(ratio)
                        .height(10.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (over) {
                                Brush.horizontalGradient(listOf(Color(0xFFFF9A9A), Color(0xFFFF4D4D)))
                            } else {
                                Brush.horizontalGradient(listOf(Color(0xFF8EEAFF), Color(0xFF355BFF)))
                            }
                        )
                )
            }

            Spacer(Modifier.height(6.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(
                        R.string.budget_usage,
                        String.format("%.2f", monthlyCost),
                        String.format("%.2f", budget)
                    ),
                    color = Color(0xFF666666),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (over) {
                        stringResource(R.string.budget_over, String.format("%.2f", monthlyCost - budget))
                    } else {
                        stringResource(R.string.budget_remaining, String.format("%.2f", budget - monthlyCost))
                    },
                    color = if (over) Color(0xFFFF6B6B) else Color(0xFF333333),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            }
        }
    }
}
