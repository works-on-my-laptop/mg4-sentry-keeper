package com.mg4.sentrykeeper.core.data

import android.content.Context
import android.util.Log
import com.mg4.sentrykeeper.core.rearm.LogSink
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.buffer
import okio.sink
import okio.source

/**
 * 应用内唯一的事件日志出口：
 *  - 界面拿 [entries]（最近 300 条，给人看的行）
 *  - 文件写 JSONL（`events-yyyyMMdd.jsonl`，2 MB 轮转）
 *  - logcat 用 E 级，车机默认只放 E 级日志
 *
 * 所有写入走一个 Channel + 单 IO writer，避免多线程写文件乱序。
 */
class EventLogger(
    context: Context,
    private val clock: Clock = Clock.systemDefaultZone(),
) : LogSink {

    private sealed interface Item {
        data class Message(val entry: LogEntry) : Item
        data class Event(val entry: LogEntry, val json: String) : Item
    }

    private val tag = "SentryKeeper"
    private val channel = Channel<Item>(capacity = 1024)
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    private val dir: File = (
        context.getExternalFilesDir("logs") ?: File(context.filesDir, "logs")
        ).apply { mkdirs() }

    private val sessionId: String =
        LocalTime.now(clock).format(DateTimeFormatter.ofPattern("HHmmss"))
    private val dayFormat = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val timestampFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    @Volatile
    private var started = false

    fun start(scope: CoroutineScope) {
        if (started) return
        started = true
        scope.launch(Dispatchers.IO) {
            seedFromToday()
            prune()
            record("session_start", "sid" to sessionId)
            for (item in channel) {
                handle(item)
            }
        }
    }

    override fun log(message: String) {
        val timestamp = now()
        val entry = LogEntry(
            timestamp = timestamp.substring(11, 19),
            event = message,
            detail = "",
            raw = "",
        )
        channel.trySend(Item.Message(entry))
    }

    override fun record(event: String, vararg extras: Pair<String, Any?>) {
        val timestamp = now()
        val json = EventCodec.encode(timestamp, event, extras.toList())
        val entry = EventCodec.toEntry(json)
            ?: LogEntry(timestamp.substring(11, 19), event, extras.joinToString(", "), json)
        channel.trySend(Item.Event(entry, json))
    }

    private fun handle(item: Item) {
        when (item) {
            is Item.Message -> {
                Log.e(tag, item.entry.event)
                append(item.entry)
            }

            is Item.Event -> {
                Log.e(tag, item.json)
                append(item.entry)
                write(item.json)
            }
        }
    }

    private fun append(entry: LogEntry) {
        _entries.update { current -> (current + entry).takeLast(300) }
    }

    private fun seedFromToday() {
        try {
            val file = todayFile()
            if (!file.exists()) return
            val lines = file.source().buffer().use { it.readUtf8() }
                .lineSequence()
                .filter { it.isNotBlank() }
                .toList()
            val tail = lines.takeLast(200).mapNotNull(EventCodec::toEntry)
            if (tail.isNotEmpty()) {
                _entries.value = tail
            }
        } catch (t: Throwable) {
            Log.e(tag, "读取历史日志失败: $t")
        }
    }

    /** 启动时按保留策略清理历史日志：超过 7 天或总量超 5 MB 的从最旧开始删。 */
    private fun prune() {
        try {
            val files = dir.listFiles { f -> f.isFile && f.name.startsWith(FILE_PREFIX) }
                ?.map { LogFileInfo(it.name, it.length(), it.lastModified()) }
                ?: return
            val now = clock.millis()
            LogRetention.filesToDelete(files, now).forEach { name ->
                File(dir, name).delete()
            }
        } catch (t: Throwable) {
            Log.e(tag, "清理历史日志失败: $t")
        }
    }

    private fun write(json: String) {
        try {
            var file = todayFile()
            if (LogRetention.shouldRotate(file.length())) {
                val old = File(dir, file.name + ".1")
                old.delete()
                file.renameTo(old)
                file = todayFile()
            }
            file.sink(append = true).buffer().use { sink ->
                sink.writeUtf8(json)
                sink.writeUtf8("\n")
            }
        } catch (t: Throwable) {
            Log.e(tag, "写日志失败: $t")
        }
    }

    private fun todayFile(): File =
        File(dir, "$FILE_PREFIX${LocalDate.now(clock).format(dayFormat)}.jsonl")

    private fun now(): String = LocalDateTime.now(clock).format(timestampFormat)

    private companion object {
        const val FILE_PREFIX = "events-"
    }
}
