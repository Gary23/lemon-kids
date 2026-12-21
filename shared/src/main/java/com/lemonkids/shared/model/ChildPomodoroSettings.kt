package com.lemonkids.shared.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 孩子级番茄钟提醒音乐配置领域模型。
 * [alertMusicId] 为 null 时表示使用系统默认铃声；非空且服务端元信息完整时组装 [musicAsset]。
 */
data class ChildPomodoroSettings(
    val childId: String = "",
    val familyId: String = "",
    val alertMusicId: String? = null,
    val musicAsset: AlarmBackgroundMusicAsset? = null,
    val updatedAt: String? = null
) {
    val isSystemDefault: Boolean get() = alertMusicId.isNullOrBlank()
}

/** 对应 RPC `get_child_pomodoro_settings` 与 `set_child_pomodoro_alert_music` 的扁平返回行。 */
@Serializable
data class ChildPomodoroSettingsRow(
    @SerialName("child_id") val childId: String = "",
    @SerialName("family_id") val familyId: String = "",
    @SerialName("alert_music_id") val alertMusicId: String? = null,
    @SerialName("music_name") val musicName: String? = null,
    @SerialName("music_version") val musicVersion: String? = null,
    @SerialName("object_path") val objectPath: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("size_bytes") val sizeBytes: Long? = null,
    @SerialName("sha256") val sha256: String? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
    @SerialName("storage_bucket") val storageBucket: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null
) {
    fun toDomain(): ChildPomodoroSettings {
        val cleanMusicId = alertMusicId?.trim()?.takeIf { it.isNotEmpty() }
        val asset = if (
            cleanMusicId != null &&
            !musicName.isNullOrBlank() &&
            !musicVersion.isNullOrBlank() &&
            !objectPath.isNullOrBlank() &&
            !mimeType.isNullOrBlank() &&
            sizeBytes != null &&
            !sha256.isNullOrBlank() &&
            durationMs != null &&
            !storageBucket.isNullOrBlank()
        ) {
            AlarmBackgroundMusicAsset(
                id = cleanMusicId,
                name = musicName,
                version = musicVersion,
                objectPath = objectPath,
                mimeType = mimeType,
                sizeBytes = sizeBytes,
                sha256 = sha256,
                durationMs = durationMs,
                storageBucket = storageBucket
            ).takeIf { it.isUsable() }
        } else {
            null
        }
        return ChildPomodoroSettings(
            childId = childId,
            familyId = familyId,
            alertMusicId = cleanMusicId,
            musicAsset = asset,
            updatedAt = updatedAt
        )
    }
}
