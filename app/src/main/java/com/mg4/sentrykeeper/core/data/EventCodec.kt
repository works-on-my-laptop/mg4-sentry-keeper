package com.mg4.sentrykeeper.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class LogEntry(
    val timestamp: String,
    val event: String,
    val detail: String,
    val raw: String,
)

object EventCodec {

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
        val timestamp = if (t.length >= 19) t.substring(11, 19) else t
        val detail = obj.entries
            .filter { it.key != "t" && it.key != "ev" }
            .joinToString(", ") { (key, value) -> "$key=${value.jsonPrimitive.content}" }
        LogEntry(timestamp = timestamp, event = event, detail = detail, raw = json)
    } catch (_: Throwable) {
        null
    }

    fun human(entry: LogEntry): String = buildString {
        append(entry.timestamp)
        append("  ")
        append(entry.event)
        if (entry.detail.isNotEmpty()) {
            append("   ")
            append(entry.detail)
        }
    }
}
