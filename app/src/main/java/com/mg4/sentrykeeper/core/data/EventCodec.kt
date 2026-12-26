package com.mg4.sentrykeeper.core.data

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** 一条日志。`timestamp` 是落盘时间原样（`yyyy-MM-dd HH:mm:ss.SSS`），展示时才缩短到分钟级日期。 */
data class LogEntry(
    val timestamp: String,
    val event: String,
    val detail: String,
    val raw: String,
)

object EventCodec {

    /** JSONL 里的 `t`：完整日期时间，带毫秒。 */
    private val storedFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    /** 界面行首的时间：`MM-dd HH:mm:ss`，跨天也能看出是哪天。 */
    private val displayFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

    fun encode(timestamp: String, event: String, extras: List<Pair<String, Any?>>): String =
        buildJsonObject {
            put("t", timestamp)
            put("ev", event)
            extras.forEach { (key, value) ->
                put(key, value?.toString() ?: "null")
            }
        }.toString()

    fun toEntry(json: String): LogEntry? = try {
        val obj = Json.parseToJsonElement(json).jsonObject
        val t = obj["t"]?.jsonPrimitive?.content ?: return null
        val event = obj["ev"]?.jsonPrimitive?.content ?: return null
        val detail = obj.entries
            .filter { it.key != "t" && it.key != "ev" }
            .joinToString(", ") { (key, value) -> "$key=${value.jsonPrimitive.content}" }
        LogEntry(timestamp = t, event = event, detail = detail, raw = json)
    } catch (_: Throwable) {
        null
    }

    /** 界面行首的时间段：`MM-DD HH:MM:SS`；时间解析不出来就原样输出。 */
    fun displayTime(entry: LogEntry): String = formatTime(entry.timestamp)

    /** 界面行的正文段：`event`，有 detail 时再接两空格与 detail；不做中文映射。 */
    fun displayBody(entry: LogEntry): String = buildString {
        append(entry.event)
        if (entry.detail.isNotEmpty()) {
            append("  ")
            append(entry.detail)
        }
    }

    private fun formatTime(timestamp: String): String = try {
        LocalDateTime.parse(timestamp, storedFormat).format(displayFormat)
    } catch (_: Throwable) {
        timestamp
    }
}
