package com.lemonkids.kidtask.feature.pomodoro

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PomodoroAlertMusicPolicyTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `missing or empty custom file falls back to system default`() {
        assertFalse(PomodoroAlertAudioPolicy.isPlayableCustomFile(null))
        val missing = File(tempFolder.root, "missing.mp3")
        assertFalse(PomodoroAlertAudioPolicy.isPlayableCustomFile(missing))
        val empty = tempFolder.newFile("empty.mp3")
        assertFalse(PomodoroAlertAudioPolicy.isPlayableCustomFile(empty))
        val dir = tempFolder.newFolder("dir")
        assertFalse(PomodoroAlertAudioPolicy.isPlayableCustomFile(dir))

        assertEquals(
            PomodoroAlertAudioPolicy.SoundSource.SYSTEM_DEFAULT,
            PomodoroAlertAudioPolicy.selectSoundSource(missing) { true }
        )
        assertEquals(
            PomodoroAlertAudioPolicy.SoundSource.SYSTEM_DEFAULT,
            PomodoroAlertAudioPolicy.selectSoundSource(empty) { true }
        )
    }

    @Test
    fun `valid custom file uses custom source and falls back when playback fails`() {
        val valid = tempFolder.newFile("valid.mp3").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        assertTrue(PomodoroAlertAudioPolicy.isPlayableCustomFile(valid))

        assertEquals(
            PomodoroAlertAudioPolicy.SoundSource.CUSTOM_FILE,
            PomodoroAlertAudioPolicy.selectSoundSource(valid) { true }
        )
        assertEquals(
            PomodoroAlertAudioPolicy.SoundSource.SYSTEM_DEFAULT,
            PomodoroAlertAudioPolicy.selectSoundSource(valid) { false }
        )
    }

    @Test
    fun `PomodoroStoredData persists alertMusicPref and stays backward compatible`() {
        val pref = PomodoroAlertMusicPref(
            musicId = "family_123",
            musicName = "森林晨曲",
            cachedFileName = "${"f".repeat(64)}.mp3"
        )
        val stored = PomodoroStoredData(alertMusicPref = pref)
        val encoded = json.encodeToString(PomodoroStoredData.serializer(), stored)
        val decoded = json.decodeFromString<PomodoroStoredData>(encoded)
        assertEquals(pref, decoded.alertMusicPref)

        val legacyJson = """{"settings":{"focusMinutes":25,"breakMinutes":5}}"""
        val legacyDecoded = json.decodeFromString<PomodoroStoredData>(legacyJson)
        assertNull(legacyDecoded.alertMusicPref)
    }

    @Test
    fun `PomodoroUiState defaults to system default alert music`() {
        val state = PomodoroUiState()
        assertNull(state.alertMusicName)
        assertFalse(state.alertMusicCacheReady)
    }
}
