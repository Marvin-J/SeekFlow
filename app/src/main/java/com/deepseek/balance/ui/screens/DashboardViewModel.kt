package com.deepseek.balance.ui.screens

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.deepseek.balance.R
import com.deepseek.balance.data.db.DailyUsageSummary
import com.deepseek.balance.data.repository.UsageRepository
import com.deepseek.balance.ui.components.MonthlyCost
import com.deepseek.balance.util.DataRefreshBus
import com.deepseek.balance.data.worker.RefreshWorker
import com.deepseek.balance.ui.widget.BalanceWidgetProvider
import com.deepseek.balance.ui.widget.WidgetDataCache
import com.deepseek.balance.util.NotificationHelper
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject

data class DashboardState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val totalBalance: String = "0.00",
    val grantedBalance: String = "0.00",
    val toppedUpBalance: String = "0.00",
    val dailyCost: String = "0.00",
    val monthlyCost: String = "0.00",
    val monthlyBudget: Double? = null,
    val dailyData: List<DailyUsageSummary> = emptyList(),
    val yearlyCosts: List<MonthlyCost> = emptyList(),
    val hasApiKey: Boolean = false,
    val hasUserToken: Boolean = false
)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val application: Application,
    private val repository: UsageRepository,
    private val widgetDataCache: WidgetDataCache
) : ViewModel() {

    private val _state = MutableStateFlow(DashboardState())
    val state: StateFlow<DashboardState> = _state.asStateFlow()

    private val prefs = application.getSharedPreferences("whale_prefs", Context.MODE_PRIVATE)
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    private val monthFormat = SimpleDateFormat("yyyy-MM", Locale.getDefault())

    /** 是否有一次刷新正在进行，避免重复请求 */
    private var refreshInFlight = false

    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "monthly_budget") {
            _state.update { it.copy(monthlyBudget = readMonthlyBudget()) }
        }
    }

    private fun readMonthlyBudget(): Double? =
        prefs.getString("monthly_budget", "")?.trim()?.toDoubleOrNull()?.takeIf { it > 0.0 }

    init {
        // 先用上次缓存的数据渲染首屏，避免打开时出现加载页/空白
        val cached = widgetDataCache.getBalanceData()
        if (cached.lastUpdate > 0L) {
            _state.update {
                it.copy(
                    totalBalance = cached.totalBalance,
                    dailyCost = cached.dailyCost,
                    monthlyCost = cached.monthlyCost,
                    isLoading = false
                )
            }
        }

        _state.update { it.copy(monthlyBudget = readMonthlyBudget()) }
        prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)

        // 打开即渲染上次已记录的趋势数据，然后再静默拉取最新
        viewModelScope.launch { runCatching { preloadLocalData() } }

        // 首次启动时一次性回补历史月份（实测可回溯 24 个月以上）
        viewModelScope.launch {
            val didBackfill = runCatching { repository.backfillHistoryIfNeeded() }.getOrDefault(false)
            if (didBackfill) refresh(silent = true)
        }

        // 首次启动自动调用官方导出接口，同步按 API Key 用量（每 6 小时最多一次）
        viewModelScope.launch {
            runCatching { repository.autoSyncKeyExportIfNeeded() }
        }

        // 其他页面触发同步/导入后刷新概览（含全年趋势）
        viewModelScope.launch {
            DataRefreshBus.events.collect { refresh(silent = true) }
        }

        viewModelScope.launch {
            combine(repository.apiKey, repository.userToken) { key, token -> key to token }
                .collect { (key, token) ->
                    _state.update {
                        it.copy(hasApiKey = key.isNotBlank(), hasUserToken = token.isNotBlank())
                    }
                    if (key.isNotBlank()) {
                        yield() // 让初始渲染先完成
                        refresh(silent = true)
                        schedulePeriodicRefresh()
                    } else {
                        _state.update { it.copy(isLoading = false, isRefreshing = false) }
                    }
                }
        }
    }

    /** 从本地库读上次记录的消耗/趋势，打开页面立即有内容 */
    private suspend fun preloadLocalData() {
        val today = dateFormat.format(System.currentTimeMillis())
        val month = monthFormat.format(System.currentTimeMillis())
        val dailyCost = repository.getDailyCost(today)
        val monthlyCost = repository.getMonthlyCost(month)

        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -30)
        val data = repository.getDailyUsageSince(dateFormat.format(cal.time)).first()

        val yearPrefix = LocalDate.now().year.toString()
        val dailyYear = repository.getDailyCostList(365)
        val yearlyCosts = (1..12).map { m ->
            val monthPrefix = String.format("%s-%02d", yearPrefix, m)
            MonthlyCost(
                month = m,
                cost = dailyYear.filter { it.date.startsWith(monthPrefix) }.sumOf { it.costAmount }
            )
        }

        _state.update {
            it.copy(
                isLoading = false,
                dailyCost = String.format("%.2f", dailyCost),
                monthlyCost = String.format("%.2f", monthlyCost),
                dailyData = data,
                yearlyCosts = yearlyCosts
            )
        }
    }

    private fun schedulePeriodicRefresh() {        runCatching {
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(6, TimeUnit.HOURS).build()
            WorkManager.getInstance(application).enqueueUniquePeriodicWork(
                "balance_refresh",
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }

    fun refresh(silent: Boolean = false) {
        if (silent && refreshInFlight) return
        refreshInFlight = true
        viewModelScope.launch {
            _state.update { it.copy(isRefreshing = !silent, errorMessage = null) }

            runCatching {
                var balanceOk = false
                repository.refreshAndRecord()
                    .onSuccess { response ->
                        balanceOk = true
                        val info = response.balanceInfos.firstOrNull()
                        _state.update {
                            it.copy(
                                totalBalance = info?.totalBalance ?: "0.00",
                                grantedBalance = info?.grantedBalance ?: "0.00",
                                toppedUpBalance = info?.toppedUpBalance ?: "0.00",
                                errorMessage = null
                            )
                        }
                    }
                    .onFailure { e ->
                        _state.update { it.copy(errorMessage = e.message ?: application.getString(R.string.network_error)) }
                    }

                val today = dateFormat.format(System.currentTimeMillis())
                val month = monthFormat.format(System.currentTimeMillis())
                val dailyCost = repository.getDailyCost(today)
                val monthlyCost = repository.getMonthlyCost(month)

                val cal = Calendar.getInstance()
                cal.add(Calendar.DAY_OF_YEAR, -30)
                val fromDate = dateFormat.format(cal.time)
                val data = repository.getDailyUsageSince(fromDate).first()

                // 补齐缺失月份，保证全年趋势完整
                runCatching { repository.ensureYearHistory() }

                // 全年趋势：按自然月聚合今年的每日消耗
                val yearPrefix = LocalDate.now().year.toString()
                val dailyYear = repository.getDailyCostList(365)
                val yearlyCosts = (1..12).map { m ->
                    val monthPrefix = String.format("%s-%02d", yearPrefix, m)
                    MonthlyCost(
                        month = m,
                        cost = dailyYear.filter { it.date.startsWith(monthPrefix) }.sumOf { it.costAmount }
                    )
                }

                _state.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        dailyCost = String.format("%.2f", dailyCost),
                        monthlyCost = String.format("%.2f", monthlyCost),
                        dailyData = data,
                        yearlyCosts = yearlyCosts
                    )
                }

                val currentState = _state.value
                widgetDataCache.saveBalanceData(
                    totalBalance = if (balanceOk) currentState.totalBalance else null,
                    dailyCost = currentState.dailyCost,
                    monthlyCost = currentState.monthlyCost
                )
                // 应用内刷新完成后立刻重绘小组件，不必等 15 分钟周期
                BalanceWidgetProvider.refreshAll(application)

                val thresholdStr = prefs.getString("balance_threshold", "") ?: ""
                if (balanceOk && thresholdStr.isNotBlank()) {
                    val threshold = thresholdStr.toFloatOrNull()
                    val balance = currentState.totalBalance.toFloatOrNull()
                    if (threshold != null && balance != null && balance < threshold) {
                        NotificationHelper.showBalanceAlert(
                            application, currentState.totalBalance, thresholdStr
                        )
                    }
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = e.message ?: application.getString(R.string.refresh_failed)
                    )
                }
            }
            refreshInFlight = false
        }
    }

    override fun onCleared() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefChangeListener)
        super.onCleared()
    }
}
