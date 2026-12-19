package com.lemonkids.kidtask.util

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

/**
 * 任务 MP3 播放器（基于 Media3 ExoPlayer）。
 *
 * 所有 ExoPlayer 操作均收口到主线程执行，并通过 token 回调防止过期播放状态污染当前任务。
 */
class TaskAudioPlayer(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var activeToken: Long = 0L
    private var activeOnComplete: (() -> Unit)? = null
    private var activeOnError: ((Throwable) -> Unit)? = null

    fun playFile(
        file: File,
        token: Long,
        onComplete: () -> Unit,
        onError: (Throwable) -> Unit
    ) {
        runOnMain {
            val exo = ensurePlayer()
            activeToken = token
            activeOnComplete = onComplete
            activeOnError = onError
            exo.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            exo.prepare()
            exo.play()
        }
    }

    fun stop() {
        runOnMain {
            activeToken = 0L
            activeOnComplete = null
            activeOnError = null
            player?.stop()
            player?.clearMediaItems()
        }
    }

    fun release() {
        runOnMain {
            activeToken = 0L
            activeOnComplete = null
            activeOnError = null
            player?.release()
            player = null
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        return ExoPlayer.Builder(appContext)
            .build()
            .apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                        .build(),
                    true
                )
                setHandleAudioBecomingNoisy(true)
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_ENDED && activeToken != 0L) {
                            val cb = activeOnComplete
                            activeToken = 0L
                            activeOnComplete = null
                            activeOnError = null
                            cb?.invoke()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (activeToken != 0L) {
                            Log.w(TAG, "任务 MP3 播放失败，准备回退系统 TTS", error)
                            val cb = activeOnError
                            activeToken = 0L
                            activeOnComplete = null
                            activeOnError = null
                            stop()
                            clearMediaItems()
                            cb?.invoke(error)
                        }
                    }
                })
            }.also { player = it }
    }

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }

    private companion object {
        const val TAG = "TaskAudioPlayer"
    }
}
