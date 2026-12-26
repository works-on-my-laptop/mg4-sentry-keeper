package com.mg4.sentrykeeper.core.model

import java.util.Locale

/** 哨兵事实的色调档位：界面只按它取 role 色，不在 Composable 里判断状态。 */
enum class FactTone { ON, OFF, UNKNOWN }

/** hero 图标档位：界面只按它挑图标，不在 Composable 里判断状态。 */
enum class HeroIcon { SYNC, SYNC_DISABLED, PAUSE, BATTERY_ALERT }

/** 哨兵卡的全部内容：文案 + 色调。界面不再自己算「已开启 / 已关闭 / 状态未知」。 */
data class SentryFact(val label: String, val tone: FactTone)

/**
 * 状态页展示模型的输入：全部来自 `KeeperUiState` 加一个走动的时钟。
 *
 * 纯 Kotlin、不含 Compose，`ui/` 与 JVM 单测共用；判定只写在 [WatchingView.from]，
 * Composable 只负责把结果画出来。
 *
 * 服务运行态不在这里：`KeeperUiState.running` 是通知与运行态契约用的字段，判定只认
 * [enabled]（关掉开关）与 [linked]（通道就绪），多一个没人读的输入只会误导。
 */
data class WatchingInput(
    val enabled: Boolean = false,
    val linked: Boolean = false,
    val status: Int = SentryStatus.UNKNOWN,
    val paused: Boolean = false,
    val pauseReason: String? = null,
    val gateEnabled: Boolean = true,
    val gateThreshold: Int = KeeperSettings.GATE_THRESHOLD_DEFAULT,
    val socPercent: Float? = null,
    val gateBlocked: Boolean = false,
    val nextAttemptAt: Long? = null,
    val attemptIndex: Int = 0,
    /** 「上次补开」数值，已由 `RearmStats` 算好：今天 `HH:mm`、跨天 `MM-DD HH:mm`、无记录 `—`。 */
    val lastRearmLabel: String = RearmStats.NO_LAST_SUCCESS,
    /** 「上次补开」副文：有记录 `整车已接受`，无记录 `暂无记录`。 */
    val lastRearmSubtitle: String = RearmStats.NO_LAST_SUBTITLE,
    /** 「今日补开」数值，已由 `RearmStats` 算好：`N 次`（0 也写 `0 次`）。 */
    val todayCountLabel: String = RearmStats.TODAY_EMPTY_LABEL,
    /** 「今日补开」副文：0 → `今日暂无成功`，有成功 → `全部成功`。 */
    val todayCountSubtitle: String = RearmStats.TODAY_EMPTY_SUBTITLE,
    /** 渲染这一刻的时钟（毫秒）：倒计时由它与 [nextAttemptAt] 算，不在这里读真实时间。 */
    val nowMillis: Long = 0L,
)

/**
 * 看守状态页的展示模型：hero 文案 / 图标档位、四卡可见性、恢复按钮、
 * 哨兵事实、电量三档文案与两张补开统计卡。
 *
 * 规则按优先级从上到下，第一条命中即返回（关闭 → 正在连接 → 失败暂停 → 低电量暂停 →
 * 正在补开 → 运行中）。失败暂停写「已暂停」、低电量暂停写「已暂停 · 低电量」：
 * 低电量随电量回升自动继续、没有恢复按钮；失败保护要人点「恢复自动补开」。
 */
data class WatchingView(
    val heroTitle: String,
    val heroSubtitle: String,
    val heroIcon: HeroIcon,
    /** 四卡是否整排可见：开关开着且通道就绪。 */
    val showCards: Boolean,
    /** 是否显示「恢复自动补开」：只有失败保护的暂停才有。 */
    val showResume: Boolean,
    val sentry: SentryFact,
    val socLabel: String,
    val socSubtitle: String,
    /** 电量被低电量闸门拦着：数值用 `error` 色。 */
    val socWarn: Boolean,
    /**
     * 原始电量（0f–1f），由 `socOf` 从 [WatchingInput.socPercent] 算出并截断到该范围，
     * 界面画电量条直接用它、不从 [socLabel] 文案反解析。`null` 表示没有有效读数
     * （开关关闭或读不到）；有效的 0% 是 `0f`，不是 `null`。
     */
    val socFraction: Float?,
    val lastRearmLabel: String,
    val lastRearmSubtitle: String,
    val todayCountLabel: String,
    val todayCountSubtitle: String,
) {
    companion object {

        fun from(input: WatchingInput): WatchingView {
            val hero = heroOf(input)
            val soc = socOf(input)
            return WatchingView(
                heroTitle = hero.title,
                heroSubtitle = hero.subtitle,
                heroIcon = hero.icon,
                showCards = input.enabled && input.linked,
                showResume = input.enabled && input.linked && input.paused,
                sentry = sentryOf(input),
                socLabel = soc.label,
                socSubtitle = soc.subtitle,
                socWarn = soc.warn,
                socFraction = soc.fraction,
                // 两张统计卡的文案由 `RearmStats` 的纯函数算好，这里只透传；
                // 空状态（无记录 / 今天 0 次）的文案也在那里，不在 Composable 里判断。
                lastRearmLabel = input.lastRearmLabel,
                lastRearmSubtitle = input.lastRearmSubtitle,
                todayCountLabel = input.todayCountLabel,
                todayCountSubtitle = input.todayCountSubtitle,
            )
        }

        private const val PLACEHOLDER = "—"

        private data class Hero(
            val title: String,
            val subtitle: String,
            val icon: HeroIcon,
        )

        private data class Soc(
            val label: String,
            val subtitle: String,
            val warn: Boolean,
            val fraction: Float?,
        )

        /** 优先级 1–6，第一条命中即返回。 */
        private fun heroOf(input: WatchingInput): Hero = when {
            !input.enabled -> Hero(
                title = "看守已关闭",
                subtitle = "服务已停止，无法读取哨兵状态。关闭看守不会关闭车机哨兵。",
                icon = HeroIcon.SYNC_DISABLED,
            )

            !input.linked -> Hero(
                title = "正在连接",
                subtitle = "正在连接车机服务，连接后自动补开。",
                icon = HeroIcon.SYNC,
            )

            input.paused -> Hero(
                title = "已暂停",
                subtitle = pauseSubtitle(input.pauseReason),
                icon = HeroIcon.PAUSE,
            )

            gatePaused(input) -> Hero(
                title = "已暂停 · 低电量",
                subtitle = gateSubtitle(input),
                icon = HeroIcon.BATTERY_ALERT,
            )

            input.nextAttemptAt != null -> Hero(
                title = "正在补开",
                subtitle = attemptSubtitle(input),
                icon = HeroIcon.SYNC,
            )

            else -> Hero(
                title = "运行中",
                subtitle = "检测到哨兵模式被关闭后，自动向车机申请重新开启。",
                icon = HeroIcon.SYNC,
            )
        }

        private fun pauseSubtitle(reason: String?): String = when (reason) {
            "frequency" -> "30 分钟内补开次数过多，需要手动恢复。"
            else -> "连续 3 次补开后又被关闭，需要手动恢复。"
        }

        /**
         * 低电量暂停：闸门开着、真的被拦、有电量读数，且哨兵不是已经开着的。
         * 读不到电量时闸门 fail-open，不算暂停。
         */
        private fun gatePaused(input: WatchingInput): Boolean =
            input.gateEnabled &&
                input.gateBlocked &&
                input.socPercent != null &&
                input.status != SentryStatus.ON

        private fun gateSubtitle(input: WatchingInput): String {
            val release = input.gateThreshold + KeeperSettings.GATE_HYSTERESIS_PERCENT
            return "电量回升至 $release% 后自动继续。"
        }

        /** 倒计时：`mm:ss`；到点（或已过点）只写「补开中…」，不写「后重试」。 */
        private fun attemptSubtitle(input: WatchingInput): String {
            val prefix = "第 ${input.attemptIndex} 次尝试 · "
            val remainingMs = (input.nextAttemptAt ?: return prefix + "补开中…") - input.nowMillis
            if (remainingMs <= 0L) return prefix + "补开中…"
            val seconds = remainingMs / 1_000L
            val mmss = String.format(Locale.US, "%02d:%02d", seconds / 60L, seconds % 60L)
            return "$prefix$mmss 后重试。"
        }

        /** 关闭后不再显示关闭前的旧状态：读不到哨兵，一律「状态未知」。 */
        private fun sentryOf(input: WatchingInput): SentryFact {
            if (!input.enabled) return SentryFact("状态未知", FactTone.UNKNOWN)
            return when (input.status) {
                SentryStatus.ON -> SentryFact("已开启", FactTone.ON)
                SentryStatus.OFF -> SentryFact("已关闭", FactTone.OFF)
                else -> SentryFact("状态未知", FactTone.UNKNOWN)
            }
        }

        /** 电量三档：读不到 / 闸门关 / 低于阈值（`socWarn`）/ 高于阈值。 */
        private fun socOf(input: WatchingInput): Soc {
            // 关掉开关就不再读电量：不显示关闭前的旧读数。
            if (!input.enabled) return Soc(PLACEHOLDER, "读不到", warn = false, fraction = null)
            val percent = input.socPercent
                ?: return Soc(PLACEHOLDER, "读不到", warn = false, fraction = null)
            val fraction = (percent / 100f).coerceIn(0f, 1f)
            val label = percentLabel(percent) + "%"
            if (!input.gateEnabled) {
                return Soc(label, "低电量保护已关闭", warn = false, fraction = fraction)
            }
            val threshold = input.gateThreshold
            return if (percent < threshold) {
                Soc(label, "低于阈值 $threshold%", warn = true, fraction = fraction)
            } else {
                Soc(label, "高于阈值 $threshold%", warn = false, fraction = fraction)
            }
        }

        /** 电量数字：整数不显示小数，非整数保留一位。 */
        private fun percentLabel(percent: Float): String =
            if (percent == percent.toInt().toFloat()) {
                percent.toInt().toString()
            } else {
                String.format(Locale.US, "%.1f", percent)
            }
    }
}
