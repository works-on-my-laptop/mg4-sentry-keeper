package com.mg4.sentrykeeper.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventCodecTest {

    @Test
    fun encodeKeepsFieldOrderAndEscapes() {
        val json = EventCodec.encode(
            timestamp = "2026-11-01 00:12:33.123",
            event = "sts",
            extras = listOf("from" to "开(1)", "to" to "关(2)"),
        )
        // JSONL 原文格式是接口：字段顺序与转义都不许变。
        assertEquals(
            """{"t":"2026-11-01 00:12:33.123","ev":"sts","from":"开(1)","to":"关(2)"}""",
            json,
        )
    }

    @Test
    fun toEntryKeepsFullTimestamp() {
        val entry = EventCodec.toEntry(
            """{"t":"2026-11-01 00:12:33.123","ev":"sts","from":"开(1)","to":"关(2)"}""",
        )
        requireNotNull(entry)
        assertEquals("2026-11-01 00:12:33.123", entry.timestamp)
        assertEquals("sts", entry.event)
        assertEquals("from=开(1), to=关(2)", entry.detail)
        assertEquals(
            """{"t":"2026-11-01 00:12:33.123","ev":"sts","from":"开(1)","to":"关(2)"}""",
            entry.raw,
        )
    }

    @Test
    fun humanFormatsDisplayTimeWithRawEventAndDetail() {
        val entry = EventCodec.toEntry(
            """{"t":"2026-11-01 00:12:33.123","ev":"sts","from":"开(1)","to":"关(2)"}""",
        )
        requireNotNull(entry)
        assertEquals("11-01 00:12:33  sts  from=开(1), to=关(2)", line(entry))
    }

    @Test
    fun humanSplitsIntoTimeAndBodyWithoutLosingAnything() {
        val entry = EventCodec.toEntry(
            """{"t":"2026-11-01 00:12:33.123","ev":"sts","from":"开(1)","to":"关(2)"}""",
        )
        requireNotNull(entry)

        assertEquals("11-01 00:12:33", EventCodec.displayTime(entry))
        assertEquals("sts  from=开(1), to=关(2)", EventCodec.displayBody(entry))
    }

    @Test
    fun humanKeepsCrossDayEntriesDistinct() {
        val before = EventCodec.toEntry("""{"t":"2026-12-12 23:59:59.999","ev":"sentry_off"}""")
        val after = EventCodec.toEntry("""{"t":"2026-12-13 00:00:01.001","ev":"sentry_off"}""")
        requireNotNull(before)
        requireNotNull(after)
        assertEquals("12-12 23:59:59  sentry_off", line(before))
        assertEquals("12-13 00:00:01  sentry_off", line(after))
    }

    @Test
    fun detailCanBeEmpty() {
        val entry = EventCodec.toEntry("""{"t":"2026-11-01 00:12:33.123","ev":"session_start"}""")
        requireNotNull(entry)
        assertTrue(entry.detail.isEmpty())
        assertEquals("11-01 00:12:33  session_start", line(entry))
    }

    @Test
    fun humanFallsBackToRawTimestampWhenUnparsable() {
        val entry = LogEntry(timestamp = "00:12:33", event = "session_start", detail = "", raw = "")
        assertEquals("00:12:33  session_start", line(entry))
    }

    /** 活动页一行 = 时间 + 两空格 + 正文；两段分开排是为了分色，文字必须与整行一致。 */
    private fun line(entry: LogEntry): String =
        "${EventCodec.displayTime(entry)}  ${EventCodec.displayBody(entry)}"

    @Test
    fun malformedLineReturnsNull() {
        assertNull(EventCodec.toEntry("not json"))
        assertNull(EventCodec.toEntry("""{"ev":"sts"}"""))
    }
}
