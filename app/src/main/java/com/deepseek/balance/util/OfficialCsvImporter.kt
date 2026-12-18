package com.deepseek.balance.util

import com.deepseek.balance.data.db.KeyUsageEntity

/**
 * 解析官方「用量信息」导出包里的 amount CSV（按 API Key 的用量）。
 *
 * 官方 CSV 的列名可能随版本变化，这里按列名关键字兼容两种常见结构：
 * 1) 长表：date / api_key / model / type / amount
 * 2) 宽表：date / api_key / model / prompt_cache_hit_tokens / ... / request_count
 */
object OfficialCsvImporter {

    data class Result(
        val rows: List<KeyUsageEntity>,
        val header: List<String>,
        val rawLineCount: Int,
        val usedLongFormat: Boolean
    )

    private data class Accumulator(
        var promptTokens: Long = 0,
        var cacheHit: Long = 0,
        var cacheMiss: Long = 0,
        var outputTokens: Long = 0,
        var requests: Long = 0,
        var cost: Double = 0.0
    )

    fun parse(text: String): Result {
        val lines = text.removePrefix("\uFEFF")
            .split(Regex("\r?\n"))
            .filter { it.isNotBlank() }

        if (lines.size < 2) return Result(emptyList(), emptyList(), lines.size, false)

        val header = splitCsvLine(lines[0]).map { it.trim() }
        val lower = header.map { it.lowercase() }

        fun find(vararg keys: String): Int =
            lower.indexOfFirst { h -> keys.any { h.contains(it) } }

        val dateIdx = find("date", "日期", "time", "时间")
        val modelIdx = find("model", "模型")
        val keyIdx = find("api_key", "apikey", "密钥", "key_name", "key")
        val typeIdx = find("type", "类型")
        val amountIdx = find("amount", "数量", "value", "数值")
        val costIdx = find("cost", "fee", "费用", "金额")
        val priceIdx = find("price", "单价")
        val projectIdx = lower.indexOfFirst { it.contains("project") && it.contains("name") }
            .takeIf { it >= 0 }
            ?: lower.indexOfFirst { it.contains("project") && !it.contains("_id") && !it.contains("id") }
        val requestIdx = find("request", "请求")
        val hitIdx = find("cache_hit", "hit_token", "命中")
        val missIdx = find("cache_miss", "miss_token", "未命中")
        val promptIdx = find("prompt", "input", "输入")
        val outputIdx = find("completion", "output", "输出")

        if (dateIdx < 0) return Result(emptyList(), header, lines.size, false)

        val longFormat = typeIdx >= 0 && amountIdx >= 0
        val map = LinkedHashMap<String, Accumulator>()
        var skipped = 0

        for (i in 1 until lines.size) {
            val cells = splitCsvLine(lines[i])
            if (cells.size <= dateIdx) {
                skipped++
                continue
            }
            val date = normalizeDate(cells.getOrNull(dateIdx) ?: "")
            if (date.isBlank()) {
                skipped++
                continue
            }
            val model = cells.getOrNull(modelIdx)?.trim().orEmpty().ifBlank { "unknown" }
            val apiKey = cells.getOrNull(keyIdx)?.trim().orEmpty().ifBlank { "未知 Key" }
            val project = cells.getOrNull(projectIdx)?.trim().orEmpty()
                .ifBlank { "默认项目" }
                .let { if (UUID_REGEX.matches(it)) "默认项目" else it }

            val acc = map.getOrPut("$date|$apiKey|$model|$project") { Accumulator() }

            if (longFormat) {
                val type = cells.getOrNull(typeIdx)?.uppercase().orEmpty()
                val amount = cells.getOrNull(amountIdx)?.replace(",", "")?.toDoubleOrNull() ?: 0.0
                when {
                    type.contains("REQUEST") -> acc.requests += amount.toLong()
                    type.contains("CACHE_HIT") -> acc.cacheHit += amount.toLong()
                    type.contains("CACHE_MISS") -> acc.cacheMiss += amount.toLong()
                    type.contains("PROMPT") || type.contains("INPUT") -> acc.promptTokens += amount.toLong()
                    type.contains("RESPONSE") || type.contains("COMPLETION") || type.contains("OUTPUT") ->
                        acc.outputTokens += amount.toLong()
                }
                if (costIdx >= 0) {
                    acc.cost += cells.getOrNull(costIdx)?.replace(",", "")?.toDoubleOrNull() ?: 0.0
                } else if (priceIdx >= 0) {
                    // 官方 amount CSV 给的是单价 × 数量
                    val price = cells.getOrNull(priceIdx)?.replace(",", "")?.toDoubleOrNull() ?: 0.0
                    acc.cost += price * amount
                }
            } else {
                fun num(idx: Int): Long =
                    if (idx < 0) 0L else cells.getOrNull(idx)?.replace(",", "")?.toDoubleOrNull()?.toLong() ?: 0L

                acc.cacheHit += num(hitIdx)
                acc.cacheMiss += num(missIdx)
                acc.promptTokens += num(promptIdx)
                acc.outputTokens += num(outputIdx)
                acc.requests += num(if (requestIdx >= 0) requestIdx else -1)
                if (costIdx >= 0) {
                    acc.cost += cells.getOrNull(costIdx)?.replace(",", "")?.toDoubleOrNull() ?: 0.0
                }
            }
        }

        val rows = map.map { (composite, acc) ->
            val parts = composite.split("|", limit = 4)
            val input = acc.promptTokens + acc.cacheHit + acc.cacheMiss
            KeyUsageEntity(
                date = parts[0],
                apiKey = parts[1],
                model = parts[2],
                projectName = parts.getOrElse(3) { "默认项目" },
                inputTokens = input,
                outputTokens = acc.outputTokens,
                cacheHitTokens = acc.cacheHit,
                requestCount = acc.requests,
                totalTokens = input + acc.outputTokens,
                costAmount = acc.cost
            )
        }.filter { it.totalTokens > 0 || it.requestCount > 0 || it.costAmount > 0.0 }

        return Result(rows, header, lines.size - 1 - skipped, longFormat)
    }

    private fun splitCsvLine(line: String): List<String> {
        val cells = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    cells.add(sb.toString())
                    sb.clear()
                }
                else -> sb.append(ch)
            }
        }
        cells.add(sb.toString())
        return cells
    }

    /** 兼容 2026-12-01 / 2026/12/1 / 2026-12-01 12:00:00 */
    private fun normalizeDate(raw: String): String {
        val cleaned = raw.trim().replace('/', '-').substringBefore(' ').substringBefore('T')
        val parts = cleaned.split('-')
        if (parts.size < 3) return ""
        val y = parts[0].toIntOrNull() ?: return ""
        val m = parts[1].toIntOrNull() ?: return ""
        val d = parts[2].toIntOrNull() ?: return ""
        return String.format("%04d-%02d-%02d", y, m, d)
    }

    /** UUID 形态的项目标识（说明取到了 project_id 而不是 project_name） */
    private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
}
