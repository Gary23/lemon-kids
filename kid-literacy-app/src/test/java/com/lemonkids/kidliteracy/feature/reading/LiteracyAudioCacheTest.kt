package com.lemonkids.kidliteracy.feature.reading

import com.lemonkids.kidliteracy.feature.home.pendingPracticeTargets
import com.lemonkids.kidliteracy.feature.home.recognizedPracticeTargets
import com.lemonkids.kidliteracy.toLiteracyCard
import com.lemonkids.shared.model.ChildLiteracyCharacter
import com.lemonkids.shared.model.LiteracyExample
import com.lemonkids.shared.model.RecognizedCharacter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
                "qwen-v3|${LiteracyAudioCache.DEFAULT_VOICE_ID}|character|0.9|山",
                cache.cacheKeyFor("character", " 山 ")
            )
            assertEquals(
                "qwen-v3|${LiteracyAudioCache.DEFAULT_VOICE_ID}|character|0.9|朴素的朴",
                cache.cacheKeyFor("character", "朴素的朴")
            )
            assertNotEquals(
                cache.cacheKeyFor("character", "朴素的朴"),
                cache.cacheKeyFor("character", "简朴的朴")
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

    @Test
    fun characterPointReadTextUsesFirstValidWordAndFallsBackToCharacter() {
        assertEquals(
            "朴素的朴",
            buildCharacterPointReadText("朴", listOf(LiteracyExample("朴素"), LiteracyExample("简朴")))
        )
        assertEquals(
            "山水的山",
            buildCharacterPointReadText("山", listOf(LiteracyExample("  "), LiteracyExample("123"), LiteracyExample("山水，山峰")))
        )
        assertNull(buildCharacterPointReadText("朴", emptyList()))
        assertNull(buildCharacterPointReadText("朴", listOf(LiteracyExample("  "), LiteracyExample("abc"))))

        val targetWithContext = ReadingTarget(
            literacyCharacterId = "id-1",
            targetType = "character",
            displayText = "朴",
            pointReadText = buildCharacterPointReadText("朴", listOf(LiteracyExample("朴素")))
        )
        assertEquals("朴", targetWithContext.displayText)
        assertEquals("朴素的朴", targetWithContext.pointReadSpokenText())

        val targetWithoutContext = ReadingTarget(
            literacyCharacterId = "id-2",
            targetType = "character",
            displayText = "朴",
            pointReadText = buildCharacterPointReadText("朴", emptyList())
        )
        assertEquals("朴", targetWithoutContext.pointReadSpokenText())
    }

    @Test
    fun cardAndPracticeTargetsPopulatePointReadTextAndInvalidateCacheOnFirstWordChange() {
        val tempDir = Files.createTempDirectory("literacy-tts-word-change").toFile()
        try {
            val cache = LiteracyAudioCache(tempDir)
            val pendingChar = ChildLiteracyCharacter(
                id = "char-1",
                childId = "child-1",
                character = "朴",
                words = listOf(LiteracyExample("朴素"), LiteracyExample("简朴"))
            )
            val pendingCardTarget = pendingChar.toLiteracyCard(emptyMap(), completed = false).character.target
            val pendingPracticeTarget = pendingChar.pendingPracticeTargets().first()
            assertEquals("朴素的朴", pendingCardTarget.pointReadSpokenText())
            assertEquals("朴素的朴", pendingPracticeTarget.pointReadSpokenText())

            val updatedPendingChar = pendingChar.copy(words = listOf(LiteracyExample("简朴")))
            val updatedCardTarget = updatedPendingChar.toLiteracyCard(emptyMap(), completed = false).character.target
            assertEquals("简朴的朴", updatedCardTarget.pointReadSpokenText())
            assertNotEquals(
                cache.cacheKeyFor("character", pendingCardTarget.pointReadSpokenText()),
                cache.cacheKeyFor("character", updatedCardTarget.pointReadSpokenText())
            )

            val recognizedChar = RecognizedCharacter(
                id = "rec-1",
                childId = "child-1",
                character = "长",
                words = listOf(LiteracyExample("长大"))
            )
            val recognizedCardTarget = recognizedChar.toLiteracyCard(emptyMap(), characterRequiredReadings = 2).character.target
            val recognizedPracticeTarget = recognizedChar.recognizedPracticeTargets(characterRequiredReadings = 2).first()
            assertEquals("长大的长", recognizedCardTarget.pointReadSpokenText())
            assertEquals("长大的长", recognizedPracticeTarget.pointReadSpokenText())

            val recognizedNoWord = recognizedChar.copy(words = emptyList())
            assertEquals("长", recognizedNoWord.toLiteracyCard(emptyMap(), 2).character.target.pointReadSpokenText())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
