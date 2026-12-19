package com.lemonkids.kidtask.util

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskTtsTest {

    @Test
    fun `formatter joins title and description with Chinese period and truncates to 200 chars`() {
        assertEquals("练琴。弹完小星星", TaskTtsTextFormatter.buildSpokenText("练琴", "弹完小星星"))
        assertEquals("练琴。弹完小星星", TaskTtsTextFormatter.buildSpokenText("练琴。", "弹完小星星"))
        assertEquals("练琴！弹完小星星", TaskTtsTextFormatter.buildSpokenText("练琴！", "弹完小星星"))
        assertEquals("整理书包", TaskTtsTextFormatter.buildSpokenText("  整理书包  ", "  "))
        assertEquals("写完一页口算", TaskTtsTextFormatter.buildSpokenText("", " 写完一页口算 "))

        val longDesc = "字".repeat(250)
        val truncated = TaskTtsTextFormatter.buildSpokenText("阅读", longDesc)
        assertEquals(200, truncated.length)
        assertTrue(truncated.startsWith("阅读。字"))

        val key = TaskTtsTextFormatter.cacheKeyFor("整理书包", "放好课本")
        assertEquals(
            "qwen-v1|${TaskTtsTextFormatter.DEFAULT_VOICE_ID}|task|0.9|整理书包。放好课本",
            key
        )
    }

    @Test
    fun `audio cache validates mp3 header and evicts oldest entries by LRU`() {
        val tempDir = Files.createTempDirectory("task-tts-cache").toFile()
        try {
            val cache = TaskTtsAudioCache(tempDir, maxBytes = 100L)
            val invalid = byteArrayOf(0x01, 0x02, 0x03, 0x04)
            var threw = false
            try {
                cache.put("key-invalid", invalid)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue(threw)

            val mp3Chunk1 = ByteArray(60).apply {
                this[0] = 'I'.code.toByte()
                this[1] = 'D'.code.toByte()
                this[2] = '3'.code.toByte()
            }
            val mp3Chunk2 = ByteArray(60).apply {
                this[0] = 0xFF.toByte()
                this[1] = 0xFB.toByte()
            }

            val f1 = cache.put("k1", mp3Chunk1)
            f1.setLastModified(1000L)
            val f2 = cache.put("k2", mp3Chunk2)
            f2.setLastModified(2000L)

            assertNull(cache.cachedFile("k1"))
            assertNotNull(cache.cachedFile("k2"))
            assertEquals(1, tempDir.listFiles()?.count { it.name.endsWith(".mp3") })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `speaking tracker identifies active utterance accurately`() {
        val tracker = KidTtsSpeakingTracker()
        val u1 = tracker.startSpeaking("t1")
        assertTrue(tracker.isCurrentUtterance(u1))
        val u2 = tracker.startSpeaking("t2")
        assertFalse(tracker.isCurrentUtterance(u1))
        assertTrue(tracker.isCurrentUtterance(u2))
        tracker.clear()
        assertFalse(tracker.isCurrentUtterance(u2))
    }
}
