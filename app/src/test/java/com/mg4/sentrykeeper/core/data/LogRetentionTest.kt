package com.mg4.sentrykeeper.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRetentionTest {

    private val now = 1_700_000_000_000L
    private val dayMs = 24L * 60 * 60 * 1000

    private fun file(name: String, size: Long, ageDays: Long) =
        LogFileInfo(name, size, now - ageDays * dayMs)

    @Test
    fun `shouldRotate only above limit`() {
        assertFalse(LogRetention.shouldRotate(LogRetention.MAX_FILE_BYTES))
        assertTrue(LogRetention.shouldRotate(LogRetention.MAX_FILE_BYTES + 1))
    }

    @Test
    fun `keeps files inside retention window`() {
        val files = listOf(file("a.jsonl", 1024, 1), file("b.jsonl", 1024, 6))
        assertEquals(emptyList<String>(), LogRetention.filesToDelete(files, now))
    }

    @Test
    fun `deletes expired files`() {
        val files = listOf(file("old.jsonl", 1024, 8), file("new.jsonl", 1024, 1))
        assertEquals(listOf("old.jsonl"), LogRetention.filesToDelete(files, now))
    }

    @Test
    fun `drops oldest files until total is under limit`() {
        val mb = 1024L * 1024
        val files = listOf(
            file("a.jsonl", 3 * mb, 3),
            file("b.jsonl", 3 * mb, 2),
            file("c.jsonl", 3 * mb, 1),
        )
        val deleted = LogRetention.filesToDelete(files, now)
        assertEquals(listOf("a.jsonl", "b.jsonl"), deleted)
    }

    @Test
    fun `empty list deletes nothing`() {
        assertEquals(emptyList<String>(), LogRetention.filesToDelete(emptyList(), now))
    }
}
