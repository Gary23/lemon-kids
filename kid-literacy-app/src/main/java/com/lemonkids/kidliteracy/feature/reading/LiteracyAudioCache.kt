package com.lemonkids.kidliteracy.feature.reading

import java.io.File
import java.security.MessageDigest

/**
 * 认字点读本地文件 LRU 缓存。
 *
 * 使用稳定内容键（版本 + 音色 + 类型 + 语速 + 文本）做 SHA-256 文件名映射，
 * 命中后可离线秒播，不依赖百炼临时 OSS URL 有效期，也无需服务端存储与清理。
 */
class LiteracyAudioCache(
    private val cacheDir: File,
    private val maxBytes: Long = MAX_CACHE_BYTES
) {
    private val lock = Any()

    fun cacheKeyFor(
        targetType: String,
        spokenText: String,
        voiceId: String = DEFAULT_VOICE_ID
    ): String {
        val version = cacheVersionForTargetType(targetType)
        val rate = rateForTargetType(targetType)
        return "$version|$voiceId|$targetType|$rate|${spokenText.trim()}"
    }

    fun cachedFile(cacheKey: String): File? = synchronized(lock) {
        val file = fileForKey(cacheKey)
        if (!file.exists() || file.length() <= 0L) return null
        file.setLastModified(System.currentTimeMillis())
        file
    }

    fun cachedFileForTarget(
        targetType: String,
        spokenText: String,
        voiceId: String = DEFAULT_VOICE_ID
    ): File? = cachedFile(cacheKeyFor(targetType, spokenText, voiceId))

    fun put(cacheKey: String, mp3Bytes: ByteArray): File = synchronized(lock) {
        require(isValidMp3(mp3Bytes)) { "无效的 MP3 音频数据" }
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val targetFile = fileForKey(cacheKey)
        val tempFile = File(cacheDir, "${targetFile.name}.${System.nanoTime()}.tmp")
        try {
            tempFile.writeBytes(mp3Bytes)
            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            targetFile.setLastModified(System.currentTimeMillis())
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
        evictIfNeeded()
        targetFile
    }

    private fun fileForKey(cacheKey: String): File = File(cacheDir, "${sha256Hex(cacheKey)}.mp3")

    private fun evictIfNeeded() {
        val files = cacheDir.listFiles { file ->
            file.isFile && file.name.endsWith(".mp3")
        }?.toMutableList() ?: return
        var totalBytes = files.sumOf { it.length() }
        if (totalBytes <= maxBytes) return

        files.sortBy { it.lastModified() }
        for (file in files) {
            if (totalBytes <= maxBytes) break
            val size = file.length()
            if (file.delete()) {
                totalBytes -= size
            }
        }
    }

    companion object {
        const val CACHE_VERSION = "qwen-v1"
        const val CHARACTER_CACHE_VERSION = "qwen-v3"
        const val DEFAULT_VOICE_ID = "qwen-audio-3.1-tts-flash-judy-2c05466a07e24e1987236c60625d3e20"
        const val MAX_CACHE_BYTES = 20L * 1024L * 1024L

        fun cacheVersionForTargetType(targetType: String): String =
            if (targetType == "character") CHARACTER_CACHE_VERSION else CACHE_VERSION

        fun rateForTargetType(targetType: String): Double = when (targetType) {
            "character" -> 0.9
            "word" -> 0.85
            "sentence" -> 0.9
            else -> 0.9
        }

        fun isValidMp3(bytes: ByteArray): Boolean {
            if (bytes.size < 4) return false
            val hasId3 = bytes[0] == 'I'.code.toByte() &&
                bytes[1] == 'D'.code.toByte() &&
                bytes[2] == '3'.code.toByte()
            val hasFrameSync = (bytes[0].toInt() and 0xff) == 0xff &&
                (bytes[1].toInt() and 0xe0) == 0xe0
            return hasId3 || hasFrameSync
        }

        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString(separator = "") { "%02x".format(it) }
        }
    }
}
