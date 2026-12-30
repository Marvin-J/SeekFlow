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

        const val MODEL_FLASH = "deepseek-v4-flash"
        const val MODEL_PRO = "deepseek-v4-pro"
        const val MODEL_CHAT_REASONER = "deepseek-chat & deepseek-reasoner"
    }

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
    private val monthFormat = SimpleDateFormat("yyyy-MM", Locale.getDefault())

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

    suspend fun fetchMonthlyUsage(year: Int, month: Int): Result<Unit> {
        return try {
            val token = dataStore.data.first()[KEY_USER_TOKEN] ?: ""
            if (token.isBlank()) {
                return Result.failure(Exception("Please set User Token first"))
            }

            val auth = "Bearer $token"
            val amountResp = platformApi.getUsageAmount(auth, month, year)
            val costResp = platformApi.getUsageCost(auth, month, year)

            if (amountResp.code != 0) {
                return Result.failure(Exception("Failed to fetch usage amount: ${amountResp.msg}"))
            }
            if (costResp.code != 0) {
                return Result.failure(Exception("Failed to fetch usage cost: ${costResp.msg}"))
            }

            val amountData = amountResp.data?.bizData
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

            val monthStr = String.format("%04d-%02d", year, month)
            amountData?.days?.forEach { day ->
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
                    val cost = costMap["${day.date}|${modelUsage.model}"] ?: 0.0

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

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun refreshAndRecord(): Result<BalanceResponse> {
        val token = dataStore.data.first()[KEY_USER_TOKEN] ?: ""

        if (token.isNotBlank()) {
            return try {
                val summaryResp = platformApi.getUserSummary("Bearer $token")
                if (summaryResp.code == 0 && summaryResp.data?.bizData != null) {
                    val summary = summaryResp.data.bizData
                    val normalBalance = summary.normalWallets.firstOrNull()?.balance ?: "0"
                    val bonusBalance = summary.bonusWallets.firstOrNull()?.balance ?: "0"

                    val cal = Calendar.getInstance()
                    fetchMonthlyUsage(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)

                    Result.success(
                        BalanceResponse(
                            isAvailable = true,
                            balanceInfos = listOf(
                                BalanceInfo(
                                    currency = summary.normalWallets.firstOrNull()?.currency ?: "CNY",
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
            val lastTotal = dataStore.data.first()[KEY_LAST_TOTAL_BALANCE] ?: currentTotal
            val delta = lastTotal - currentTotal

            if (delta > 0.001) {
                val today = dateFormat.format(Date())
                val month = monthFormat.format(Date())
                usageDao.deleteByDateAndModel(today, "balance-delta")
                usageDao.insert(
                    UsageEntity(
                        timestamp = System.currentTimeMillis(),
                        date = today,
                        month = month,
                        model = "balance-delta",
                        totalTokens = 0,
                        costAmount = delta
                    )
                )
            }

            dataStore.edit { it[KEY_LAST_TOTAL_BALANCE] = currentTotal }
        }
        return result
    }

    suspend fun getDailyCost(date: String = dateFormat.format(Date())): Double {
        return usageDao.getDailyCost(date)
    }

    suspend fun getMonthlyCost(month: String = monthFormat.format(Date())): Double {
        return usageDao.getMonthlyCost(month)
    }

    suspend fun getDailyTotalTokens(date: String = dateFormat.format(Date())): Long {
        return usageDao.getDailyTotalTokens(date)
    }

    suspend fun getMonthlyTotalTokens(month: String = monthFormat.format(Date())): Long {
        return usageDao.getMonthlyTotalTokens(month)
    }

    suspend fun getDailyModelTokens(model: String, date: String = dateFormat.format(Date())): Long {
        return usageDao.getDailyModelTokens(date, model)
    }

    suspend fun getMonthlyModelTokens(model: String, month: String = monthFormat.format(Date())): Long {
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
        val now = Date()
        usageDao.insert(
            UsageEntity(
                timestamp = now.time,
                date = dateFormat.format(now),
                month = monthFormat.format(now),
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
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -days)
        val fromDate = dateFormat.format(cal.time)
        return usageDao.getDailyCostListSince(fromDate)
    }

    /** all daily costs kept in local db (unbounded history) */
    suspend fun getAllDailyCosts(): List<DailyUsageSummary> = usageDao.getAllDailyCosts()

    /** 按月汇总的消耗（预算执行记录用） */
    suspend fun getMonthlyCostTotals(): List<com.deepseek.balance.data.db.MonthlyCostTotal> =
        usageDao.getMonthlyCostTotals()

    /** all raw records for CSV export */
    suspend fun getAllRecords(): List<UsageEntity> = usageDao.getAllRecords()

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

            val monthLabel = dateFormat.format(monthCal.time).take(7)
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
                }.let { dateFormat.format(it.time) }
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

    /** 每 6 小时最多自动同步一次 */
    suspend fun autoSyncKeyExportIfNeeded(months: Int = 12): Boolean {
        val prefs = dataStore.data.first()
        if ((prefs[KEY_USER_TOKEN] ?: "").isBlank()) return false
        val last = prefs[KEY_KEY_SYNC_AT] ?: 0L
        val hasRows = keyUsageDao.getAll().isNotEmpty()
        if (hasRows && System.currentTimeMillis() - last < 6 * 60 * 60 * 1000L) return false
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
            platformApi.getUsageAmountRaw(auth, month0, year0, emptyMap())
        }.getOrNull() ?: return "请求基线数据失败，请检查网络或 Token"
        val baseBody = baseline.body()?.string().orEmpty()

        val log = StringBuilder()
        var matched: Map<String, String>? = null

        for (candidate in keyParamCandidates) {
            val label = candidate.entries.joinToString("&") { "${it.key}=${it.value}" }
            val response = runCatching {
                platformApi.getUsageAmountRaw(auth, month0, year0, candidate)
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
                platformApi.getUsageAmountRaw(auth, month, year, params)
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
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -(days - 1))
        val fromDate = dateFormat.format(cal.time)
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
        dump("usage/amount $year-$month") {
            platformApi.getUsageAmountRaw(auth, month, year, emptyMap())
        }
        dump("usage/cost $year-$month") {
            platformApi.getUsageCostRaw(auth, month, year, emptyMap())
        }

        listOf(1, 6, 12, 24).forEach { ago ->
            val (y, m) = yearMonth(ago)
            dump("usage/amount $y-$m（回溯 $ago 个月）") {
                platformApi.getUsageAmountRaw(auth, m, y, emptyMap())
            }
        }

        dump("usage/amount 尝试 api_key_id=1") {
            platformApi.getUsageAmountRaw(auth, month, year, mapOf("api_key_id" to "1"))
        }
        dump("usage/amount 尝试 api_key_ids=1") {
            platformApi.getUsageAmountRaw(auth, month, year, mapOf("api_key_ids" to "1"))
        }
        dump("usage/amount 尝试 project_id=1") {
            platformApi.getUsageAmountRaw(auth, month, year, mapOf("project_id" to "1"))
        }

        return report.toString()
    }

    /** 鑾峰彇鎸夋ā鍨嬫眹鎬荤殑娑堣垂 */
    suspend fun getModelCosts(days: Int = 30): List<ModelCostSummary> {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -days)
        val fromDate = dateFormat.format(cal.time)
        return usageDao.getModelCostSince(fromDate)
    }

    /** 近 days 天（含今天）的日均消耗；口径与趋势图一致（含 balance-delta 补差），按自然天数平均 */
    suspend fun getAvgDailyCost(days: Int = 7): Double {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -(days - 1))
        val fromDate = dateFormat.format(cal.time)
        val list = usageDao.getDailyCostListSince(fromDate)
        return list.sumOf { it.costAmount } / days
    }

}
