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
        assertEquals(
            """{"t":"2026-11-01 00:12:33.123","ev":"sts","from":"开(1)","to":"关(2)"}""",
            json,
        )
    }

    @Test
    fun toEntryAndHumanFormat() {
        val entry = EventCodec.toEntry(
            """{"t":"2026-11-01 00:12:33.123","ev":"sts","from":"开(1)","to":"关(2)"}""",
        )
        requireNotNull(entry)
        assertEquals("00:12:33", entry.timestamp)
        assertEquals("sts", entry.event)
        assertEquals("from=开(1), to=关(2)", entry.detail)
        assertEquals("00:12:33  sts   from=开(1), to=关(2)", EventCodec.human(entry))
    }

    @Test
    fun malformedLineReturnsNull() {
        assertNull(EventCodec.toEntry("not json"))
        assertNull(EventCodec.toEntry("""{"ev":"sts"}"""))
    }

    @Test
    fun detailCanBeEmpty() {
        val entry = EventCodec.toEntry("""{"t":"2026-11-01 00:12:33.123","ev":"session_start"}""")
        requireNotNull(entry)
        assertTrue(entry.detail.isEmpty())
        assertEquals("00:12:33  session_start", EventCodec.human(entry))
    }
}
