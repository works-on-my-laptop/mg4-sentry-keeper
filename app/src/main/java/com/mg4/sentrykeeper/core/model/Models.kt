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
    /** 低电量闸门：开启后电量低于阈值就不再补开（自动与手动都不发）。 */
    val gateEnabled: Boolean = true,
    /** 低电量闸门阈值（百分比，15–50，步长 5）。 */
    val gateThreshold: Int = GATE_THRESHOLD_DEFAULT,
) {
    companion object {
        const val GATE_THRESHOLD_MIN = 15
        const val GATE_THRESHOLD_MAX = 50
        const val GATE_THRESHOLD_STEP = 5
        const val GATE_THRESHOLD_DEFAULT = 20

        /** 闸门滞回：已拦截时要回升到「阈值 + 3 个点」才放行；判定与界面文案共用这一个数。 */
        const val GATE_HYSTERESIS_PERCENT = 3
    }
}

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
    /** 最近一次读到的动力电池电量（0–100 的百分数）；null = 读不到。 */
    val socPercent: Float? = null,
    /**
     * 最近一次成功读数的时刻（毫秒，取自控制器的时间源）；null = 当前没有可用读数。
     * 它是运行态契约要求的那一格（spec「读数时间戳」），供排查与后续界面使用，当前界面不读它。
     */
    val socReadAt: Long? = null,
    /** 低电量闸门当前是否拦着补开；电量回升（阈值 + 3）后自动放行。 */
    val gateBlocked: Boolean = false,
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
