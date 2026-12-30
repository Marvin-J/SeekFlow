package com.deepseek.balance.util

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 低余额告警历史（保存在 whale_prefs，最多保留 20 条，最新的在前）
 */
object AlertHistoryStore {

    private const val PREFS = "whale_prefs"
    private const val KEY = "balance_alert_history"
    private const val MAX_ENTRIES = 20

    data class Entry(
        val time: Long,
        val balance: String,
        val threshold: String
    )

    /** 同一阈值 24 小时内只记录一条，避免余额持续偏低时反复刷屏 */
    private const val DEDUPE_WINDOW_MS = 24L * 60 * 60 * 1000

    fun append(context: Context, balance: String, threshold: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val list = read(context).toMutableList()

        val now = System.currentTimeMillis()
        val last = list.firstOrNull()
        if (last != null && last.threshold == threshold && now - last.time < DEDUPE_WINDOW_MS) {
            return
        }

        list.add(0, Entry(now, balance, threshold))

        val json = JSONArray()
        list.take(MAX_ENTRIES).forEach { entry ->
            json.put(
                JSONObject()
                    .put("t", entry.time)
                    .put("b", entry.balance)
                    .put("h", entry.threshold)
            )
        }
        prefs.edit().putString(KEY, json.toString()).apply()
    }

    fun read(context: Context): List<Entry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()

        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                Entry(
                    time = obj.optLong("t"),
                    balance = obj.optString("b"),
                    threshold = obj.optString("h")
                )
            }
        }.getOrElse { emptyList() }
    }
}
