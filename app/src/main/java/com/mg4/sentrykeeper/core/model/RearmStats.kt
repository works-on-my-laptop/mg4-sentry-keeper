package com.mg4.sentrykeeper.core.model

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 两张补开统计卡的纯数据与文案：上次补开时刻 + 今日补开次数。
 *
 * 成功口径只有一条：**回读确认「整车已接受」**（`KeeperController.requestOn` 的 `accepted` 分支）。
 * attach / 回调 / 巡检读到的「开」不是补开成功，不写这里；失败不写，请求发出但没被接受也不写。
 *
 * 日期一律按传入的 [ZoneId]（现场是车机时区，由调用方给 `Clock.systemDefaultZone()`）算：
 * 今天显示 `HH:mm`，跨天显示 `MM-DD HH:mm`，没有记录显示 `—`；今日计数只在同一天累加，
 * 跨过本地午夜自然从 1 重新起算。纯 Kotlin、不读真实时钟，单测传固定毫秒与固定时区。
 */
data class RearmStats(
    /** 最近一次回读确认成功的时刻（毫秒）；null = 还没有成功记录。 */
    val lastSuccessAt: Long? = null,
    /** [countOnDay] 属于哪一天（车机本地日期，`yyyy-MM-dd`）；null = 还没有计数。 */
    val countDay: String? = null,
    /** [countDay] 这一天的成功次数。 */
    val countOnDay: Int = 0,
) {

    /** 记一次回读确认的成功：写上次时刻；同一天累加，跨天从 1 重新起算。 */
    fun recordSuccess(nowMillis: Long, zone: ZoneId): RearmStats {
        val day = dayOf(nowMillis, zone)
        return copy(
            lastSuccessAt = nowMillis,
            countDay = day,
            countOnDay = if (countDay == day) countOnDay + 1 else 1,
        )
    }

    /** 车机本地日期内的成功次数：计数不属于今天就归零（跨午夜清零）。 */
    fun successCountToday(nowMillis: Long, zone: ZoneId): Int =
        if (countDay == dayOf(nowMillis, zone)) countOnDay else 0

    /** 「上次补开」的数值：今天 `HH:mm`，跨天 `MM-DD HH:mm`，没有记录 `—`。 */
    fun lastSuccessLabel(nowMillis: Long, zone: ZoneId): String {
        val at = lastSuccessAt ?: return NO_LAST_SUCCESS
        val zoned = Instant.ofEpochMilli(at).atZone(zone)
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val pattern = if (zoned.toLocalDate() == today) TIME_FORMAT else DATE_TIME_FORMAT
        return zoned.format(pattern)
    }

    /** 「上次补开」的副文：只在真有成功记录时才写「整车已接受」。 */
    fun lastSuccessSubtitle(): String =
        if (lastSuccessAt == null) NO_LAST_SUBTITLE else ACCEPTED_SUBTITLE

    /** 「今日补开」的数值：`N 次`（没有成功也写 `0 次`）。 */
    fun todayCountLabel(nowMillis: Long, zone: ZoneId): String =
        "${successCountToday(nowMillis, zone)} 次"

    /** 「今日补开」的副文：0 → `今日暂无成功`，有成功 → `全部成功`。 */
    fun todayCountSubtitle(nowMillis: Long, zone: ZoneId): String =
        if (successCountToday(nowMillis, zone) > 0) TODAY_OK_SUBTITLE else TODAY_EMPTY_SUBTITLE

    private fun dayOf(nowMillis: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().format(DAY_FORMAT)

    companion object {
        /** 没有成功记录时的「上次补开」数值；界面占位与这里共用一份。 */
        const val NO_LAST_SUCCESS = "—"

        /** 没有成功记录时的「上次补开」副文。 */
        const val NO_LAST_SUBTITLE = "暂无记录"

        /** 回读确认后的「上次补开」副文。 */
        const val ACCEPTED_SUBTITLE = "整车已接受"

        /** 今天 0 次时「今日补开」的数值。 */
        const val TODAY_EMPTY_LABEL = "0 次"

        /** 今天 0 次时「今日补开」的副文。 */
        const val TODAY_EMPTY_SUBTITLE = "今日暂无成功"

        /** 今天有成功时「今日补开」的副文。 */
        const val TODAY_OK_SUBTITLE = "全部成功"

        // 固定 Locale.US：数字补零不随系统语言变成别的数字系统。
        private val DAY_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
        private val TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("HH:mm", Locale.US)
        private val DATE_TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)
    }
}

/**
 * 下一个本地零点的毫秒时刻，严格大于 [nowMillis]。
 *
 * 「今日补开」按本地日期算，App 一直开着跨过午夜时界面需要一个重算的时机：状态流用
 * [nextLocalMidnightMillis] 算出到下一次本地零点的毫秒差，`delay` 到点再发一次信号，
 * 不轮询每分钟、也不读真实时钟。时区由调用方给（现场是车机时区），纯函数、可单测。
 */
fun nextLocalMidnightMillis(nowMillis: Long, zone: ZoneId): Long {
    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    val next = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    // 极端时区下（正好零点、或当地凌晨跳变）次日零点可能不晚于现在：再推一天，
    // 保证返回值严格向后，`delay(next - now)` 不会变成 0 延迟的死循环。
    return if (next > nowMillis) {
        next
    } else {
        today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
    }
}
