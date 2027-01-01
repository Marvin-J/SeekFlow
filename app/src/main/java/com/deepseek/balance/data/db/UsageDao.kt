package com.deepseek.balance.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface UsageDao {

    @Insert
    suspend fun insert(record: UsageEntity)

    /** 删除指定日期+模型的记录（用于刷新时替换） */
    @Query("DELETE FROM usage_records WHERE date = :date AND model = :model")
    suspend fun deleteByDateAndModel(date: String, model: String)

    /** 查询指定日期的总消耗 */
    @Query("SELECT COALESCE(SUM(costAmount), 0.0) FROM usage_records WHERE date = :date")
    suspend fun getDailyCost(date: String): Double

    /** 指定日期 + 模型已记录的费用（接口当天费用延迟结算时用于保留旧值） */
    @Query("SELECT COALESCE(SUM(costAmount), 0.0) FROM usage_records WHERE date = :date AND model = :model")
    suspend fun getCostByDateAndModel(date: String, model: String): Double

    /** 指定日期已记录的真实费用（不含差额补记行，用于判断官方当天费用是否已结算） */
    @Query("SELECT COALESCE(SUM(costAmount), 0.0) FROM usage_records WHERE date = :date AND model != 'month-residual'")
    suspend fun getDailyCostExcludingResidual(date: String): Double

    /** 删除指定日期的「月度差额补记」行 */
    @Query("DELETE FROM usage_records WHERE date = :date AND model = 'month-residual'")
    suspend fun deleteResidual(date: String)

    /** 指定月份里除某天以外的已记录费用（不含差额补记行） */
    @Query("""
        SELECT COALESCE(SUM(costAmount), 0.0) FROM usage_records
        WHERE date LIKE :month || '-%' AND date != :excludeDate AND model != 'month-residual'
    """)
    suspend fun getMonthCostExcluding(month: String, excludeDate: String): Double

    /** 查询指定月份的总消耗；按 date 前缀统计，兼容量为空的旧记录，口径与全年趋势一致 */
    @Query("SELECT COALESCE(SUM(costAmount), 0.0) FROM usage_records WHERE date LIKE :month || '-%'")
    suspend fun getMonthlyCost(month: String): Double

    /** 查询指定日期指定模型的token总量 */
    @Query("SELECT COALESCE(SUM(totalTokens), 0) FROM usage_records WHERE date = :date AND model = :model")
    suspend fun getDailyModelTokens(date: String, model: String): Long

    /** 查询指定月份指定模型的token总量 */
    @Query("SELECT COALESCE(SUM(totalTokens), 0) FROM usage_records WHERE month = :month AND model = :model")
    suspend fun getMonthlyModelTokens(month: String, model: String): Long

    /** 查询最近N天的每日消耗（用于柱状图） */
    @Query("""
        SELECT date, SUM(totalTokens) as totalTokens, SUM(costAmount) as costAmount
        FROM usage_records
        WHERE date >= :fromDate
        GROUP BY date
        ORDER BY date ASC
    """)
    fun getDailyUsageSince(fromDate: String): Flow<List<DailyUsageSummary>>

    /** 查询指定日期的总token */
    @Query("SELECT COALESCE(SUM(totalTokens), 0) FROM usage_records WHERE date = :date")
    suspend fun getDailyTotalTokens(date: String): Long

    /** 查询指定月份的总token */
    @Query("SELECT COALESCE(SUM(totalTokens), 0) FROM usage_records WHERE month = :month")
    suspend fun getMonthlyTotalTokens(month: String): Long

    /** 查询所有记录 */
    @Query("SELECT * FROM usage_records ORDER BY timestamp DESC LIMIT :limit")
    fun getRecentRecords(limit: Int = 100): Flow<List<UsageEntity>>

    /** 按模型汇总消费（用于饼图） */
    @Query("""
        SELECT model, SUM(costAmount) as costAmount, SUM(totalTokens) as totalTokens
        FROM usage_records
        WHERE date >= :fromDate AND model != 'balance-delta' AND model != 'month-residual'
        GROUP BY model
    """)
    suspend fun getModelCostSince(fromDate: String): List<ModelCostSummary>

    /** 查询每天的消耗（用于趋势图，包含balance-delta） */
    @Query("""
        SELECT date, SUM(totalTokens) as totalTokens, SUM(costAmount) as costAmount
        FROM usage_records
        WHERE date >= :fromDate
        GROUP BY date
        ORDER BY date ASC
    """)
    suspend fun getDailyCostListSince(fromDate: String): List<DailyUsageSummary>

    /** 全量每日汇总（长期留存的历史，不限时间） */
    @Query("""
        SELECT date, SUM(totalTokens) as totalTokens, SUM(costAmount) as costAmount
        FROM usage_records
        GROUP BY date
        ORDER BY date ASC
    """)
    suspend fun getAllDailyCosts(): List<DailyUsageSummary>

    /** 全量原始记录（导出 CSV 用） */
    @Query("SELECT * FROM usage_records ORDER BY date ASC, model ASC")
    suspend fun getAllRecords(): List<UsageEntity>

    /** 全量每日请求次数 */
    @Query("""
        SELECT date, SUM(requestCount) as requestCount
        FROM usage_records
        GROUP BY date
        ORDER BY date ASC
    """)
    suspend fun getAllDailyRequests(): List<DailyRequest>

    /** 按月汇总消耗（用于预算执行记录，全量历史） */
    @Query("""
        SELECT substr(date, 1, 7) AS month, COALESCE(SUM(costAmount), 0.0) AS cost
        FROM usage_records
        GROUP BY month
        ORDER BY month ASC
    """)
    suspend fun getMonthlyCostTotals(): List<MonthlyCostTotal>
}

/** 每日汇总 */
data class DailyUsageSummary(
    val date: String,
    val totalTokens: Long,
    val costAmount: Double
)

/** 模型消费汇总 */
data class ModelCostSummary(
    val model: String,
    val costAmount: Double,
    val totalTokens: Long
)

/** 每日请求次数 */
data class DailyRequest(
    val date: String,
    val requestCount: Long
)

/** 每月消耗汇总（"yyyy-MM"） */
data class MonthlyCostTotal(
    val month: String,
    val cost: Double
)
