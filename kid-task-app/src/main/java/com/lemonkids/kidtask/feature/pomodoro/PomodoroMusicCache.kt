package com.lemonkids.kidtask.feature.pomodoro

import android.content.Context
import com.lemonkids.shared.model.AlarmBackgroundMusicAsset
import com.lemonkids.shared.repository.AlarmBackgroundMusicRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 番茄钟提醒音乐本地安全缓存。
 *
 * 在同步阶段将家长设定的音频安全下载并校验后存入应用私有目录；
 * 响铃瞬间直接从 [cachedFile] 读取本地已校验文件，不依赖实时网络。
 */
@Singleton
class PomodoroMusicCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val musicRepository: AlarmBackgroundMusicRepository
) {
    suspend fun ensureCached(asset: AlarmBackgroundMusicAsset): Result<File> = withContext(Dispatchers.IO) {
        try {
            require(asset.isUsable()) { "曲目元数据不符合客户端限制" }
            val dir = directory()
            val target = File(dir, PomodoroMusicCacheRules.fileName(asset))
            if (PomodoroMusicCacheRules.isValidCachedFile(target, asset)) {
                return@withContext Result.success(target)
            }
            val signedUrl = musicRepository.createDownloadUrl(asset).getOrThrow()
            val temporary = File(dir, ".${target.name}.${System.nanoTime()}.part")
            try {
                val connection = (URL(signedUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MILLIS
                    readTimeout = READ_TIMEOUT_MILLIS
                    instanceFollowRedirects = false
                }
                connection.connect()
                check(connection.responseCode in 200..299) { "下载响应 ${connection.responseCode}" }
                val actualMime = connection.contentType?.substringBefore(';')?.trim()?.lowercase()
                check(actualMime == asset.mimeType) { "MIME 不匹配：$actualMime" }
                check(connection.contentLengthLong in -1..asset.sizeBytes) { "文件大小超过声明值" }
                connection.inputStream.use { input ->
                    FileOutputStream(temporary).use { output ->
                        val bytes = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            val read = input.read(bytes)
                            if (read < 0) break
                            total += read
                            check(total <= asset.sizeBytes) { "文件大小超过声明值" }
                            output.write(bytes, 0, read)
                        }
                    }
                }
                check(temporary.length() == asset.sizeBytes) { "文件大小不匹配" }
                check(PomodoroMusicCacheRules.sha256(temporary) == asset.sha256.lowercase()) { "SHA-256 不匹配" }
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
                Result.success(target)
            } finally {
                temporary.delete()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    fun cachedFile(fileName: String): File? =
        PomodoroMusicCacheRules.resolveCachedFile(directory(), fileName)

    /** 只清理未被当前任何偏好引用、且超过 24 小时的旧缓存文件。 */
    suspend fun cleanUnreferenced(referenced: Set<String>) = withContext(Dispatchers.IO) {
        PomodoroMusicCacheRules.cleanUnreferenced(directory(), referenced)
    }

    private fun directory(): File = File(context.filesDir, DIRECTORY).also { it.mkdirs() }

    companion object {
        private const val DIRECTORY = "pomodoro-alert-music"
        private const val CONNECT_TIMEOUT_MILLIS = 15_000
        private const val READ_TIMEOUT_MILLIS = 30_000
    }
}

/** 音乐缓存的纯文件/哈希/清理规则，便于 JVM 单元测试覆盖。 */
internal object PomodoroMusicCacheRules {
    const val RETENTION_MILLIS = 24 * 60 * 60 * 1000L
    private val FILE_NAME_REGEX = Regex("[a-f0-9]{64}\\.(ogg|mp3)")

    fun fileName(asset: AlarmBackgroundMusicAsset): String {
        val key = "${asset.id}:${asset.version}:${asset.sha256}".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(key)
            .joinToString("") { "%02x".format(it) }
        val ext = if (asset.mimeType == "audio/ogg") "ogg" else "mp3"
        return "$digest.$ext"
    }

    fun isValidCachedFileName(fileName: String): Boolean = fileName.matches(FILE_NAME_REGEX)

    fun resolveCachedFile(directory: File, fileName: String): File? =
        fileName.takeIf { isValidCachedFileName(it) }
            ?.let { File(directory, it) }
            ?.takeIf { it.isFile }

    fun isValidCachedFile(file: File, asset: AlarmBackgroundMusicAsset): Boolean =
        file.isFile && file.length() == asset.sizeBytes && sha256(file) == asset.sha256.lowercase()

    fun sha256(file: File): String = MessageDigest.getInstance("SHA-256").run {
        file.inputStream().use { input ->
            val bytes = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(bytes)
                if (read < 0) break
                update(bytes, 0, read)
            }
        }
        digest().joinToString("") { "%02x".format(it) }
    }

    fun cleanUnreferenced(
        directory: File,
        referenced: Set<String>,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val cutoff = nowMillis - RETENTION_MILLIS
        directory.listFiles()
            ?.filter { it.isFile && it.name !in referenced && it.lastModified() < cutoff }
            ?.forEach { it.delete() }
    }
}
