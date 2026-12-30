package com.deepseek.balance.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepseek.balance.R
import com.deepseek.balance.util.AlertHistoryStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 低余额告警历史
 */
@Composable
fun AlertHistoryCard(
    alerts: List<AlertHistoryStore.Entry>,
    modifier: Modifier = Modifier
) {
    val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
    var showInfo by remember { mutableStateOf(false) }

    GlassPanel(modifier = modifier.fillMaxWidth(), radius = 22) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.alert_history_title),
                    color = Color(0xFF1A1A1A),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                IconButton(
                    onClick = { showInfo = true },
                    modifier = Modifier.size(22.dp)
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = stringResource(R.string.alert_info_title),
                        tint = Color(0xFF999999),
                        modifier = Modifier.size(15.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(R.string.alert_history_count, alerts.size),
                    color = Color(0xFF999999),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.height(10.dp))

            if (alerts.isEmpty()) {
                Text(
                    stringResource(R.string.alert_history_empty),
                    color = Color(0xFF999999),
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                alerts.take(5).forEachIndexed { index, entry ->
                    if (index > 0) Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            formatter.format(Date(entry.time)),
                            color = Color(0xFF999999),
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "\u00a5${entry.balance}",
                            color = Color(0xFFFF6B6B),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        stringResource(R.string.alert_history_threshold, entry.threshold),
                        color = Color(0xFF999999),
                        fontSize = 11.sp
                    )
                }
            }
        }
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = {
                Text(
                    stringResource(R.string.alert_info_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    stringResource(R.string.alert_info_desc),
                    fontSize = 14.sp,
                    color = Color(0xFF333333)
                )
            },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) {
                    Text(stringResource(R.string.btn_close))
                }
            }
        )
    }
}
