package com.deepseek.balance.util

import android.content.Context
import org.json.JSONObject

/**
 * 每月预算的历史快照（保存在 whale_prefs）。
 *
 * 用户每次在设置页保存月度预算时，记录当前自然月的值；读取时按月份回看，
 * 某个月没有单独设置就沿用上个月的预算。
 */
object BudgetHistoryStore {

    private const val PREFS = "whale_prefs"
    private const val KEY = "budget_history"

    /** 记录某个月的预算（同一月重复保存会覆盖） */
    fun record(context: Context, month: String, budget: Double) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = runCatching { JSONObject(prefs.getString(KEY, null) ?: "{}") }
            .getOrElse { JSONObject() }
        json.put(month, budget)
        prefs.edit().putString(KEY, json.toString()).apply()
    }

    /** 读取全部月份预算记录（key 为 "yyyy-MM"） */
    fun read(context: Context): Map<String, Double> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyMap()

        return runCatching {
            val json = JSONObject(raw)
            json.keys().asSequence()
                .filter { json.optDouble(it) > 0.0 }
                .associateWith { json.optDouble(it) }
        }.getOrElse { emptyMap() }
    }
}
