package com.lemonkids.parent.feature.alarm

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.lemonkids.shared.model.AlarmBackgroundMusicAsset
import com.lemonkids.shared.model.FamilyAlarmMusicUpload
import io.github.jan.supabase.exceptions.RestException
import java.io.ByteArrayOutputStream

internal val SUPPORTED_FAMILY_MUSIC_MIME_TYPES = arrayOf("audio/mpeg", "audio/ogg")

/**
 * 读取并校验家长选择的家庭音频文件（MP3 / OGG、≤ 5 MB、30～90 秒）。
 * 文件选择页可能给出未知长度的流，因此读取时硬性截断，避免超大文件占满家长端内存。
 */
internal fun readFamilyAlarmMusic(context: Context, uri: Uri): FamilyAlarmMusicUpload {
    val mimeType = context.contentResolver.getType(uri)?.lowercase()
        ?: throw IllegalArgumentException("无法识别音频格式")
    require(mimeType in SUPPORTED_FAMILY_MUSIC_MIME_TYPES) { "仅支持 MP3 或 OGG 音频" }
    val maxBytes = AlarmBackgroundMusicAsset.MAX_SIZE_BYTES.toInt()
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        ByteArrayOutputStream().use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                require(output.size() <= maxBytes) { "音频文件不能超过 5 MB" }
            }
            output.toByteArray()
        }
    } ?: throw IllegalArgumentException("无法读取音频文件")
    val duration = MediaMetadataRetriever().run {
        try {
            setDataSource(context, uri)
            extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: throw IllegalArgumentException("无法读取音频时长")
        } finally {
            release()
        }
    }
    require(duration in 30_000..90_000) { "音频时长需为 30 至 90 秒" }
    val rawName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.trim().orEmpty()
    return FamilyAlarmMusicUpload(rawName.ifBlank { "我的背景音乐" }.take(80), mimeType, bytes, duration)
}

/**
 * 将家庭音乐上传异常映射为安全的用户提示。
 * Storage SDK 的原始异常会附带 URL 与请求头，其中可能包含 access token，不能透传到 UI。
 */
internal fun musicUploadFailureMessage(
    error: Throwable,
    logTag: String = DEFAULT_MUSIC_UPLOAD_LOG_TAG
): String {
    val restError = error.findRestException()
    // 仅记下状态码与服务端错误码，便于通过 adb 定位；绝不写入 SDK 的 message，
    // 因为其中包含请求 URL 和 Authorization 请求头。
    Log.w(
        logTag,
        "家庭音乐上传失败：type=${error::class.simpleName}, " +
            "httpStatus=${restError?.statusCode ?: "none"}, serverError=${restError?.error ?: "none"}"
    )
    val message = restError?.let { "${it.error} ${it.description.orEmpty()}" }.orEmpty()
    return when {
        message.startsWith("家庭信息无效") ||
            message.startsWith("请填写音乐名称") ||
            message.startsWith("仅支持 MP3 或 OGG") ||
            message.startsWith("音频文件不能超过") ||
            message.startsWith("音频时长需为") -> message
        restError?.statusCode == 401 -> "登录已过期，请退出后重新登录再上传"
        restError?.statusCode == 403 || message.contains("row-level security", ignoreCase = true) ->
            "服务器未授予家庭音乐上传权限，请执行最新的 Storage 权限修复 SQL 后重试"
        restError?.statusCode == 413 -> "音频文件不能超过 5 MB"
        restError?.statusCode == 415 -> "音频格式不受服务器支持，请选择 MP3 或 OGG"
        restError?.statusCode == 400 -> "服务器拒绝了该音乐信息，请检查 SQL 是否已完整执行"
        else -> "上传服务暂时不可用，请检查网络后重试"
    }
}

/** 异常可能被协程或 SDK 包装，最多沿原因链检查六层。 */
private fun Throwable.findRestException(): RestException? {
    var current: Throwable? = this
    repeat(6) {
        if (current is RestException) return current
        current = current?.cause
    }
    return null
}

private const val DEFAULT_MUSIC_UPLOAD_LOG_TAG = "FamilyMusicUpload"
