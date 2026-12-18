package com.lemonkids.kidliteracy.feature.reading

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * 认字教学音频播放器。
 *
 * 优先播放 Pad 本地文件缓存中的百炼合成 MP3；本地未命中或播放失败时回调系统 TTS 兜底。
 * 通过递增 playToken 使被新点读、切题或关闭弹层打断的异步请求自动失效，防止串音。
 */
class LiteracyAudioPlayer(context: Context) {
    private val appContext = context.applicationContext
    val cache = LiteracyAudioCache(File(appContext.cacheDir, "literacy-audio-mp3"))
    private val playToken = AtomicLong(0L)
    private var fallback: (() -> Unit)? = null
    private var activeLabel: String? = null

    init {
        // 清理旧版 Media3 SimpleCache 遗留目录，不留废弃缓存文件。
        runCatching {
            val legacyDir = File(appContext.cacheDir, "literacy-audio")
            if (legacyDir.exists()) legacyDir.deleteRecursively()
        }
    }

    private val player = ExoPlayer.Builder(appContext)
        .build()
        .apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    // Media3 仅对媒体/游戏用途自动管理焦点；内容类型仍保持语音。
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true
            )
            setHandleAudioBecomingNoisy(true)
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    Log.d(TAG, "播放状态=${playbackStateName(playbackState)}，item=${activeLabel.orEmpty()}")
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    val currentFallback = fallback ?: return
                    Log.w(TAG, "点读 MP3 播放失败，回退系统 TTS", error)
                    fallback = null
                    activeLabel = null
                    stop()
                    clearMediaItems()
                    currentFallback()
                }
            })
        }

    /** 开始一次新的点读请求并作废上一次未完成的异步拉取。 */
    fun beginRequest(): Long {
        fallback = null
        activeLabel = null
        return playToken.incrementAndGet()
    }

    fun isCurrentToken(token: Long): Boolean = playToken.get() == token

    fun cachedFile(targetType: String, spokenText: String): File? =
        cache.cachedFileForTarget(targetType, spokenText)

    /** 播放本地缓存 MP3；若期间已有新请求或主动停止，则直接丢弃。 */
    fun playFile(file: File, expectedToken: Long, label: String, onFallback: () -> Unit) {
        if (!isCurrentToken(expectedToken)) return
        // 连续长按时不先调 player.stop()，避免音频焦点短暂释放再抢占失败。
        Log.d(TAG, "播放本地缓存 MP3，item=$label")
        fallback = onFallback
        activeLabel = label
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.prepare()
        player.play()
    }

    /** 写入本地缓存后立即播放；写入失败且仍为当前代次时回退系统 TTS。 */
    fun saveAndPlay(
        cacheKey: String,
        mp3Bytes: ByteArray,
        expectedToken: Long,
        label: String,
        onFallback: () -> Unit
    ) {
        if (!isCurrentToken(expectedToken)) return
        val file = runCatching { cache.put(cacheKey, mp3Bytes) }.getOrElse { error ->
            Log.w(TAG, "写入点读音频缓存失败，回退系统 TTS", error)
            if (isCurrentToken(expectedToken)) onFallback()
            return
        }
        playFile(file, expectedToken, label, onFallback)
    }

    fun stop() {
        // 主动停止（关闭弹窗/开始录音/切题）作废在途任务且不触发 TTS 兜底。
        playToken.incrementAndGet()
        fallback = null
        activeLabel = null
        player.stop()
        player.clearMediaItems()
    }

    fun release() {
        playToken.incrementAndGet()
        fallback = null
        activeLabel = null
        player.release()
    }

    private companion object {
        const val TAG = "LiteracyAudio"

        fun playbackStateName(state: Int): String = when (state) {
            Player.STATE_IDLE -> "idle"
            Player.STATE_BUFFERING -> "buffering"
            Player.STATE_READY -> "ready"
            Player.STATE_ENDED -> "ended"
            else -> "unknown($state)"
        }
    }
}
