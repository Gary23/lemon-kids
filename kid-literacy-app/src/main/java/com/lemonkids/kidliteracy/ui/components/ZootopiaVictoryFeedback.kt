package com.lemonkids.kidliteracy.ui.components

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * 疯狂动物城胜利庆典内置轻量合成音效器（纯 PCM 合成，零外部音频资源依赖，离线可用）：
 * - 巡逻区徽章点亮：清脆马林巴/风铃上行音阶（C5 → E5 → G5 → C6）
 * - ZPD 荣耀结案盖章 + 凯旋号角：弹性低频印章落印 + 明亮迪士尼游行风大三和弦号角
 * - 彩蛋互动点击：双音星光叮咚
 *
 * 所有 AudioTrack 调用均带容错保护，在静音模式、无声卡模拟器或 Robolectric 测试环境下静默跳过。
 */
internal class ZootopiaVictorySoundPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    var isMuted: Boolean = false

    @Volatile
    private var released: Boolean = false

    fun playDistrictChime(index: Int) {
        if (isMuted || released) return
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.50)
        val freq = notes[index.coerceIn(0, notes.lastIndex)]
        playPcmAsync(synthesizeBellNote(freq, durationMs = 240, gain = 0.34))
    }

    fun playStampAndFanfare() {
        if (isMuted || released) return
        playPcmAsync(synthesizeStampFanfare())
    }

    fun playSparklePop() {
        if (isMuted || released) return
        playPcmAsync(synthesizeSparklePop())
    }

    fun release() {
        released = true
        scope.cancel()
    }

    private fun playPcmAsync(samples: ShortArray) {
        if (samples.isEmpty() || released || isMuted) return
        scope.launch {
            runCatching {
                val byteCount = samples.size * 2
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuf <= 0) return@runCatching
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(byteCount, minBuf))
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                try {
                    track.write(samples, 0, samples.size)
                    track.play()
                    val durationMs = (samples.size * 1000L) / SAMPLE_RATE + 60L
                    kotlinx.coroutines.delay(durationMs)
                } finally {
                    runCatching { track.stop() }
                    runCatching { track.release() }
                }
            }
        }
    }

    private fun synthesizeBellNote(freqHz: Double, durationMs: Int, gain: Double): ShortArray {
        val count = (SAMPLE_RATE * durationMs) / 1000
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val attack = (t / 0.008).coerceAtMost(1.0)
            val decay = exp(-t * 9.5)
            val fundamental = sin(2.0 * PI * freqHz * t)
            val overtone2 = 0.32 * sin(2.0 * PI * freqHz * 2.0 * t)
            val overtone3 = 0.12 * sin(2.0 * PI * freqHz * 3.0 * t)
            val sample = (fundamental + overtone2 + overtone3) * attack * decay * gain
            out[i] = (sample.coerceIn(-0.95, 0.95) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    private fun synthesizeStampFanfare(): ShortArray {
        val totalMs = 1150
        val count = (SAMPLE_RATE * totalMs) / 1000
        val mix = DoubleArray(count)

        // 0ms..130ms：印章沉稳弹性落印（快速下扫低频 thump）
        val thumpSamples = (SAMPLE_RATE * 130) / 1000
        for (i in 0 until thumpSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            val freq = 155.0 * exp(-t * 14.0) + 52.0
            val env = exp(-t * 24.0) * (t / 0.004).coerceAtMost(1.0)
            mix[i] += sin(2.0 * PI * freq * t) * env * 0.48
        }

        // 70ms 起：明亮欢快的凯旋号角旋律 G4 -> C5 -> E5 -> G5 -> C6 大三和弦收尾
        data class NoteEvent(val startMs: Int, val durMs: Int, val freq: Double, val gain: Double)
        val melody = listOf(
            NoteEvent(75, 130, 392.00, 0.24),   // G4
            NoteEvent(185, 130, 523.25, 0.28),  // C5
            NoteEvent(295, 140, 659.25, 0.30),  // E5
            NoteEvent(420, 170, 783.99, 0.32),  // G5
            // 终章丰满大三和弦 C5 + E5 + G5 + C6
            NoteEvent(570, 540, 523.25, 0.20),
            NoteEvent(570, 540, 659.25, 0.20),
            NoteEvent(570, 540, 783.99, 0.22),
            NoteEvent(570, 560, 1046.50, 0.28)
        )
        melody.forEach { ev ->
            val startIdx = (SAMPLE_RATE * ev.startMs) / 1000
            val durSamples = (SAMPLE_RATE * ev.durMs) / 1000
            for (i in 0 until durSamples) {
                val idx = startIdx + i
                if (idx >= count) break
                val t = i.toDouble() / SAMPLE_RATE
                val durSec = ev.durMs / 1000.0
                val attack = (t / 0.012).coerceAtMost(1.0)
                val release = ((durSec - t) / 0.11).coerceIn(0.0, 1.0)
                val body = exp(-t * 2.8)
                val wave = sin(2.0 * PI * ev.freq * t) +
                    0.35 * sin(2.0 * PI * ev.freq * 2.0 * t) +
                    0.15 * sin(2.0 * PI * ev.freq * 3.0 * t)
                mix[idx] += wave * attack * release * body * ev.gain
            }
        }

        return ShortArray(count) { i ->
            (mix[i].coerceIn(-0.92, 0.92) * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun synthesizeSparklePop(): ShortArray {
        val totalMs = 310
        val count = (SAMPLE_RATE * totalMs) / 1000
        val mix = DoubleArray(count)
        val tones = listOf(Triple(0, 880.0, 0.26), Triple(75, 1318.51, 0.30))
        tones.forEach { (startMs, freq, gain) ->
            val startIdx = (SAMPLE_RATE * startMs) / 1000
            val durSamples = (SAMPLE_RATE * 200) / 1000
            for (i in 0 until durSamples) {
                val idx = startIdx + i
                if (idx >= count) break
                val t = i.toDouble() / SAMPLE_RATE
                val attack = (t / 0.006).coerceAtMost(1.0)
                val decay = exp(-t * 14.0)
                val wave = sin(2.0 * PI * freq * t) + 0.28 * sin(2.0 * PI * freq * 2.0 * t)
                mix[idx] += wave * attack * decay * gain
            }
        }
        return ShortArray(count) { i ->
            (mix[i].coerceIn(-0.92, 0.92) * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private companion object {
        const val SAMPLE_RATE = 22_050
    }
}
