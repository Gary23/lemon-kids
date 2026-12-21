package com.lemonkids.shared.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChildPomodoroSettingsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun nullAlertMusicMapsToSystemDefault() {
        val row = ChildPomodoroSettingsRow(
            childId = "child-1",
            familyId = "fam-1",
            alertMusicId = null
        )
        val domain = row.toDomain()
        assertTrue(domain.isSystemDefault)
        assertNull(domain.alertMusicId)
        assertNull(domain.musicAsset)
    }

    @Test
    fun operatedMusicRowBuildsUsableAssetWithOperatedBucket() {
        val payload = """
            {
              "child_id": "child-1",
              "family_id": "fam-1",
              "alert_music_id": "forest_morning",
              "music_name": "森林清晨",
              "music_version": "1",
              "object_path": "published/forest_morning/1/background.mp3",
              "mime_type": "audio/mpeg",
              "size_bytes": 102400,
              "sha256": "${"a".repeat(64)}",
              "duration_ms": 45000,
              "storage_bucket": "alarm-background-music",
              "updated_at": "2026-12-21T12:00:00Z"
            }
        """.trimIndent()
        val domain = json.decodeFromString<ChildPomodoroSettingsRow>(payload).toDomain()
        assertFalse(domain.isSystemDefault)
        assertEquals("forest_morning", domain.alertMusicId)
        assertNotNull(domain.musicAsset)
        assertEquals(AlarmBackgroundMusicStorage.OPERATED_BUCKET, domain.musicAsset?.storageBucket)
        assertTrue(domain.musicAsset?.isUsable() == true)
    }

    @Test
    fun familyMusicRowBuildsUsableAssetWithFamilyBucket() {
        val fid = "12345678-1234-1234-1234-1234567890ab"
        val mid = "family_${"0".repeat(32)}"
        val row = ChildPomodoroSettingsRow(
            childId = "child-1",
            familyId = fid,
            alertMusicId = mid,
            musicName = "妈妈录音",
            musicVersion = "1",
            objectPath = "custom/$fid/$mid/v1/background.ogg",
            mimeType = "audio/ogg",
            sizeBytes = 204800,
            sha256 = "b".repeat(64),
            durationMs = 60000,
            storageBucket = AlarmBackgroundMusicStorage.FAMILY_BUCKET
        )
        val domain = row.toDomain()
        assertEquals(mid, domain.alertMusicId)
        assertNotNull(domain.musicAsset)
        assertEquals(AlarmBackgroundMusicStorage.FAMILY_BUCKET, domain.musicAsset?.storageBucket)
        assertTrue(domain.musicAsset?.isUsable() == true)
    }

    @Test
    fun incompleteOrInvalidMetadataLeavesMusicAssetNullButPreservesId() {
        val row = ChildPomodoroSettingsRow(
            childId = "child-1",
            familyId = "fam-1",
            alertMusicId = "deleted_music",
            musicName = "已删除曲目",
            objectPath = "invalid/path.wav",
            mimeType = "audio/wav",
            sizeBytes = 100,
            sha256 = "short",
            durationMs = 1000,
            storageBucket = AlarmBackgroundMusicStorage.OPERATED_BUCKET
        )
        val domain = row.toDomain()
        assertFalse(domain.isSystemDefault)
        assertEquals("deleted_music", domain.alertMusicId)
        assertNull(domain.musicAsset)
    }
}
