package com.lemonkids.kidliteracy.feature.reading

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LiteracyAudioCacheTest {
    @Test
    fun cacheKeyIncludesTargetTypeRateAndVoice() {
        val tempDir = Files.createTempDirectory("literacy-tts-key").toFile()
        try {
            val cache = LiteracyAudioCache(tempDir)
            assertEquals(
                "qwen-v2|${LiteracyAudioCache.DEFAULT_VOICE_ID}|character|0.9|山",
                cache.cacheKeyFor("character", " 山 ")
            )
            assertEquals(
                "qwen-v1|${LiteracyAudioCache.DEFAULT_VOICE_ID}|word|0.85|发现",
                cache.cacheKeyFor("word", "发现")
            )
            assertEquals(
                "qwen-v1|${LiteracyAudioCache.DEFAULT_VOICE_ID}|sentence|0.9|院子里有一棵大树。",
                cache.cacheKeyFor("sentence", "院子里有一棵大树。")
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun putStoresValidMp3AndHitsLocalFile() {
        val tempDir = Files.createTempDirectory("literacy-tts-hit").toFile()
        try {
            val cache = LiteracyAudioCache(tempDir)
            val key = cache.cacheKeyFor("word", "发现")
            assertNull(cache.cachedFile(key))

            val mp3 = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x11)
            cache.put(key, mp3)

            val hit = cache.cachedFileForTarget("word", "发现")
            assertNotNull(hit)
            assertArrayEquals(mp3, hit!!.readBytes())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun putRejectsNonMp3Payload() {
        val tempDir = Files.createTempDirectory("literacy-tts-invalid").toFile()
        try {
            val cache = LiteracyAudioCache(tempDir)
            val key = cache.cacheKeyFor("character", "山")
            assertThrows(IllegalArgumentException::class.java) {
                cache.put(key, "<html>bad</html>".toByteArray())
            }
            assertNull(cache.cachedFile(key))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun putEvictsOldestFilesBeyondMaxBytes() {
        val tempDir = Files.createTempDirectory("literacy-tts-lru").toFile()
        try {
            val cache = LiteracyAudioCache(tempDir, maxBytes = 12L)
            val mp3A = byteArrayOf(0x49, 0x44, 0x33, 0x01, 0x02, 0x03) // 6 bytes
            val mp3B = byteArrayOf(0x49, 0x44, 0x33, 0x04, 0x05, 0x06) // 6 bytes
            val mp3C = byteArrayOf(0x49, 0x44, 0x33, 0x07, 0x08, 0x09) // 6 bytes

            val keyA = cache.cacheKeyFor("character", "山")
            val keyB = cache.cacheKeyFor("character", "水")
            val keyC = cache.cacheKeyFor("character", "火")

            val fileA = cache.put(keyA, mp3A)
            fileA.setLastModified(1_000L)
            val fileB = cache.put(keyB, mp3B)
            fileB.setLastModified(2_000L)
            // Touch A so B becomes least recently used.
            fileA.setLastModified(3_000L)

            cache.put(keyC, mp3C)

            assertNotNull(File(tempDir, fileA.name).takeIf { it.exists() })
            assertNull(cache.cachedFile(keyB))
            assertNotNull(cache.cachedFile(keyC))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
