package com.deepseek.balance.ui.screens

import android.app.Activity
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.deepseek.balance.R
import com.deepseek.balance.data.repository.UsageRepository
import com.deepseek.balance.util.BudgetHistoryStore
import com.deepseek.balance.util.DataRefreshBus
import com.deepseek.balance.util.LanguageOption
import com.deepseek.balance.util.findLanguageByCode
import com.deepseek.balance.util.languageOptions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: UsageRepository
) : ViewModel() {

    var apiKey by mutableStateOf("")
        private set
    var userToken by mutableStateOf("")
        private set

    init {
        viewModelScope.launch {
            apiKey = repository.apiKey.first()
            userToken = repository.userToken.first()
        }
    }

    fun updateApiKey(key: String) {
        apiKey = key
    }

    fun updateUserToken(token: String) {
        userToken = token
    }

    fun save(onSuccess: () -> Unit) {
        viewModelScope.launch {
            val key = apiKey.trim()
            val token = userToken.trim()
            if (key.isNotBlank()) repository.saveApiKey(key)
            if (token.isNotBlank()) repository.saveUserToken(token)
            onSuccess()
        }
    }

    var isProbing by mutableStateOf(false)
        private set
    var probeReport by mutableStateOf<String?>(null)
        private set

    /** 探测平台内部接口：请求次数 / API Key 维度 / 历史月份是否可得 */
    fun runProbe() {
        if (isProbing) return
        isProbing = true
        probeReport = null
        viewModelScope.launch {
            probeReport = runCatching { repository.probeApi() }
                .getOrElse { "探测失败: ${it.message}" }
            isProbing = false
        }
    }

    fun clearProbe() {
        probeReport = null
    }

    /** 自动探测并同步按 API Key 的用量（无需手动导出 CSV） */
    fun autoSyncKeys() {
        if (isProbing) return
        isProbing = true
        probeReport = null
        viewModelScope.launch {
            probeReport = runCatching { repository.syncKeyUsageFromExport() }
                .getOrElse { "自动同步失败: ${it.message}" }
            if (probeReport?.startsWith("同步完成") == true) {
                DataRefreshBus.notifyChanged()
            }
            isProbing = false
        }
    }

    /** 导入官方「用量信息」导出包里的 amount CSV */
    fun importKeyCsv(context: Context, uri: android.net.Uri) {
        viewModelScope.launch {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()

            if (bytes == null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, context.getString(R.string.import_failed), Toast.LENGTH_SHORT).show()
                }
                return@launch
            }

            // 官方导出的是 zip，需要先解压
            if (bytes.size > 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, context.getString(R.string.import_zip_hint), Toast.LENGTH_LONG).show()
                }
                return@launch
            }

            val result = runCatching {
                repository.importKeyUsageCsv(String(bytes, Charsets.UTF_8))
            }.getOrNull()

            val message = when {
                result == null -> context.getString(R.string.import_failed)
                result.rows.isEmpty() -> context.getString(
                    R.string.import_no_rows,
                    result.header.joinToString(", ").take(120)
                )
                else -> context.getString(R.string.import_done, result.rows.size)
            }

            withContext(Dispatchers.Main) {
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
            if (message == context.getString(R.string.import_done, result?.rows?.size ?: 0)) {
                DataRefreshBus.notifyChanged()
            }
        }
    }

    /** 把本地全部历史记录导出为 CSV（UTF-8 BOM，Excel 可直接打开） */
    fun exportCsv(context: Context, uri: android.net.Uri) {
        viewModelScope.launch {
            val records = repository.getAllRecords()
            val sb = StringBuilder()
            sb.append('\uFEFF')
            sb.append("date,model,total_tokens,input_tokens,output_tokens,cache_hit_tokens,request_count,cost\n")
            records.forEach { record ->
                sb.append(record.date).append(',')
                    .append(record.model).append(',')
                    .append(record.totalTokens).append(',')
                    .append(record.inputTokens).append(',')
                    .append(record.outputTokens).append(',')
                    .append(record.cacheHitTokens).append(',')
                    .append(record.requestCount).append(',')
                    .append(String.format(Locale.US, "%.4f", record.costAmount)).append('\n')
            }

            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(sb.toString().toByteArray())
                } != null
            }.getOrDefault(false)

            withContext(Dispatchers.Main) {
                val message = if (ok) {
                    context.getString(R.string.export_done, records.size)
                } else {
                    context.getString(R.string.export_failed)
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: (() -> Unit)?,
    onSaveSuccess: (() -> Unit)? = null,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val accent = Color(0xFF4D6BFE)

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) viewModel.exportCsv(context, uri)
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importKeyCsv(context, uri)
    }

    var showKey by remember { mutableStateOf(false) }
    var showToken by remember { mutableStateOf(false) }
    var threshold by remember {
        mutableStateOf(
            context.getSharedPreferences("whale_prefs", Context.MODE_PRIVATE)
                .getString("balance_threshold", "") ?: ""
        )
    }
    var monthlyBudget by remember {
        mutableStateOf(
            context.getSharedPreferences("whale_prefs", Context.MODE_PRIVATE)
                .getString("monthly_budget", "") ?: ""
        )
    }
    var selectedLang by remember {
        mutableStateOf(
            findLanguageByCode(
                context.getSharedPreferences("whale_prefs", Context.MODE_PRIVATE)
                    .getString("app_language", "zh") ?: "zh"
            )
        )
    }
    var langExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.title_settings), tint = Color(0xFF333333))
                }
            }
            Text(
                stringResource(R.string.title_settings),
                color = Color(0xFF1A1A1A),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        SettingsPanel {
            Text(
                stringResource(R.string.api_settings),
                color = Color(0xFF1A1A1A),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(14.dp))

            SecretField(
                value = viewModel.apiKey,
                onValueChange = viewModel::updateApiKey,
                label = stringResource(R.string.label_api_key),
                placeholder = "sk-...",
                visible = showKey,
                onToggleVisible = { showKey = !showKey },
                accent = accent
            )

            Spacer(Modifier.height(14.dp))

            SecretField(
                value = viewModel.userToken,
                onValueChange = viewModel::updateUserToken,
                label = stringResource(R.string.label_user_token),
                placeholder = "eyJ...",
                visible = showToken,
                onToggleVisible = { showToken = !showToken },
                accent = accent
            )

            Spacer(Modifier.height(14.dp))

            OutlinedTextField(
                value = threshold,
                onValueChange = { threshold = it },
                label = { Text(stringResource(R.string.label_threshold)) },
                placeholder = { Text(stringResource(R.string.threshold_hint)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                prefix = { Text("\u00a5") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color(0xFF000000),
                    unfocusedTextColor = Color(0xFF000000),
                    focusedLabelColor = accent,
                    unfocusedLabelColor = Color(0xFF666666),
                    focusedBorderColor = accent,
                    unfocusedBorderColor = Color(0xFFCCCCCC),
                    focusedPlaceholderColor = Color(0xFF999999),
                    unfocusedPlaceholderColor = Color(0xFF999999),
                    cursorColor = accent
                )
            )
            Text(
                stringResource(R.string.threshold_desc),
                color = Color(0xFF999999),
                style = MaterialTheme.typography.bodySmall
            )

            Spacer(Modifier.height(14.dp))

            OutlinedTextField(
                value = monthlyBudget,
                onValueChange = { monthlyBudget = it },
                label = { Text(stringResource(R.string.label_monthly_budget)) },
                placeholder = { Text(stringResource(R.string.monthly_budget_hint)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                prefix = { Text("\u00a5") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color(0xFF000000),
                    unfocusedTextColor = Color(0xFF000000),
                    focusedLabelColor = accent,
                    unfocusedLabelColor = Color(0xFF666666),
                    focusedBorderColor = accent,
                    unfocusedBorderColor = Color(0xFFCCCCCC),
                    focusedPlaceholderColor = Color(0xFF999999),
                    unfocusedPlaceholderColor = Color(0xFF999999),
                    cursorColor = accent
                )
            )
            Text(
                stringResource(R.string.monthly_budget_desc),
                color = Color(0xFF999999),
                style = MaterialTheme.typography.bodySmall
            )

            Spacer(Modifier.height(18.dp))

            Button(
                onClick = {
                    focusManager.clearFocus()
                    context.getSharedPreferences("whale_prefs", Context.MODE_PRIVATE)
                        .edit()
                        .putString("balance_threshold", threshold)
                        .putString("monthly_budget", monthlyBudget)
                        .apply()
                    // 记录本月预算，供分析页「预算执行」按月回看
                    monthlyBudget.trim().toDoubleOrNull()?.let { value ->
                        if (value > 0.0) {
                            val now = java.time.LocalDate.now()
                            BudgetHistoryStore.record(
                                context,
                                String.format("%04d-%02d", now.year, now.monthValue),
                                value
                            )
                        }
                    }
                    viewModel.save(onSaveSuccess ?: onBack ?: {})
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = Color.White
                )
            ) {
                Text(stringResource(R.string.btn_save), fontWeight = FontWeight.SemiBold)
            }
        }

        SettingsPanel {
            Text(
                stringResource(R.string.title_history),
                color = Color(0xFF1A1A1A),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.history_desc),
                color = Color(0xFF666666),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        exportLauncher.launch("seekflow-usage-${LocalDate.now()}.csv")
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)
                ) {
                    Text(stringResource(R.string.btn_export_csv), fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { viewModel.autoSyncKeys() },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)
            ) {
                Text(stringResource(R.string.btn_auto_sync_keys), fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("*/*")) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)
            ) {
                Text(stringResource(R.string.btn_import_csv), fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.import_csv_hint),
                color = Color(0xFF999999),
                style = MaterialTheme.typography.bodySmall
            )
        }

        SettingsPanel {
            Text(
                stringResource(R.string.title_usage),
                color = Color(0xFF1A1A1A),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.usage_text),
                color = Color(0xFF666666),
                style = MaterialTheme.typography.bodyMedium
            )
        }

        SettingsPanel {
            Text(
                stringResource(R.string.title_language),
                color = Color(0xFF1A1A1A),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(10.dp))
            ExposedDropdownMenuBox(
                expanded = langExpanded,
                onExpandedChange = { langExpanded = it }
            ) {
                OutlinedTextField(
                    value = selectedLang.displayName,
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = langExpanded) },
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color(0xFF000000),
                        unfocusedTextColor = Color(0xFF000000),
                        focusedLabelColor = accent,
                        unfocusedLabelColor = Color(0xFF666666),
                        focusedBorderColor = accent,
                        unfocusedBorderColor = Color(0xFFCCCCCC),
                        cursorColor = accent
                    )
                )
                ExposedDropdownMenu(
                    expanded = langExpanded,
                    onDismissRequest = { langExpanded = false }
                ) {
                    languageOptions.forEach { lang ->
                        DropdownMenuItem(
                            text = { Text(lang.displayName) },
                            onClick = {
                                selectedLang = lang
                                langExpanded = false
                                context.getSharedPreferences("whale_prefs", Context.MODE_PRIVATE)
                                    .edit().putString("app_language", lang.localeCode).apply()
                                (context as? Activity)?.recreate()
                            }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        val versionName = remember {
            runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull().orEmpty()
        }
        Text(
            text = stringResource(R.string.settings_version, versionName),
            color = Color(0xFF999999),
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))

        if (viewModel.isProbing || viewModel.probeReport != null) {
            ProbeDialog(
                isProbing = viewModel.isProbing,
                report = viewModel.probeReport,
                accent = accent,
                onDismiss = { viewModel.clearProbe() }
            )
        }
    }
}

@Composable
private fun ProbeDialog(
    isProbing: Boolean,
    report: String?,
    accent: Color,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.probe_title), fontWeight = FontWeight.Bold) },
        text = {
            if (isProbing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = accent
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.probe_running), color = Color(0xFF666666))
                }
            } else {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        report ?: "",
                        fontSize = 11.sp,
                        color = Color(0xFF333333)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                clipboard.setText(AnnotatedString(report ?: ""))
                Toast.makeText(context, context.getString(R.string.probe_copied), Toast.LENGTH_SHORT).show()
            }) {
                Text(stringResource(R.string.probe_copy), color = accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_close), color = Color(0xFF666666))
            }
        }
    )
}

@Composable
private fun SettingsPanel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFFF5F7FA))
            .padding(18.dp),
        content = content
    )
}

@Composable
private fun SecretField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
    accent: Color = Color(0xFF4D6BFE)
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            TextButton(onClick = onToggleVisible) {
                Text(
                    if (visible) stringResource(R.string.btn_hide) else stringResource(R.string.btn_show),
                    color = Color(0xFF333333)
                )
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color(0xFF000000),
            unfocusedTextColor = Color(0xFF000000),
            focusedLabelColor = accent,
            unfocusedLabelColor = Color(0xFF666666),
            focusedBorderColor = accent,
            unfocusedBorderColor = Color(0xFFCCCCCC),
            focusedPlaceholderColor = Color(0xFF999999),
            unfocusedPlaceholderColor = Color(0xFF999999),
            cursorColor = accent
        )
    )
}
