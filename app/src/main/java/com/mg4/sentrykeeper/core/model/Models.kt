package com.mg4.sentrykeeper.core.model

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromKey(key: String?): ThemeMode =
            entries.firstOrNull { it.name == key } ?: SYSTEM
    }
}

data class KeeperSettings(
    val autoRearm: Boolean = true,
    val rearmOnBoot: Boolean = true,
    val rearmOnScreenOff: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** 用户上次显式开启/关闭补开服务；null = 未知（首次安装/从未操作过）。 */
    val keeperEnabled: Boolean? = null,
)

data class KeeperRuntime(
    val running: Boolean = false,
    val linked: Boolean = false,
    val status: Int = SentryStatus.UNKNOWN,
    val lastSource: String? = null,
    val tps: String? = null,
    val nextAttemptAt: Long? = null,
    val attemptIndex: Int = 0,
    /** 失败保护：连续补开无效或频率过高时暂停自动补开，只能手动恢复。 */
    val paused: Boolean = false,
    val pauseReason: String? = null,
)

object SentryStatus {
    const val UNKNOWN = -1
    const val ON = 1
    const val OFF = 2

    fun name(status: Int): String = when (status) {
        ON -> "开(1)"
        OFF -> "关(2)"
        else -> "未知($status)"
    }
}
