package com.deepseek.balance.data.api

import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query
import retrofit2.http.QueryMap

/** platform.deepseek.com 内部 API */
interface PlatformApi {

    /** 用户概览：余额 + 本月消费 + 本月token */
    @GET("api/v0/users/get_user_summary")
    suspend fun getUserSummary(
        @Header("Authorization") auth: String
    ): PlatformResponse<UserSummary>

    /** 每月用量（token）：按天+按模型 */
    @GET("api/v0/usage/amount")
    suspend fun getUsageAmount(
        @Header("Authorization") auth: String,
        @Query("month") month: Int,
        @Query("year") year: Int
    ): PlatformResponse<UsageAmountData>

    /** 每月费用：按天+按模型 */
    @GET("api/v0/usage/cost")
    suspend fun getUsageCost(
        @Header("Authorization") auth: String,
        @Query("month") month: Int,
        @Query("year") year: Int
    ): PlatformResponse<List<UsageCostData>>

    // ===== 原始返回（仅用于接口探测，确认能否拿到请求次数 / API Key 维度 / 历史月份） =====

    @GET("api/v0/usage/amount")
    suspend fun getUsageAmountRaw(
        @Header("Authorization") auth: String,
        @Query("month") month: Int,
        @Query("year") year: Int,
        @QueryMap extras: Map<String, String>
    ): Response<ResponseBody>

    @GET("api/v0/usage/cost")
    suspend fun getUsageCostRaw(
        @Header("Authorization") auth: String,
        @Query("month") month: Int,
        @Query("year") year: Int,
        @QueryMap extras: Map<String, String>
    ): Response<ResponseBody>

    /** 导出用量明细（zip，内含分 API Key 的 amount CSV） */
    @GET("api/v0/usage/export")
    suspend fun exportUsage(
        @Header("Authorization") auth: String,
        @Query("start") start: Long,
        @Query("end") end: Long,
        @Query("tz") tz: Int,
        @Query("need_stamp") needStamp: Boolean = false
    ): Response<ResponseBody>
}
