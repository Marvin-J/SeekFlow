package com.deepseek.balance.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.deepseek.balance.data.db.DailyUsageSummary
import com.deepseek.balance.data.db.KeyUsageSummary
import com.deepseek.balance.data.db.ProjectUsageSummary
import com.deepseek.balance.data.repository.UsageRepository
import com.deepseek.balance.util.AlertHistoryStore
import com.deepseek.balance.util.BudgetHistoryStore
import com.deepseek.balance.util.DataRefreshBus
import com.deepseek.balance.ui.widget.WidgetDataCache
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject

/** 趋势图时间范围（自然周期，含起止日期） */
enum class TrendRange {
    THIS_WEEK,
    LAST_WEEK,
    THIS_MONTH,
    LAST_MONTH,
    THIS_YEAR,
    ALL;

    /** 区间起止日期（含端点）；ALL 返回 null 表示全部历史 */
    fun bounds(): Pair<LocalDate, LocalDate>? {
        val today = LocalDate.now()
        return when (this) {
            THIS_WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) to today
            LAST_WEEK -> {
                val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1)
                monday to monday.plusDays(6)
            }
            THIS_MONTH -> today.withDayOfMonth(1) to today
            LAST_MONTH -> {
                val first = today.withDayOfMonth(1).minusMonths(1)
                first to first.withDayOfMonth(first.lengthOfMonth())
            }
            THIS_YEAR -> today.withDayOfYear(1) to today
            ALL -> null
        }
    }

    fun startDate(): String = bounds()?.first?.toString() ?: "0000-00-00"

    fun endDate(): String = bounds()?.second?.toString() ?: "9999-12-31"
}

/** 趋势图指标：金额 / 请求次数 */
enum class ChartMetric {
    COST,
    REQUESTS
}

/** 某个月的预算执行情况 */
data class BudgetExecution(
    val month: String,
    val budget: Double,
    val cost: Double
)

data class AnalyticsState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val balance: Double = 0.0,
    val avgDailyCost: Double = 0.0,
    val daysRemaining: Int = 0,
    val trendData: List<DailyUsageSummary> = emptyList(),
    val requestData: List<DailyUsageSummary> = emptyList(),
    val trendRange: TrendRange = TrendRange.THIS_MONTH,
    val metric: ChartMetric = ChartMetric.COST,
    val keySummaries: List<KeyUsageSummary> = emptyList(),
    val projectSummaries: List<ProjectUsageSummary> = emptyList(),
    val alerts: List<AlertHistoryStore.Entry> = emptyList(),
    val budgetExecutions: List<BudgetExecution> = emptyList()
)

@HiltViewModel
class AnalyticsViewModel @Inject constructor(
    private val repository: UsageRepository,
    private val widgetDataCache: WidgetDataCache,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _state = MutableStateFlow(AnalyticsState())
    val state: StateFlow<AnalyticsState> = _state.asStateFlow()

    private var hasLoaded = false

    /** 是否有一次刷新正在进行，避免打开页面时重复请求 */
    private var refreshInFlight = false

    /** 本地库里的全部历史（用于切换时间范围） */
    private var dailyHistory: List<DailyUsageSummary> = emptyList()

    /** 每日请求次数（复用 DailyUsageSummary，totalTokens 字段承载次数） */
    private var requestHistory: List<DailyUsageSummary> = emptyList()

    /**
     * 从 App 安装那个月开始，逐月汇总预算执行情况；
     * 某个月没有单独设置预算就沿用上个月的（最早未设置时用已知最早预算），最新月份排在最前。
     */
    private suspend fun buildBudgetExecutions(): List<BudgetExecution> {
        val budgetMap = BudgetHistoryStore.read(context).toMutableMap()
        if (budgetMap.isEmpty()) {
            // 老版本升级上来、还没触发过保存：用当前设置的预算补一条当月记录
            val current = context.getSharedPreferences("whale_prefs", Context.MODE_PRIVATE)
                .getString("monthly_budget", null)
                ?.toDoubleOrNull() ?: 0.0
            if (current > 0.0) budgetMap[YearMonth.now().toString()] = current
        }
        if (budgetMap.isEmpty()) return emptyList()

        val spendMap = runCatching {
            repository.getMonthlyCostTotals().associate { it.month to it.cost }
        }.getOrElse { emptyMap() }

        val installMonth = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            YearMonth.from(java.time.Instant.ofEpochMilli(info.firstInstallTime)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate())
        }.getOrNull() ?: YearMonth.now()

        val end = YearMonth.now()
        val start = if (installMonth.isAfter(end)) end else installMonth

        val result = mutableListOf<BudgetExecution>()
        var carriedBudget = budgetMap[budgetMap.keys.minOrNull().orEmpty()] ?: 0.0
        var cursor = start
        while (!cursor.isAfter(end)) {
            val key = cursor.toString()
            val budget = budgetMap[key]?.takeIf { it > 0.0 } ?: carriedBudget
            if (budget > 0.0) {
                carriedBudget = budget
                result.add(
                    BudgetExecution(
                        month = key,
                        budget = budget,
                        cost = spendMap[key] ?: 0.0
                    )
                )
            }
            cursor = cursor.plusMonths(1)
        }
        return result.reversed()
    }

    /** 从本地库读上次已记录的数据（不发网络请求），用于打开页面立即有内容 */
    private suspend fun loadLocalData() {
        dailyHistory = repository.getAllDailyCosts()
        requestHistory = repository.getDailyRequestList(null).map {
            DailyUsageSummary(
                date = it.date,
                totalTokens = it.requestCount,
                costAmount = it.requestCount.toDouble()
            )
        }
        val avgDailyCost = repository.getAvgDailyCost(14)
        val cached = widgetDataCache.getBalanceData()
        val balance = cached.totalBalance.toDoubleOrNull() ?: 0.0
        val range = _state.value.trendRange
        val keySummaries = repository.getKeySummary(range.startDate(), range.endDate())
        val projectSummaries = repository.getProjectSummary(range.startDate(), range.endDate())
        val budgetExecutions = buildBudgetExecutions()
        _state.update { current ->
            current.copy(
                balance = if (balance > 0.0) balance else current.balance,
                avgDailyCost = avgDailyCost,
                daysRemaining = if (avgDailyCost > 0.0001) (balance / avgDailyCost).toInt() else 0,
                trendData = filterTrend(dailyHistory, current.trendRange),
                requestData = filterTrend(requestHistory, current.trendRange),
                keySummaries = keySummaries,
                projectSummaries = projectSummaries,
                alerts = AlertHistoryStore.read(context),
                budgetExecutions = budgetExecutions
            )
        }
    }

    /** 切回本页时从本地库重读（不发网络请求），保证与概览页/同步结果一致 */
    fun refreshLocal() {
        viewModelScope.launch { runCatching { loadLocalData() } }
        if (!hasLoaded) refresh(silent = true)
    }

    init {
        // 打开即展示上次已记录的数据，随后后台静默更新
        viewModelScope.launch { runCatching { loadLocalData() } }
        viewModelScope.launch { runCatching { refresh(silent = true) } }
        // 同步/导入完成后自动刷新分析数据（静默，不显示加载页）
        viewModelScope.launch {
            DataRefreshBus.events.collect { refresh(silent = true) }
        }
    }

    fun setMetric(metric: ChartMetric) {
        _state.update { it.copy(metric = metric) }
    }

    fun setTrendRange(range: TrendRange) {
        _state.update {
            it.copy(
                trendRange = range,
                trendData = filterTrend(dailyHistory, range),
                requestData = filterTrend(requestHistory, range)
            )
        }
        viewModelScope.launch {
            val keySummaries = repository.getKeySummary(range.startDate(), range.endDate())
            val projectSummaries = repository.getProjectSummary(range.startDate(), range.endDate())
            _state.update {
                it.copy(
                    keySummaries = keySummaries,
                    projectSummaries = projectSummaries
                )
            }
        }
    }

    private fun filterTrend(
        all: List<DailyUsageSummary>,
        range: TrendRange
    ): List<DailyUsageSummary> {
        val bounds = range.bounds() ?: return all
        val start = bounds.first.toString()
        val end = bounds.second.toString()
        return all.filter { it.date >= start && it.date <= end }
    }

    fun refresh(silent: Boolean = false) {
        if (silent && refreshInFlight) return
        refreshInFlight = true
        viewModelScope.launch {
            if (!silent) _state.update { it.copy(isRefreshing = true) }

            try {
                // 获取当前余额
                val balanceStr = repository.apiKey.first()
                var balance = 0.0
                if (balanceStr.isNotBlank()) {
                    repository.fetchBalance().onSuccess { resp ->
                        balance = resp.balanceInfos.firstOrNull()?.totalBalance?.toDoubleOrNull() ?: 0.0
                    }
                }

                // 拉取最新用量（按月写入本地库），并补齐缺失月份
                runCatching { repository.refreshAndRecord() }
                runCatching { repository.ensureYearHistory() }

                // 获取分析数据
                val avgDailyCost = repository.getAvgDailyCost(14)
                val daysRemaining = if (avgDailyCost > 0.0001) (balance / avgDailyCost).toInt() else 0
                val trendData = repository.getAllDailyCosts()
                dailyHistory = trendData

                requestHistory = repository.getDailyRequestList(null).map {
                    DailyUsageSummary(
                        date = it.date,
                        totalTokens = it.requestCount,
                        costAmount = it.requestCount.toDouble()
                    )
                }
                val range = _state.value.trendRange
                val keySummaries = repository.getKeySummary(range.startDate(), range.endDate())
                val projectSummaries = repository.getProjectSummary(range.startDate(), range.endDate())
                val budgetExecutions = buildBudgetExecutions()

                hasLoaded = true
                _state.update { current ->
                    current.copy(
                        isLoading = false,
                        isRefreshing = false,
                        balance = balance,
                        avgDailyCost = avgDailyCost,
                        daysRemaining = daysRemaining,
                        trendData = filterTrend(dailyHistory, current.trendRange),
                        requestData = filterTrend(requestHistory, current.trendRange),
                        keySummaries = keySummaries,
                        projectSummaries = projectSummaries,
                        alerts = AlertHistoryStore.read(context),
                        budgetExecutions = budgetExecutions
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(isLoading = false, isRefreshing = false) }
            } finally {
                refreshInFlight = false
            }
        }
    }
}
