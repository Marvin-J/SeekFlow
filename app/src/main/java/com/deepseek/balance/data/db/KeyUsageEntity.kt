package com.deepseek.balance.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * 按 API Key 的用量（来自官方「用量信息」导出接口）
 */
@Entity(
    tableName = "key_usage",
    indices = [Index(value = ["date", "apiKey", "model", "projectName"], unique = true)]
)
data class KeyUsageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: String,
    val apiKey: String,
    val model: String,
    val projectName: String = "",
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cacheHitTokens: Long = 0,
    val requestCount: Long = 0,
    val totalTokens: Long = 0,
    val costAmount: Double = 0.0
)

@Dao
interface KeyUsageDao {

    @Insert
    suspend fun insert(record: KeyUsageEntity)

    @Query("DELETE FROM key_usage WHERE date = :date AND apiKey = :apiKey AND model = :model AND projectName = :projectName")
    suspend fun deleteByKey(date: String, apiKey: String, model: String, projectName: String)

    @Query("DELETE FROM key_usage WHERE date >= :startDate AND date <= :endDate")
    suspend fun deleteRange(startDate: String, endDate: String)

    @Query("SELECT * FROM key_usage ORDER BY date ASC")
    suspend fun getAll(): List<KeyUsageEntity>

    /** 区间内按天汇总的金额（官方导出数据，日期为本地时区，作为每日消耗的准确来源） */
    @Query("""
        SELECT date, SUM(costAmount) as costAmount
        FROM key_usage
        GROUP BY date
        ORDER BY date ASC
    """)
    suspend fun getDailyCosts(): List<DailyKeyCost>

    /** 按天汇总的请求次数（官方导出数据，日期为本地时区） */
    @Query("""
        SELECT date, SUM(requestCount) as requestCount
        FROM key_usage
        GROUP BY date
        ORDER BY date ASC
    """)
    suspend fun getDailyRequests(): List<DailyKeyRequests>

    /** 指定日期之前（不含当天）的累计金额，作为「今天花了多少」的基准 */
    @Query("SELECT COALESCE(SUM(costAmount), 0.0) FROM key_usage WHERE date < :date")
    suspend fun getCostBefore(date: String): Double

    /** 指定当天的导出金额（导出包覆盖到今天时才有值） */
    @Query("SELECT COALESCE(SUM(costAmount), 0.0) FROM key_usage WHERE date = :date")
    suspend fun getCostOn(date: String): Double

    /** 区间内按 API Key + 项目汇总 */
    @Query("""
        SELECT apiKey,
               projectName,
               SUM(costAmount) as costAmount,
               SUM(totalTokens) as totalTokens,
               SUM(requestCount) as requestCount
        FROM key_usage
        WHERE date >= :fromDate AND date <= :toDate
        GROUP BY apiKey, projectName
        ORDER BY costAmount DESC, totalTokens DESC
    """)
    suspend fun getKeySummaryBetween(fromDate: String, toDate: String): List<KeyUsageSummary>

    /** 区间内按项目汇总 */
    @Query("""
        SELECT projectName,
               SUM(costAmount) as costAmount,
               SUM(totalTokens) as totalTokens,
               SUM(requestCount) as requestCount
        FROM key_usage
        WHERE date >= :fromDate AND date <= :toDate
        GROUP BY projectName
        ORDER BY costAmount DESC, totalTokens DESC
    """)
    suspend fun getProjectSummaryBetween(fromDate: String, toDate: String): List<ProjectUsageSummary>
}

data class DailyKeyCost(
    val date: String,
    val costAmount: Double
)

data class DailyKeyRequests(
    val date: String,
    val requestCount: Long
)

data class KeyUsageSummary(    val apiKey: String,
    val projectName: String,
    val costAmount: Double,
    val totalTokens: Long,
    val requestCount: Long
)

data class ProjectUsageSummary(
    val projectName: String,
    val costAmount: Double,
    val totalTokens: Long,
    val requestCount: Long
)
