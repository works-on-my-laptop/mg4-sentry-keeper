package com.mg4.sentrykeeper.core.data

/** 一个日志文件的元信息（用于保留策略计算，避免依赖 java.io.File 以便单测）。 */
data class LogFileInfo(
    val name: String,
    val sizeBytes: Long,
    val lastModified: Long,
)

/**
 * 日志保留策略：
 *  - 单文件超过 [MAX_FILE_BYTES] 时轮转（当天日志改名 `.1`，旧 `.1` 删除后覆盖）；
 *  - 只保留最近 [RETENTION_DAYS] 天；
 *  - 总量超过 [MAX_TOTAL_BYTES] 时从最旧的开始删。
 */
object LogRetention {

    const val MAX_FILE_BYTES: Long = 2L * 1024 * 1024
    const val MAX_TOTAL_BYTES: Long = 5L * 1024 * 1024
    const val RETENTION_DAYS: Long = 7L

    private const val DAY_MS = 24L * 60 * 60 * 1000

    fun shouldRotate(sizeBytes: Long): Boolean = sizeBytes > MAX_FILE_BYTES

    /** 返回需要删除的文件名（先按过期，再按总量从旧到新）。 */
    fun filesToDelete(files: List<LogFileInfo>, nowMillis: Long): List<String> {
        if (files.isEmpty()) return emptyList()
        val cutoff = nowMillis - RETENTION_DAYS * DAY_MS

        val expired = files.filter { it.lastModified < cutoff }.map { it.name }
        val survivors = files
            .filter { it.lastModified >= cutoff }
            .sortedBy { it.lastModified }
            .toMutableList()

        var total = survivors.sumOf { it.sizeBytes }
        val overflow = mutableListOf<String>()
        while (total > MAX_TOTAL_BYTES && survivors.isNotEmpty()) {
            val oldest = survivors.removeAt(0)
            total -= oldest.sizeBytes
            overflow += oldest.name
        }
        return expired + overflow
    }
}
