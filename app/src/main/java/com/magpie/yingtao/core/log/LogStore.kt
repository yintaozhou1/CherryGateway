package com.magpie.yingtao.core.log

import com.magpie.yingtao.core.store.gatewaySettings
import com.magpie.yingtao.templateApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

enum class LogCategory(val value: String, val label: String) {
    CALL("call", "调用日志"),
    ERROR("error", "错误日志"),
    SYSTEM("system", "运行日志"),
}

data class LogEntry(
    val id: String,
    val time: Long,
    val category: LogCategory,
    val title: String,
    val message: String,
    val provider: String = "",
    val model: String = "",
    val status: Int = 0,
    val firstTokenMs: Long = 0,
    val totalMs: Long = 0,
    val tps: Double = 0.0,
    val promptTokens: Long = 0,
    val completionTokens: Long = 0,
    val cachedTokens: Long = 0,
    val cacheHitRate: Double = 0.0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("time", time).put("category", category.value)
        .put("title", title).put("message", message)
        .put("provider", provider).put("model", model).put("status", status)
        .put("firstTokenMs", firstTokenMs).put("totalMs", totalMs).put("tps", tps)
        .put("promptTokens", promptTokens).put("completionTokens", completionTokens)
        .put("cachedTokens", cachedTokens).put("cacheHitRate", cacheHitRate)

    companion object {
        fun fromJson(o: JSONObject): LogEntry = LogEntry(
            id = o.optString("id"),
            time = o.optLong("time"),
            category = LogCategory.entries.firstOrNull { it.value == o.optString("category") } ?: LogCategory.SYSTEM,
            title = o.optString("title"),
            message = o.optString("message"),
            provider = o.optString("provider"),
            model = o.optString("model"),
            status = o.optInt("status"),
            firstTokenMs = o.optLong("firstTokenMs"),
            totalMs = o.optLong("totalMs"),
            tps = o.optDouble("tps", 0.0),
            promptTokens = o.optLong("promptTokens"),
            completionTokens = o.optLong("completionTokens"),
            cachedTokens = o.optLong("cachedTokens"),
            cacheHitRate = o.optDouble("cacheHitRate", 0.0),
        )
    }
}

/** 日志持久化存储（JSON Lines 文件），最多保留若干条，按保留天数清理。 */
object LogStore {
    private const val MAX_ENTRIES = 3000
    private val lock = Any()
    private val io = Executors.newSingleThreadExecutor()
    private val file: File by lazy { File(templateApp.filesDir, "gateway_logs.jsonl") }

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    init {
        io.execute {
            load()
            cleanupByRetention()
        }
    }

    private fun load() {
        if (!file.exists()) return
        val list = ArrayList<LogEntry>()
        runCatching {
            file.forEachLine { line ->
                if (line.isNotBlank()) {
                    runCatching {
                        list.add(LogEntry.fromJson(JSONObject(line)))
                    }
                }
            }
        }
        _logs.value = list.takeLast(MAX_ENTRIES)
    }

    fun add(entry: LogEntry) {
        if (!gatewaySettings.logEnabled) return
        _logs.value = (_logs.value + entry).takeLast(MAX_ENTRIES)
        io.execute {
            runCatching {
                file.appendText(entry.toJson().toString() + "\n")
                if (file.length() > 8 * 1024 * 1024) rewrite()
            }
        }
    }

    private fun rewrite() {
        val text = _logs.value.joinToString("\n") { it.toJson().toString() }
        file.writeText(text)
    }

    fun clear() {
        _logs.value = emptyList()
        io.execute { runCatching { file.delete() } }
    }

    fun cleanupByRetention() {
        val days = gatewaySettings.logRetentionDays
        val cutoff = System.currentTimeMillis() - days * 24 * 3600_000L
        val filtered = _logs.value.filter { it.time >= cutoff }
        if (filtered.size != _logs.value.size) {
            _logs.value = filtered
            io.execute { runCatching { rewrite() } }
        }
    }

    fun pruneNow() {
        cleanupByRetention()
    }
}
