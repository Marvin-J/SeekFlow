package com.deepseek.balance.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.deepseek.balance.data.api.BalanceInfo
import com.deepseek.balance.data.api.BalanceResponse
import com.deepseek.balance.data.api.DeepSeekApi
import com.deepseek.balance.data.api.PlatformApi
import com.deepseek.balance.data.api.UserSummary
import com.deepseek.balance.data.db.DailyUsageSummary
import com.deepseek.balance.data.db.KeyUsageDao
import com.deepseek.balance.data.db.KeyUsageSummary
import com.deepseek.balance.data.db.ModelCostSummary
import com.deepseek.balance.data.db.ProjectUsageSummary
import com.deepseek.balance.data.db.UsageDao
import com.deepseek.balance.data.db.UsageEntity
import com.deepseek.balance.util.OfficialCsvImporter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UsageRepository @Inject constructor(
    private val api: DeepSeekApi,
    private val platformApi: PlatformApi,
    private val usageDao: UsageDao,
    private val keyUsageDao: KeyUsageDao,
    private val dataStore: DataStore<Preferences>
) {
    companion object {
        val KEY_API_KEY = stringPreferencesKey("api_key")
        val KEY_USER_TOKEN = stringPreferencesKey("user_token")
        val KEY_LAST_BALANCE = doublePreferencesKey("last_balance")
        val KEY_LAST_TOTAL_BALANCE = doublePreferencesKey("last_total_balance")
        val KEY_BACKFILLED = booleanPreferencesKey("history_backfilled")
        val KEY_KEY_SYNC_ATTEMPTED = booleanPreferencesKey("key_sync_attempted")
        val KEY_KEY_EXPORT_SYNCED = booleanPreferencesKey("key_export_synced")
        val KEY_KEY_SYNC_AT = longPreferencesKey("key_sync_at")
        val KEY_LAST_REFRESH_DATE = stringPreferencesKey("last_refresh_date")
        val KEY_LAST_REFRESH_AT = longPreferencesKey("last_refresh_at")
        val KEY_TOTAL_COST = stringPreferencesKey("total_cost")
        val KEY_TOTAL_COST_DAY = stringPreferencesKey("total_cost_day")
        val KEY_DAY_BASELINE = stringPreferencesKey("day_baseline_v2")
        val KEY_DAY_BASELINE_DATE = stringPreferencesKey("day_baseline_date_v2")

        const val MODEL_FLASH = "deepseek-v4-flash"
        const val MODEL_PRO = "deepseek-v4-pro"
        const val MODEL_CHAT_REASONER = "deepseek-chat & deepseek-reasoner"

        /** 官方月度总额与逐日明细对不上时的「差额补记」行，用于保证当日/本月金额与官方一致 */
        const val MODEL_MONTH_RESIDUAL = "month-residual"

        /** 旧版本用余额差值估算当日消耗留下的记录，可能与官方逐日费用重复 */
        const val MODEL_BALANCE_DELTA = "balance-delta"
    }

    // 日期字符串统一由 java.time 生成：不可变、线程安全。
    // 之前共用 SimpleDateFormat 实例，多协程并发格式化时会写出错误日期（跨天、跨月时尤其明显）。
    private fun todayStr(): String = java.time.LocalDate.now().toString()

    private fun monthOf(date: String = todayStr()): String = date.take(7)

    /** 本地时区偏移（秒），与官方导出接口的 tz 参数一致 */
    private fun tzOffsetSeconds(): Int =
        TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000

    /** 用量接口的时区参数（与官方前端一致；缺省时服务端按 UTC 分日，跨零点和跨年都会错位） */
    private fun tzParams(extra: Map<String, String> = emptyMap()): Map<String, String> =
        extra + ("tz" to tzOffsetSeconds().toString())

    /** 串行化「先删后插」的写入，避免概览 / 分析 / 小组件并发刷新时出现重复行或瞬时清空 */
    private val usageWriteMutex = Mutex()

    val apiKey: Flow<String> = dataStore.data.map { it[KEY_API_KEY] ?: "" }

    suspend fun saveApiKey(key: String) {
        dataStore.edit { it[KEY_API_KEY] = key }
    }

    val userToken: Flow<String> = dataStore.data.map { it[KEY_USER_TOKEN] ?: "" }

    suspend fun saveUserToken(token: String) {
        dataStore.edit { it[KEY_USER_TOKEN] = token }
    }

    suspend fun fetchBalance(): Result<BalanceResponse> {
        return try {
            val key = dataStore.data.first()[KEY_API_KEY] ?: ""
            if (key.isBlank()) {
                return Result.failure(Exception("Please set API Key first"))
            }

            val response = api.getBalance("Bearer $key")
            Result.success(response)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchUserSummary(): Result<UserSummary> {
        return try {
            val token = dataStore.data.first()[KEY_USER_TOKEN] ?: ""
            if (token.isBlank()) {
                return Result.failure(Exception("Please set User Token first"))
            }

            val response = platformApi.getUserSummary("Bearer $token")
            if (response.code != 0 || response.data?.bizData == null) {
                return Result.failure(
                    Exception(response.msg.ifBlank { "Failed to fetch user summary" })
                )
            }

            Result.success(response.data.bizData)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchMonthlyUsage(year: Int, month: Int): Result<Double> = usageWriteMutex.withLock {
        try {
            val token = dataStore.data.first()[KEY_USER_TOKEN] ?: ""
            if (token.isBlank()) {
                return@withLock Result.failure(Exception("Please set User Token first"))
            }

            val auth = "Bearer $token"
            // 传本地时区偏移：不传时服务端按 UTC 分日，北京时间 0:00–8:00 的用量会落到前一天，
            // 跨年那一刻查「本月」甚至会整月为空，导致当日 / 本月 / 全年全部显示 0。
            val tz = tzOffsetSeconds()
            var amountResp = platformApi.getUsageAmount(auth, month, year, tz)
            var costResp = platformApi.getUsageCost(auth, month, year, tz)
            if (amountResp.code != 0) {
                // 万一接口不接受 tz 参数，退回不带时区的旧调用，避免整个刷新直接失败
                amountResp = platformApi.getUsageAmount(auth, month, year, null)
                costResp = platformApi.getUsageCost(auth, month, year, null)
            }

            if (amountResp.code != 0) {
                return@withLock Result.failure(Exception("Failed to fetch usage amount: ${amountResp.msg}"))
            }

            val costDataList = costResp.data?.bizData
            val costMap = mutableMapOf<String, Double>()
            costDataList?.forEach { currencyData ->
                currencyData.days.forEach { day ->
                    day.data.forEach { modelUsage ->
                        val totalCost = modelUsage.usage.sumOf {
                            it.amount.toDoubleOrNull() ?: 0.0
                        }
                        costMap["${day.date}|${modelUsage.model}"] = totalCost
                    }
                }
            }
            // 费用接口失败不阻断 token 入库，但当天/当月金额要保留库中原值，不能写成 0
            val costAvailable = costResp.code == 0

            val monthStr = String.format(Locale.US, "%04d-%02d", year, month)
            val datesWithRealCost = mutableSetOf<String>()

            amountResp.data?.bizData?.days?.forEach { day ->
                day.data.forEach { modelUsage ->
                    var promptTokens = 0L
                    var cacheHit = 0L
                    var cacheMiss = 0L
                    var responseTokens = 0L
                    var requests = 0L
                    modelUsage.usage.forEach { item ->
                        val amount = item.amount.toLongOrNull() ?: 0L
                        when (item.type) {
                            "PROMPT_TOKEN" -> promptTokens += amount
                            "PROMPT_CACHE_HIT_TOKEN" -> cacheHit += amount
                            "PROMPT_CACHE_MISS_TOKEN" -> cacheMiss += amount
                            "RESPONSE_TOKEN" -> responseTokens += amount
                            "REQUEST" -> requests += amount
                        }
                    }
                    val inputTokens = promptTokens + cacheHit + cacheMiss
                    val totalTokens = inputTokens + responseTokens

                    val key = "${day.date}|${modelUsage.model}"
                    val apiCost = costMap[key]
                    if (apiCost != null) datesWithRealCost.add(day.date)
                    // 官方当天费用是延迟结算的：接口没返回该天费用时沿用库里已有值，避免把 0.42 覆盖成 0
                    val cost = apiCost
                        ?: usageDao.getCostByDateAndModel(day.date, modelUsage.model)

                    usageDao.deleteByDateAndModel(day.date, modelUsage.model)
                    usageDao.insert(
                        UsageEntity(
                            timestamp = System.currentTimeMillis(),
                            date = day.date,
                            month = monthStr,
                            model = modelUsage.model,
                            inputTokens = inputTokens,
                            outputTokens = responseTokens,
                            cacheHitTokens = cacheHit,
                            requestCount = requests,
                            totalTokens = totalTokens,
                            costAmount = cost
                        )
                    )
                }
            }

            // 官方已给出这些天的真实费用，差额补记行 / 旧版余额差额行都不需要了，避免重复计入
            datesWithRealCost.forEach { date ->
                usageDao.deleteResidual(date)
                usageDao.deleteByDateAndModel(date, MODEL_BALANCE_DELTA)
            }

            if (!costAvailable) {
                return@withLock Result.failure(Exception("Failed to fetch usage cost: ${costResp.msg}"))
            }
            Result.success(costMap.values.sum())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 用官方「累计总消费」（total_costs）反推当天花费。
     *
     * usage/cost 的逐日分桶按 UTC 零点切，跨零点会把今天 0–8 点的费用算到昨天；
     * 逐日金额以官方导出为准已修正，但导出不含当天，所以当天只能靠累计值求差：
     * 今天花费 = 当前累计总消费 − 今天零点前的累计（官方导出历史合计，取较大者兜底）。
     */
    private suspend fun applyTodayCostFromTotalCost(totalCost: Double) {
        val today = todayStr()
        val snapshot = dataStore.data.first()

        // 接口「当天」分桶按 UTC 切，且结算明显滞后（实测只给出真实值得四成左右），
        // 只能作为兜底；当天金额优先用官方导出里今天的行，其次用累计总消费差值反推。
        val settledToday = usageDao.getDailyCostExcludingResidual(today)
        val exportToday = runCatching { keyUsageDao.getCostOn(today) }.getOrDefault(0.0)
        val exportHistory = runCatching { keyUsageDao.getCostBefore(today) }.getOrDefault(0.0)
        val diffToday = if (exportHistory > 0.0 && totalCost >= exportHistory) {
            totalCost - exportHistory
        } else {
            null
        }

        val lastCost = snapshot[KEY_TOTAL_COST]?.toDoubleOrNull()
        val lastDay = snapshot[KEY_TOTAL_COST_DAY]
        val yesterday = java.time.LocalDate.now().minusDays(1).toString()

        val todayCost = when {
            // 导出已覆盖今天（导出包按本地日期，且当天部分也能取到）：和累计差值取大，避免导出落后
            diffToday != null -> maxOf(diffToday, exportToday)
            // 没有累计值可用时，用上次刷新时的累计值兜底
            else -> {
                val baseline = lastCost
                    .takeIf { lastCost != null && lastDay == yesterday && lastCost!! <= totalCost }
                    ?: (totalCost - settledToday).takeIf { settledToday > 0.0 }
                    ?: totalCost
                maxOf((totalCost - baseline).coerceAtLeast(0.0), settledToday, exportToday)
            }
        }

        usageDao.deleteResidual(today)
        // 差额补记行的作用：让「接口已结算（可能偏少）」+「补记」恰好等于官方当天的真实金额
        val unsettled = todayCost - settledToday
        if (kotlin.math.abs(unsettled) > 0.005) {
            usageDao.insert(
                UsageEntity(
                    timestamp = System.currentTimeMillis(),
                    date = today,
                    month = monthOf(today),
                    model = MODEL_MONTH_RESIDUAL,
                    costAmount = unsettled
                )
            )
        }

        // 记录当前累计值，供跨天后作为「昨天最后一次刷新」的基准
        dataStore.edit {
            it[KEY_TOTAL_COST] = totalCost.toString()
            it[KEY_TOTAL_COST_DAY] = today
        }
    }

    /**
     * 官方「本月消费」卡片还没结算到今天时的兜底：用两次刷新之间的余额减少额估算今天未结算的部分。
     *
     * 只在「上次刷新也是今天」时使用，避免把跨了几天的余额差全部算到今天头上。
     */
    private suspend fun applyTodayCostFromBalanceDelta(currentTotal: Double) {
        val snapshot = dataStore.data.first()
        val lastTotal = snapshot[KEY_LAST_TOTAL_BALANCE] ?: return
        // 只认 12 小时内的余额快照：跨天的差额可能包含昨天的花费，不能全算到今天
        val lastAt = snapshot[KEY_LAST_REFRESH_AT] ?: return
        if (System.currentTimeMillis() - lastAt > 12L * 60 * 60 * 1000) return

        val delta = lastTotal - currentTotal
        if (delta <= 0.005) return

        val today = todayStr()
        val settledToday = usageDao.getDailyCostExcludingResidual(today)
        usageDao.deleteResidual(today)
        val unsettled = delta - settledToday
        if (unsettled <= 0.005) return

        usageDao.insert(
            UsageEntity(
                timestamp = System.currentTimeMillis(),
                date = today,
                month = monthOf(today),
                model = MODEL_MONTH_RESIDUAL,
                costAmount = unsettled
            )
        )
    }

    suspend fun refreshAndRecord(): Result<BalanceResponse> {
        val token = dataStore.data.first()[KEY_USER_TOKEN] ?: ""

        if (token.isNotBlank()) {
            return try {
                // 先把官方导出同步一遍（受节流/跨天控制），当天金额要靠「累计总消费 − 导出历史合计」求差，
                // 历史没同步完整的话今天就会被算大或算小
                runCatching { autoSyncKeyExportIfNeeded() }
                val summaryResp = platformApi.getUserSummary("Bearer $token")
                if (summaryResp.code == 0 && summaryResp.data?.bizData != null) {
                    val summary = summaryResp.data.bizData
                    val normalBalance = summary.normalWallets?.firstOrNull()?.balance ?: "0"
                    val bonusBalance = summary.bonusWallets?.firstOrNull()?.balance ?: "0"
                    val currency = summary.normalWallets?.firstOrNull()?.currency ?: "CNY"

                    val cal = Calendar.getInstance()
                    val usageResult = fetchMonthlyUsage(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
                    // 月初再补一次上月：官方上一月最后一天的费用常常延迟到跨月后才结算
                    if (cal.get(Calendar.DAY_OF_MONTH) <= 3) {
                        val prev = Calendar.getInstance().apply { add(Calendar.MONTH, -1) }
                        fetchMonthlyUsage(prev.get(Calendar.YEAR), prev.get(Calendar.MONTH) + 1)
                    }

                    // 官方「累计总消费」（total_costs，单调递增，与官网「今天/昨天」同源），
                    // 今天花费 = 当前累计 − 今天零点前的累计（官方导出历史合计 / 上次刷新快照）
                    val totalCost = summary.totalCosts
                        ?.firstOrNull { it.currency.equals(currency, ignoreCase = true) }
                        ?.amount?.toDoubleOrNull()
                        ?: summary.totalCosts?.firstOrNull()?.amount?.toDoubleOrNull()
                        ?: 0.0
                    val currentTotal = normalBalance.toDoubleOrNull() ?: 0.0
                    if (totalCost > 0.0) {
                        applyTodayCostFromTotalCost(totalCost)
                    } else {
                        // 接口没给出累计消费时退回余额变化估算
                        applyTodayCostFromBalanceDelta(currentTotal)
                    }
                    usageDao.deleteModelBefore(MODEL_BALANCE_DELTA, todayStr())
                    usageDao.deleteSettledResiduals(todayStr())
                    dataStore.edit {
                        it[KEY_LAST_TOTAL_BALANCE] = currentTotal
                        it[KEY_LAST_REFRESH_DATE] = todayStr()
                        it[KEY_LAST_REFRESH_AT] = System.currentTimeMillis()
                    }

                    Result.success(
                        BalanceResponse(
                            isAvailable = true,
                            balanceInfos = listOf(
                                BalanceInfo(
                                    currency = currency,
                                    totalBalance = String.format(
                                        "%.2f",
                                        normalBalance.toDoubleOrNull() ?: 0.0
                                    ),
                                    grantedBalance = String.format(
                                        "%.2f",
                                        bonusBalance.toDoubleOrNull() ?: 0.0
                                    ),
                                    toppedUpBalance = String.format(
                                        "%.2f",
                                        normalBalance.toDoubleOrNull() ?: 0.0
                                    )
                                )
                            )
                        )
                    )
                } else {
                    fetchBalance()
                }
            } catch (_: Exception) {
                fetchBalance()
            }
        }

        val result = fetchBalance()
        result.onSuccess { response ->
            val info = response.balanceInfos.firstOrNull()
            val currentTotal = info?.totalBalance?.toDoubleOrNull() ?: return@onSuccess
            val today = todayStr()

            // 只按「余额比上次刷新少了多少」补记今天尚未结算的部分，避免和真实费用重复
            applyTodayCostFromBalanceDelta(currentTotal)
            usageDao.deleteModelBefore(MODEL_BALANCE_DELTA, today)
            usageDao.deleteSettledResiduals(today)

            dataStore.edit {
                it[KEY_LAST_TOTAL_BALANCE] = currentTotal
                it[KEY_LAST_REFRESH_DATE] = today
                it[KEY_LAST_REFRESH_AT] = System.currentTimeMillis()
            }
        }
        return result
    }

    suspend fun getDailyCost(date: String = todayStr()): Double {
        return usageDao.getDailyCost(date)
    }

    suspend fun getMonthlyCost(month: String = monthOf()): Double {
        return usageDao.getMonthlyCost(month)
    }

    suspend fun getDailyTotalTokens(date: String = todayStr()): Long {
        return usageDao.getDailyTotalTokens(date)
    }

    suspend fun getMonthlyTotalTokens(month: String = monthOf()): Long {
        return usageDao.getMonthlyTotalTokens(month)
    }

    suspend fun getDailyModelTokens(model: String, date: String = todayStr()): Long {
        return usageDao.getDailyModelTokens(date, model)
    }

    suspend fun getMonthlyModelTokens(model: String, month: String = monthOf()): Long {
        return usageDao.getMonthlyModelTokens(month, model)
    }

    fun getDailyUsageSince(fromDate: String): Flow<List<DailyUsageSummary>> {
        return usageDao.getDailyUsageSince(fromDate)
    }

    suspend fun addManualRecord(
        model: String,
        inputTokens: Long,
        outputTokens: Long,
        costAmount: Double
    ) {
        val now = System.currentTimeMillis()
        val today = todayStr()
        usageDao.insert(
            UsageEntity(
                timestamp = now,
                date = today,
                month = monthOf(today),
                model = model,
                inputTokens = inputTokens,
                outputTokens = outputTokens,
                totalTokens = inputTokens + outputTokens,
                costAmount = costAmount
            )
        )
    }

    // ===== 鍒嗘瀽鐩稿叧 =====

    /** 鑾峰彇鏈€杩慛澶╃殑姣忔棩娑堣€楀垪琛紙涓嶉€氳繃Flow锛岀洿鎺ヨ繑鍥烇級 */
    suspend fun getDailyCostList(days: Int = 30): List<DailyUsageSummary> {
        val fromDate = java.time.LocalDate.now().minusDays(days.toLong()).toString()
        return usageDao.getDailyCostListSince(fromDate)
    }

    /** all daily costs kept in local db (unbounded history) */
    suspend fun getAllDailyCosts(): List<DailyUsageSummary> = usageDao.getAllDailyCosts()

    /**
     * 每日消耗的「权威口径」：以官方导出（key_usage，天然按本地日期）为准，
     * 导出没有覆盖到的日期（例如今天）回落到接口逐日数据 / 差额补记。
     *
     * 接口 usage/cost 的按日分桶是 UTC 边界，跨零点前后会和官方页面差一天，
     * 所以历史日期一律以导出数据覆盖。
     */
    suspend fun getMergedDailyCosts(): List<DailyUsageSummary> {
        val exportRows = keyUsageDao.getDailyCosts()
        val export = exportRows.associate { it.date to it.costAmount }
        // 官方导出已覆盖的月份：这些月份里没有导出记录的日期就是真 0，不能再掺接口数据
        // （接口按 UTC 分桶，会给出导出里不存在的「幽灵金额」，把历史月份算多）
        val exportMonths = exportRows.map { it.date.take(7) }.toSet()
        val api = usageDao.getAllDailyCosts().associateBy { it.date }
        val dates = (api.keys + export.keys).sorted()
        val today = java.time.LocalDate.now().toString()
        return dates.map { date ->
            val exportCost = export[date]
            val apiRow = api[date]
            val cost = when {
                // 今天永远用「接口已结算 + 累计总消费反推的未结算部分」（必要时和导出里今天的行取大）：
                // 导出包里当天的行只到请求那一刻，直接用会比官网少一截
                date >= today -> maxOf(apiRow?.costAmount ?: 0.0, exportCost ?: 0.0)
                exportCost != null && exportCost > 0.005 -> exportCost
                exportMonths.contains(date.take(7)) -> 0.0
                else -> apiRow?.costAmount ?: 0.0
            }
            DailyUsageSummary(
                date = date,
                totalTokens = apiRow?.totalTokens ?: 0L,
                costAmount = cost
            )
        }
    }

    /** 按月汇总的消耗（预算执行记录用） */
    suspend fun getMonthlyCostTotals(): List<com.deepseek.balance.data.db.MonthlyCostTotal> =
        usageDao.getMonthlyCostTotals()

    /** all raw records for CSV export */
    suspend fun getAllRecords(): List<UsageEntity> = usageDao.getAllRecords()

    /**
     * 每日请求次数：历史同样以官方导出数据为准（接口分桶是 UTC 边界），
     * 导出没有的日期（今天）回落到接口数据。
     */
    suspend fun getMergedDailyRequests(): List<DailyUsageSummary> {
        val export = keyUsageDao.getDailyRequests().associate { it.date to it.requestCount }
        val api = getDailyRequestList(null).associateBy { it.date }
        val dates = (api.keys + export.keys).sorted()
        return dates.map { date ->
            val exportCount = export[date]
            val apiRow = api[date]
            val count = if (exportCount != null && exportCount > 0) exportCount else apiRow?.requestCount ?: 0L
            DailyUsageSummary(date = date, totalTokens = count, costAmount = count.toDouble())
        }
    }

    // ===== 按 API Key 的用量（导入官方 amount CSV） =====

    suspend fun importKeyUsageCsv(text: String): OfficialCsvImporter.Result {
        val result = OfficialCsvImporter.parse(text)
        result.rows.forEach { row ->
            keyUsageDao.deleteByKey(row.date, row.apiKey, row.model, row.projectName)
            keyUsageDao.insert(row)
        }
        return result
    }

    suspend fun getKeySummary(fromDate: String, toDate: String): List<KeyUsageSummary> {
        return keyUsageDao.getKeySummaryBetween(fromDate, toDate)
    }

    suspend fun getProjectSummary(fromDate: String, toDate: String): List<ProjectUsageSummary> {
        return keyUsageDao.getProjectSummaryBetween(fromDate, toDate)
    }

    // ===== 自动同步按 API Key 用量（调用官方导出接口） =====

    /**
     * 调用 platform 的 usage/export 接口（官方「导出」按钮背后的接口），
     * 解压出分 API Key 的 amount CSV 并入库。
     */
    suspend fun syncKeyUsageFromExport(months: Int = 12): String {
        val token = dataStore.data.first()[KEY_USER_TOKEN] ?: ""
        if (token.isBlank()) return "未配置 User Token，无法自动同步"

        val auth = "Bearer $token"
        val tzSeconds = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000
        val report = StringBuilder()
        var totalRows = 0
        var okMonths = 0
        var lastError = ""
        var lastHeader = ""

        for (ago in months - 1 downTo 0) {
            val monthCal = Calendar.getInstance().apply {
                add(Calendar.MONTH, -ago)
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val start = monthCal.timeInMillis / 1000
            val monthEnd = Calendar.getInstance().apply {
                timeInMillis = monthCal.timeInMillis
                add(Calendar.MONTH, 1)
            }.timeInMillis / 1000

            // 导出接口的 end 必须对齐到本地 0 点，否则会返回 JSON 错误而不是 zip
            val todayMidnight = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis / 1000
            var end = minOf(monthEnd, todayMidnight)
            if (end <= start) end = minOf(monthEnd, start + 86_400)

            val monthLabel = String.format(
                Locale.US,
                "%04d-%02d",
                monthCal.get(Calendar.YEAR),
                monthCal.get(Calendar.MONTH) + 1
            )
            val response = runCatching {
                platformApi.exportUsage(auth, start, end, tzSeconds)
            }.getOrNull()

            if (response == null) {
                lastError = "请求异常"
                report.append("$monthLabel 请求异常\n")
                continue
            }
            if (!response.isSuccessful) {
                lastError = "HTTP ${response.code()}"
                report.append("$monthLabel HTTP ${response.code()}\n")
                continue
            }

            val bytes = response.body()?.bytes() ?: continue
            val csvFiles = extractCsvFiles(bytes)
            if (csvFiles.isEmpty()) {
                report.append("$monthLabel 导出包里没有 CSV\n")
                continue
            }

            var monthRows = 0
            for (csv in csvFiles) {
                val parsed = OfficialCsvImporter.parse(decodeText(csv))
                if (parsed.rows.isEmpty()) {
                    if (parsed.header.isNotEmpty()) lastHeader = parsed.header.joinToString(",")
                    continue
                }
                // 先清空该月旧数据，避免历史错误行（如旧版把 cost 文件也解析了）残留
                val monthStart = monthLabel + "-01"
                val monthLastDay = Calendar.getInstance().apply {
                    timeInMillis = monthCal.timeInMillis
                    add(Calendar.MONTH, 1)
                    add(Calendar.DAY_OF_MONTH, -1)
                }.let {
                    String.format(
                        Locale.US,
                        "%04d-%02d-%02d",
                        it.get(Calendar.YEAR),
                        it.get(Calendar.MONTH) + 1,
                        it.get(Calendar.DAY_OF_MONTH)
                    )
                }
                keyUsageDao.deleteRange(monthStart, monthLastDay)

                parsed.rows.forEach { row ->
                    keyUsageDao.deleteByKey(row.date, row.apiKey, row.model, row.projectName)
                    keyUsageDao.insert(row)
                }
                monthRows += parsed.rows.size
            }
            totalRows += monthRows
            okMonths++
            report.append("$monthLabel 导入 $monthRows 条\n")
        }

        return if (totalRows > 0) {
            "同步完成：$okMonths 个月，共 $totalRows 条按 Key 记录\n\n$report"
        } else {
            buildString {
                append("未取到分 Key 数据")
                if (lastError.isNotEmpty()) append("（最后一次：$lastError）")
                append("\n")
                if (lastHeader.isNotEmpty()) append("CSV 表头：$lastHeader\n")
                append(report)
            }
        }
    }

    /** 导出包可能是 zip，也可能直接是 csv；只取 amount 文件（cost 文件没有 Key/类型列） */
    private fun extractCsvFiles(bytes: ByteArray): List<ByteArray> {
        val isZip = bytes.size > 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
        if (!isZip) return listOf(bytes)

        val entries = mutableListOf<Pair<String, ByteArray>>()
        runCatching {
            java.util.zip.ZipInputStream(bytes.inputStream()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name.lowercase()
                    if (!entry.isDirectory && name.endsWith(".csv")) {
                        entries.add(name to zis.readBytes())
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }

        val amountOnly = entries.filter { it.first.contains("amount") }
        return (if (amountOnly.isNotEmpty()) amountOnly else entries).map { it.second }
    }

    /** 优先 UTF-8，出现乱码字符时回退 GBK */
    private fun decodeText(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8)
        return if (utf8.contains('\uFFFD')) String(bytes, charset("GBK")) else utf8
    }

    /** 每 6 小时最多自动同步一次；跨天后立刻重新同步，保证「今天」的基准（历史合计）是最新的 */
    suspend fun autoSyncKeyExportIfNeeded(months: Int = 12): Boolean {
        val prefs = dataStore.data.first()
        if ((prefs[KEY_USER_TOKEN] ?: "").isBlank()) return false
        val last = prefs[KEY_KEY_SYNC_AT] ?: 0L
        val lastDay = if (last > 0L) {
            java.time.Instant.ofEpochMilli(last)
                .atZone(java.time.ZoneId.systemDefault())
                .toLocalDate()
                .toString()
        } else {
            ""
        }
        val hasRows = keyUsageDao.getAll().isNotEmpty()
        val dayChanged = lastDay != todayStr()
        if (hasRows && !dayChanged && System.currentTimeMillis() - last < 6 * 60 * 60 * 1000L) return false
        val report = syncKeyUsageFromExport(months)
        val ok = report.startsWith("同步完成")
        if (ok) dataStore.edit { it[KEY_KEY_SYNC_AT] = System.currentTimeMillis() }
        return ok
    }

    // ===== 自动尝试按 API Key 同步（无需手动导出） =====

    /** 候选参数：命中哪个就用哪个拉分 Key 数据 */
    private val keyParamCandidates = listOf(
        mapOf("group_by" to "api_key"),
        mapOf("group_by" to "key"),
        mapOf("group_by" to "1"),
        mapOf("api_key_id" to "0"),
        mapOf("api_key_ids" to "0"),
        mapOf("key_id" to "0"),
        mapOf("api_key" to "0"),
        mapOf("project_id" to "0"),
        mapOf("group_by" to "project")
    )

    suspend fun autoSyncKeyUsageIfNeeded(months: Int = 24): String {
        val prefs = dataStore.data.first()
        if (prefs[KEY_KEY_SYNC_ATTEMPTED] == true) return "已尝试过自动同步，跳过"
        val report = autoSyncKeyUsage(months)
        dataStore.edit { it[KEY_KEY_SYNC_ATTEMPTED] = true }
        return report
    }

    /**
     * 依次尝试候选参数，响应与基线不同即认为该维度可用，
     * 然后用同一参数回补历史月份并写入 key_usage 表。
     */
    suspend fun autoSyncKeyUsage(months: Int = 24): String {
        val token = dataStore.data.first()[KEY_USER_TOKEN] ?: ""
        if (token.isBlank()) return "未配置 User Token，无法自动同步"

        val auth = "Bearer $token"
        val cal0 = Calendar.getInstance()
        val year0 = cal0.get(Calendar.YEAR)
        val month0 = cal0.get(Calendar.MONTH) + 1

        val baseline = runCatching {
            platformApi.getUsageAmountRaw(auth, month0, year0, tzParams())
        }.getOrNull() ?: return "请求基线数据失败，请检查网络或 Token"
        val baseBody = baseline.body()?.string().orEmpty()

        val log = StringBuilder()
        var matched: Map<String, String>? = null

        for (candidate in keyParamCandidates) {
            val label = candidate.entries.joinToString("&") { "${it.key}=${it.value}" }
            val response = runCatching {
                platformApi.getUsageAmountRaw(auth, month0, year0, tzParams(candidate))
            }.getOrNull()

            if (response == null) {
                log.append("$label → 请求异常\n")
                continue
            }
            val body = (if (response.isSuccessful) {
                response.body()
            } else {
                response.errorBody()
            })?.string().orEmpty()

            val same = body == baseBody
            log.append("$label → HTTP ${response.code()}，${if (same) "未生效" else "响应不同"}\n")

            if (response.code() == 200 && !same) {
                matched = candidate
                break
            }
        }

        if (matched == null) {
            return buildString {
                append("未发现支持按 API Key 的内部参数，只能使用官方导出 CSV。\n\n")
                append(log)
            }
        }

        val label = matched.entries.joinToString("&") { "${it.key}=${it.value}" }
        val params: Map<String, String> = matched
        var savedRows = 0

        for (ago in months downTo 0) {
            val cal = Calendar.getInstance()
            cal.add(Calendar.MONTH, -ago)
            val year = cal.get(Calendar.YEAR)
            val month = cal.get(Calendar.MONTH) + 1

            val body = runCatching {
                platformApi.getUsageAmountRaw(auth, month, year, tzParams(params))
            }.getOrNull()?.let { if (it.isSuccessful) it.body()?.string() else null } ?: continue

            savedRows += storeKeyUsageJson(body)
        }

        return if (savedRows > 0) {
            "自动同步成功（$label），写入 $savedRows 条按 Key 记录"
        } else {
            "参数 $label 有响应差异，但未能解析出分 Key 数据；建议用官方导出的 CSV 导入。\n\n$log"
        }
    }

    /** 通用解析：兼容返回里带 api_key / key / project 等字段的情况 */
    private suspend fun storeKeyUsageJson(json: String): Int {
        return runCatching {
            val root = com.google.gson.JsonParser.parseString(json).asJsonObject
            val days = root.getAsJsonObject("data")
                ?.getAsJsonObject("biz_data")
                ?.getAsJsonArray("days") ?: return 0

            var count = 0
            for (dayEl in days) {
                val day = dayEl.asJsonObject
                val date = day.get("date")?.asString ?: continue
                val models = day.getAsJsonArray("data") ?: continue

                for (modelEl in models) {
                    val item = modelEl.asJsonObject
                    val model = item.get("model")?.asString ?: "unknown"
                    val apiKey = listOf(
                        "api_key_name", "api_key", "apiKey", "key_name",
                        "key", "project_name", "project"
                    ).firstNotNullOfOrNull { field ->
                        item.get(field)?.takeIf { !it.isJsonNull }?.asString
                    } ?: model

                    var prompt = 0L
                    var hit = 0L
                    var miss = 0L
                    var output = 0L
                    var requests = 0L

                    item.getAsJsonArray("usage")?.forEach { usageEl ->
                        val usage = usageEl.asJsonObject
                        val type = usage.get("type")?.asString?.uppercase().orEmpty()
                        val amount = usage.get("amount")?.asString?.toLongOrNull() ?: 0L
                        when {
                            type.contains("REQUEST") -> requests += amount
                            type.contains("CACHE_HIT") -> hit += amount
                            type.contains("CACHE_MISS") -> miss += amount
                            type.contains("PROMPT") || type.contains("INPUT") -> prompt += amount
                            type.contains("RESPONSE") || type.contains("COMPLETION") || type.contains("OUTPUT") ->
                                output += amount
                        }
                    }

                    val input = prompt + hit + miss
                    val entity = UsageEntity(
                        timestamp = System.currentTimeMillis(),
                        date = date,
                        month = date.take(7),
                        model = model,
                        inputTokens = input,
                        outputTokens = output,
                        cacheHitTokens = hit,
                        requestCount = requests,
                        totalTokens = input + output,
                        costAmount = 0.0
                    )

                    keyUsageDao.deleteByKey(date, apiKey, model, "")
                    keyUsageDao.insert(
                        com.deepseek.balance.data.db.KeyUsageEntity(
                            date = date,
                            apiKey = apiKey,
                            model = model,
                            projectName = "",
                            inputTokens = entity.inputTokens,
                            outputTokens = entity.outputTokens,
                            cacheHitTokens = entity.cacheHitTokens,
                            requestCount = entity.requestCount,
                            totalTokens = entity.totalTokens,
                            costAmount = 0.0
                        )
                    )
                    count++
                }
            }
            count
        }.getOrDefault(0)
    }

    /** 每日请求次数（days = null 表示全部历史） */
    suspend fun getDailyRequestList(days: Int?): List<com.deepseek.balance.data.db.DailyRequest> {
        val all = usageDao.getAllDailyRequests()
        if (days == null) return all
        val fromDate = java.time.LocalDate.now().minusDays((days - 1).toLong()).toString()
        return all.filter { it.date >= fromDate }
    }

    /** 补齐最近 N 个月中本地缺少数据的月份（全年/全部趋势需要） */
    suspend fun ensureYearHistory(months: Int = 12) {
        val existingMonths = usageDao.getAllRecords().map { it.month }.toSet()
        for (ago in 0 until months) {
            val cal = Calendar.getInstance()
            cal.add(Calendar.MONTH, -ago)
            val year = cal.get(Calendar.YEAR)
            val month = cal.get(Calendar.MONTH) + 1
            val key = String.format(Locale.US, "%04d-%02d", year, month)
            if (key !in existingMonths) {
                fetchMonthlyUsage(year, month)
            }
        }
    }

    /**
     * 一次性回补历史月份（实测接口可回溯 24 个月以上）。
     * 只在第一次成功执行后打标记，失败不会反复重试。
     */
    suspend fun backfillHistoryIfNeeded(months: Int = 36): Boolean {
        val prefs = dataStore.data.first()
        if (prefs[KEY_BACKFILLED] == true) return false

        val token = prefs[KEY_USER_TOKEN] ?: ""
        if (token.isBlank()) return false

        var successCount = 0
        for (ago in months downTo 1) {
            val cal = Calendar.getInstance()
            cal.add(Calendar.MONTH, -ago)
            val year = cal.get(Calendar.YEAR)
            val month = cal.get(Calendar.MONTH) + 1
            fetchMonthlyUsage(year, month).onSuccess { successCount++ }
        }

        if (successCount > 0) {
            dataStore.edit { it[KEY_BACKFILLED] = true }
            return true
        }
        return false
    }

    // ===== API probing (diagnostics only) =====
    suspend fun probeApi(): String {
        val token = dataStore.data.first()[KEY_USER_TOKEN] ?: ""
        if (token.isBlank()) {
            return "未配置 User Token，无法探测。请先在设置里填写 User Token 并保存。"
        }
        val auth = "Bearer $token"
        val report = StringBuilder()
        report.append("探测时间: ")
            .append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date()))
            .append('\n')
        report.append("User Token: 已配置（长度 ").append(token.length).append("）\n\n")

        suspend fun dump(
            title: String,
            call: suspend () -> retrofit2.Response<okhttp3.ResponseBody>
        ) {
            report.append("### ").append(title).append('\n')
            runCatching { call() }
                .onSuccess { response ->
                    report.append("HTTP ").append(response.code()).append('\n')
                    val body = (if (response.isSuccessful) {
                        response.body()
                    } else {
                        response.errorBody()
                    })?.string().orEmpty()
                    report.append("长度 ").append(body.length).append('\n')
                    report.append(body.take(2000)).append('\n')
                }
                .onFailure { e ->
                    report.append("异常: ").append(e.message).append('\n')
                }
            report.append('\n')
        }

        fun yearMonth(monthsAgo: Int): Pair<Int, Int> {
            val cal = Calendar.getInstance()
            cal.add(Calendar.MONTH, -monthsAgo)
            return cal.get(Calendar.YEAR) to cal.get(Calendar.MONTH) + 1
        }

        val (year, month) = yearMonth(0)
        dump("usage/amount $year-$month（tz=${tzOffsetSeconds()}）") {
            platformApi.getUsageAmountRaw(auth, month, year, tzParams())
        }
        dump("usage/cost $year-$month（tz=${tzOffsetSeconds()}）") {
            platformApi.getUsageCostRaw(auth, month, year, tzParams())
        }

        listOf(1, 6, 12, 24).forEach { ago ->
            val (y, m) = yearMonth(ago)
            dump("usage/amount $y-$m（回溯 $ago 个月）") {
                platformApi.getUsageAmountRaw(auth, m, y, tzParams())
            }
        }

        dump("usage/amount 尝试 api_key_id=1") {
            platformApi.getUsageAmountRaw(auth, month, year, tzParams(mapOf("api_key_id" to "1")))
        }
        dump("usage/amount 尝试 api_key_ids=1") {
            platformApi.getUsageAmountRaw(auth, month, year, tzParams(mapOf("api_key_ids" to "1")))
        }
        dump("usage/amount 尝试 project_id=1") {
            platformApi.getUsageAmountRaw(auth, month, year, tzParams(mapOf("project_id" to "1")))
        }

        return report.toString()
    }

    /** 鑾峰彇鎸夋ā鍨嬫眹鎬荤殑娑堣垂 */
    suspend fun getModelCosts(days: Int = 30): List<ModelCostSummary> {
        val fromDate = java.time.LocalDate.now().minusDays(days.toLong()).toString()
        return usageDao.getModelCostSince(fromDate)
    }

    /** 近 days 天（含今天）的日均消耗；口径与趋势图一致（含 balance-delta 补差），按自然天数平均 */
    suspend fun getAvgDailyCost(days: Int = 7): Double {
        val fromDate = java.time.LocalDate.now().minusDays((days - 1).toLong()).toString()
        val list = getMergedDailyCosts().filter { it.date >= fromDate }
        return list.sumOf { it.costAmount } / days
    }

}
