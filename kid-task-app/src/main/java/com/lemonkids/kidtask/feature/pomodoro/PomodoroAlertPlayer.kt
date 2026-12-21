package com.lemonkids.kidtask.feature.pomodoro

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 番茄到点提醒：循环铃声 + 循环震动。
 *
 * 两个通道由同一个 [stop] 精确释放，重复调用不会叠加播放；设备静音、勿扰或没有
 * 振动硬件时只记录能力受限，不冒充已经成功提醒。
 */
@Singleton
class PomodoroAlertPlayer @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var ringing = false

    @Volatile
    private var customAudioFile: File? = null

    val isRinging: Boolean get() = ringing

    fun setCustomAudioFile(file: File?) {
        customAudioFile = file
    }

    @Synchronized
    fun start() {
        if (ringing) return
        ringing = true
        startSound()
        startVibration()
    }

    @Synchronized
    fun stop() {
        ringing = false
        stopSound()
        stopVibration()
    }

    private fun startSound() {
        stopSound()
        val customFile = customAudioFile
        if (PomodoroAlertAudioPolicy.isPlayableCustomFile(customFile) && customFile != null) {
            val customPlayer = tryStartCustomSound(customFile)
            if (customPlayer != null) {
                player = customPlayer
                return
            }
            stopSound()
        }
        startDefaultSound()
    }

    private fun tryStartCustomSound(file: File): MediaPlayer? {
        var media: MediaPlayer? = null
        return try {
            MediaPlayer().apply {
                media = this
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(file.absolutePath)
                isLooping = true
                prepare()
                start()
            }
        } catch (error: Exception) {
            Log.w(TAG, "无法播放自定义番茄提醒音乐，回退系统默认铃声", error)
            media?.let { runCatching { it.release() } }
            null
        }
    }

    private fun startDefaultSound() {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: return
        var media: MediaPlayer? = null
        player = runCatching {
            MediaPlayer().apply {
                media = this
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
        }.onFailure {
            Log.w(TAG, "无法播放番茄提醒铃声", it)
            media?.let { m -> runCatching { m.release() } }
        }.getOrNull()
    }

    private fun stopSound() {
        player?.let { media ->
            runCatching { if (media.isPlaying) media.stop() }
            runCatching { media.release() }
        }
        player = null
    }

    private fun startVibration() {
        val service = context.getSystemService(Vibrator::class.java) ?: return
        if (!service.hasVibrator()) return
        vibrator = service
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                service.vibrate(VibrationEffect.createWaveform(VIBRATION_PATTERN, 0))
            } else {
                @Suppress("DEPRECATION")
                service.vibrate(VIBRATION_PATTERN, 0)
            }
        }.onFailure { Log.w(TAG, "无法启动番茄提醒震动", it) }
    }

    private fun stopVibration() {
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    private companion object {
        const val TAG = "PomodoroAlert"
        val VIBRATION_PATTERN = longArrayOf(0, 500, 350)
    }
}

/** 提醒音频路由与回退策略，纯逻辑便于 JVM 单元测试验证。 */
internal object PomodoroAlertAudioPolicy {
    enum class SoundSource { CUSTOM_FILE, SYSTEM_DEFAULT }

    fun isPlayableCustomFile(file: File?): Boolean =
        file != null && file.isFile && file.canRead() && file.length() > 0L

    fun selectSoundSource(
        customFile: File?,
        customPlaybackSucceeded: (File) -> Boolean
    ): SoundSource {
        if (isPlayableCustomFile(customFile) && customFile != null && customPlaybackSucceeded(customFile)) {
            return SoundSource.CUSTOM_FILE
        }
        return SoundSource.SYSTEM_DEFAULT
    }
}
