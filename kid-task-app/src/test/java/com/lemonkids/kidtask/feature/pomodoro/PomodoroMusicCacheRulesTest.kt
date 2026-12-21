package com.lemonkids.kidtask.feature.pomodoro

import com.lemonkids.shared.model.AlarmBackgroundMusicAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class PomodoroMusicCacheRulesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sampleAsset(
        id: String = "music_1",
        version: String = "1",
        mimeType: String = "audio/mpeg",
        bytes: ByteArray = "mock-audio-data".toByteArray()
    ): AlarmBackgroundMusicAsset = AlarmBackgroundMusicAsset(
        id = id,
        name = "轻柔铃声",
        version = version,
        objectPath = "published/music_1/background.${if (mimeType == "audio/ogg") "ogg" else "mp3"}",
        mimeType = mimeType,
        sizeBytes = bytes.size.toLong(),
        sha256 = sha256Hex(bytes),
        durationMs = 45_000L
    )

    @Test
    fun `fileName uses deterministic sha256 key and mime extension`() {
        val mp3 = sampleAsset(mimeType = "audio/mpeg")
        val ogg = sampleAsset(mimeType = "audio/ogg")
        val mp3Name = PomodoroMusicCacheRules.fileName(mp3)
        val oggName = PomodoroMusicCacheRules.fileName(ogg)

        assertTrue(mp3Name.endsWith(".mp3"))
        assertTrue(oggName.endsWith(".ogg"))
        assertTrue(PomodoroMusicCacheRules.isValidCachedFileName(mp3Name))
        assertTrue(PomodoroMusicCacheRules.isValidCachedFileName(oggName))
        assertEquals(mp3Name, PomodoroMusicCacheRules.fileName(mp3))
        assertNotEquals(mp3Name, PomodoroMusicCacheRules.fileName(mp3.copy(version = "2")))
    }

    @Test
    fun `resolveCachedFile rejects invalid or path-traversal names`() {
        val dir = tempFolder.newFolder("cache")
        assertFalse(PomodoroMusicCacheRules.isValidCachedFileName("../evil.mp3"))
        assertFalse(PomodoroMusicCacheRules.isValidCachedFileName("short.mp3"))
        assertFalse(PomodoroMusicCacheRules.isValidCachedFileName("${"a".repeat(64)}.wav"))
        assertNull(PomodoroMusicCacheRules.resolveCachedFile(dir, "../evil.mp3"))
        assertNull(PomodoroMusicCacheRules.resolveCachedFile(dir, "${"a".repeat(64)}.mp3"))

        val validName = "${"b".repeat(64)}.mp3"
        File(dir, validName).writeBytes(byteArrayOf(1, 2, 3))
        assertNotNull(PomodoroMusicCacheRules.resolveCachedFile(dir, validName))
    }

    @Test
    fun `isValidCachedFile checks size and sha256`() {
        val dir = tempFolder.newFolder("verify")
        val content = "valid-mp3-payload".toByteArray()
        val asset = sampleAsset(bytes = content)
        val file = File(dir, PomodoroMusicCacheRules.fileName(asset))

        file.writeBytes(content)
        assertTrue(PomodoroMusicCacheRules.isValidCachedFile(file, asset))

        file.writeBytes("tampered-payload!".toByteArray())
        assertFalse(PomodoroMusicCacheRules.isValidCachedFile(file, asset))

        file.writeBytes("short".toByteArray())
        assertFalse(PomodoroMusicCacheRules.isValidCachedFile(file, asset))
    }

    @Test
    fun `cleanUnreferenced deletes only unreferenced files older than 24 hours`() {
        val dir = tempFolder.newFolder("cleanup")
        val now = 1_700_000_000_000L
        val oldReferenced = File(dir, "${"a".repeat(64)}.mp3").apply {
            writeText("keep-referenced")
            setLastModified(now - PomodoroMusicCacheRules.RETENTION_MILLIS - 10_000L)
        }
        val oldUnreferenced = File(dir, "${"b".repeat(64)}.mp3").apply {
            writeText("delete-old")
            setLastModified(now - PomodoroMusicCacheRules.RETENTION_MILLIS - 10_000L)
        }
        val recentUnreferenced = File(dir, "${"c".repeat(64)}.ogg").apply {
            writeText("keep-recent")
            setLastModified(now - 60_000L)
        }

        PomodoroMusicCacheRules.cleanUnreferenced(
            directory = dir,
            referenced = setOf(oldReferenced.name),
            nowMillis = now
        )

        assertTrue(oldReferenced.exists())
        assertFalse(oldUnreferenced.exists())
        assertTrue(recentUnreferenced.exists())
    }
}
