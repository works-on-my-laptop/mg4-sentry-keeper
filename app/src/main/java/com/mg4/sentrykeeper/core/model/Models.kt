package com.mg4.sentrykeeper.core.model

data class KeeperSettings(
    /**
     * App 唯一的用户开关：打开 = 启动看守服务并允许自动补开，关闭 = 停服务、不补开。
     * null = 从未设置过（首次安装 / 升级后），一律视为关。
     */
    val enabled: Boolean? = null,
    /** 低电量闸门：开启后电量低于阈值就不再补开。 */
    val gateEnabled: Boolean = true,
    /** 低电量闸门阈值（百分比，15–50，步长 5）。 */
    val gateThreshold: Int = GATE_THRESHOLD_DEFAULT,
) {
    companion object {
        const val GATE_THRESHOLD_MIN = 15
        const val GATE_THRESHOLD_MAX = 50
        const val GATE_THRESHOLD_STEP = 5
        const val GATE_THRESHOLD_DEFAULT = 20

        /** 闸门滞回：拦着时要回升到「阈值 + 3 个点」才放行；判定与界面文案共用这一个数。 */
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
