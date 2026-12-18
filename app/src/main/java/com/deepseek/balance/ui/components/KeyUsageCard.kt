package com.deepseek.balance.ui.components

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepseek.balance.R
import com.deepseek.balance.data.db.KeyUsageSummary
import java.util.Locale

/**
 * 按 API Key 的用量汇总（数据来自官方导出的 amount CSV）
 */
@Composable
fun KeyUsageCard(
    items: List<KeyUsageSummary>,
    modifier: Modifier = Modifier
) {
    GlassPanel(modifier = modifier.fillMaxWidth(), radius = 22) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.key_usage_title),
                    color = Color(0xFF1A1A1A),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    stringResource(R.string.key_usage_count, items.size),
                    color = Color(0xFF999999),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.height(10.dp))

            if (items.isEmpty()) {
                Text(
                    stringResource(R.string.key_usage_empty),
                    color = Color(0xFF999999),
                    style = MaterialTheme.typography.bodySmall
                )
                return@Column
            }

            items.take(8).forEachIndexed { index, item ->
                if (index > 0) Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.apiKey,
                        color = Color(0xFF1A1A1A),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "\u00a5${String.format(Locale.US, "%.2f", item.costAmount)}",
                        color = Color(0xFF4D6BFE),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    stringResource(
                        R.string.key_usage_line,
                        item.requestCount,
                        formatKeyTokens(item.totalTokens)
                    ) + if (item.projectName.isNotBlank()) " · ${item.projectName}" else "",
                    color = Color(0xFF999999),
                    fontSize = 11.sp
                )
            }
        }
    }
}

private fun formatKeyTokens(tokens: Long): String {
    return when {
        tokens >= 1_000_000 -> String.format(Locale.US, "%.1fM", tokens / 1_000_000.0)
        tokens >= 1_000 -> String.format(Locale.US, "%.1fK", tokens / 1_000.0)
        else -> tokens.toString()
    }
}
