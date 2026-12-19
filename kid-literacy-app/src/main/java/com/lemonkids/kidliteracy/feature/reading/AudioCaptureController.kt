package com.lemonkids.kidliteracy.feature.reading

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class AutoStopReason {
    SPEECH_END,
    NO_SPEECH_TIMEOUT,
    MAX_DURATION
}

data class AutoVadConfig(
    val silenceAfterSpeechMs: Int,
    val noSpeechTimeoutMs: Int = 10_000,
    val maxDurationMs: Int,
    val leadInDiscardMs: Int = 120,
    val manualStopTrimTailMs: Int = 60,
    val minSpeechMsForAutoStop: Int = 120,
    val frameMs: Int = 40
) {
    companion object {
        fun forTargetType(targetType: String, skipLeadInTapNoise: Boolean = true): AutoVadConfig {
            val leadIn = if (skipLeadInTapNoise) 120 else 0
            return when (targetType) {
                "character" -> AutoVadConfig(
                    silenceAfterSpeechMs = 650,
                    maxDurationMs = 12_000,
                    leadInDiscardMs = leadIn
                )
                "word" -> AutoVadConfig(
                    silenceAfterSpeechMs = 800,
                    maxDurationMs = 14_000,
                    leadInDiscardMs = leadIn
                )
                else -> AutoVadConfig(
                    silenceAfterSpeechMs = 1_200,
                    maxDurationMs = 20_000,
                    leadInDiscardMs = leadIn
                )
            }
        }
    }
}

data class VadFrameEvent(
    val speechJustDetected: Boolean = false,
    val autoStopReason: AutoStopReason? = null
)

/**
 * 纯 JVM 可测的端侧轻量 VAD（40ms 帧驱动）：
 * - 开头跳过 leadInDiscardMs 过滤点击“开始”瞬间的触屏震动；
 * - 动态跟踪底噪，连续 2 帧（80ms）超过人声门限即判定已开口；
 * - 说完后连续静音达到题型阈值自动停麦；未开口达 10.0s 自动超时结束。
 */
class SpeechEndDetector(val config: AutoVadConfig) {
    var elapsedMs: Int = 0
        private set
    var speechDetected: Boolean = false
        private set
    private var totalSpeechMs: Int = 0
    private var trailingSilenceMs: Int = 0
    private var consecutiveSpeechFrames: Int = 0
    private var noiseFloorDb: Double = -48.0
    private var initializedNoiseFloor: Boolean = false
    private var stopped: Boolean = false

    fun processFrame(frameDb: Double, frameDurationMs: Int = config.frameMs): VadFrameEvent {
        if (stopped || frameDurationMs <= 0) return VadFrameEvent()
        elapsedMs += frameDurationMs

        // 跳过开头触屏敲击静默窗，不参与开口判定与底噪统计。
        if (elapsedMs <= config.leadInDiscardMs) {
            return VadFrameEvent()
        }

        if (!initializedNoiseFloor) {
            noiseFloorDb = frameDb.coerceIn(-62.0, -38.0)
            initializedNoiseFloor = true
        }

        val speechThresholdDb = max(-40.0, min(-22.0, noiseFloorDb + 10.0))
        val isSpeechFrame = frameDb >= speechThresholdDb
        var speechJustDetected = false

        if (isSpeechFrame) {
            consecutiveSpeechFrames++
            if (!speechDetected && consecutiveSpeechFrames >= 2) {
                speechDetected = true
                speechJustDetected = true
                totalSpeechMs += consecutiveSpeechFrames * frameDurationMs
            } else if (speechDetected) {
                totalSpeechMs += frameDurationMs
            }
            trailingSilenceMs = 0
        } else {
            consecutiveSpeechFrames = 0
            // 仅在静音帧缓慢跟踪环境底噪，上限锁定 -38 dBFS 避免高噪环境下彻底失灵。
            val clamped = frameDb.coerceIn(-68.0, -38.0)
            noiseFloorDb = (noiseFloorDb * 0.85 + clamped * 0.15).coerceIn(-65.0, -38.0)
            if (speechDetected) {
                trailingSilenceMs += frameDurationMs
            }
        }

        val reason = when {
            speechDetected &&
                totalSpeechMs >= config.minSpeechMsForAutoStop &&
                trailingSilenceMs >= config.silenceAfterSpeechMs -> AutoStopReason.SPEECH_END
            !speechDetected && elapsedMs >= config.noSpeechTimeoutMs -> AutoStopReason.NO_SPEECH_TIMEOUT
            elapsedMs >= config.maxDurationMs -> AutoStopReason.MAX_DURATION
            else -> null
        }
        if (reason != null) stopped = true
        return VadFrameEvent(speechJustDetected = speechJustDetected, autoStopReason = reason)
    }
}

data class TrimmedAudioResult(
    val isValidSpeech: Boolean,
    val wavBytes: ByteArray,
    val durationMs: Int,
    val trimmedDurationMs: Int,
    val peakDbfs: Double
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TrimmedAudioResult) return false
        return isValidSpeech == other.isValidSpeech &&
            wavBytes.contentEquals(other.wavBytes) &&
            durationMs == other.durationMs &&
            trimmedDurationMs == other.trimmedDurationMs &&
            peakDbfs == other.peakDbfs
    }

    override fun hashCode(): Int {
        var result = isValidSpeech.hashCode()
        result = 31 * result + wavBytes.contentHashCode()
        result = 31 * result + durationMs
        result = 31 * result + trimmedDurationMs
        result = 31 * result + peakDbfs.hashCode()
        return result
    }
}

/**
 * 纯 JVM 可测音频处理器：音量归一化、本地静音能量门限、首尾抗敲屏裁切、静音裁剪（保留气口缓冲）及标准 WAV 打包。
 */
object AudioCaptureProcessor {
    const val SAMPLE_RATE = 16_000
    const val DEFAULT_MIN_PEAK_DBFS = -38.0
    const val DEFAULT_MIN_SPEECH_MS = 120
    const val DEFAULT_TRIM_PAD_MS = 180
    private const val FRAME_MS = 20

    fun computeFrameDbfs(samples: ShortArray, length: Int = samples.size): Double {
        if (length <= 0) return -96.0
        var sumSq = 0.0
        for (i in 0 until length) {
            val s = samples[i].toDouble()
            sumSq += s * s
        }
        val rms = sqrt(sumSq / length)
        return if (rms <= 1.0) -96.0 else 20.0 * log10(rms / 32768.0)
    }

    fun computeNormalizedAmplitude(samples: ShortArray, length: Int = samples.size): Float {
        if (length <= 0) return 0f
        val dbfs = computeFrameDbfs(samples, length)
        // 将 -52 dBFS ~ -10 dBFS 线性映射到 0f ~ 1f，供真实声波动画使用。
        return ((dbfs + 52.0) / 42.0).toFloat().coerceIn(0f, 1f)
    }

    fun analyzeAndTrimPcm(
        samples: ShortArray,
        sampleRate: Int = SAMPLE_RATE,
        minPeakDbfs: Double = DEFAULT_MIN_PEAK_DBFS,
        minSpeechMs: Int = DEFAULT_MIN_SPEECH_MS,
        trimPadMs: Int = DEFAULT_TRIM_PAD_MS,
        skipLeadInMs: Int = 0,
        trimTailMs: Int = 0
    ): TrimmedAudioResult {
        if (samples.isEmpty()) {
            return TrimmedAudioResult(
                isValidSpeech = false,
                wavBytes = ByteArray(0),
                durationMs = 0,
                trimmedDurationMs = 0,
                peakDbfs = -96.0
            )
        }
        val durationMs = (samples.size * 1000L / sampleRate).toInt()
        val leadSkipSamples = (sampleRate * max(0, skipLeadInMs) / 1000).coerceAtMost(samples.size)
        val tailSkipSamples = (sampleRate * max(0, trimTailMs) / 1000).coerceAtMost(samples.size - leadSkipSamples)
        val effectiveEnd = samples.size - tailSkipSamples
        if (effectiveEnd <= leadSkipSamples) {
            return TrimmedAudioResult(
                isValidSpeech = false,
                wavBytes = ByteArray(0),
                durationMs = durationMs,
                trimmedDurationMs = 0,
                peakDbfs = -96.0
            )
        }
        val effective = if (leadSkipSamples == 0 && tailSkipSamples == 0) {
            samples
        } else {
            samples.copyOfRange(leadSkipSamples, effectiveEnd)
        }

        var peakAbs = 0
        for (s in effective) {
            val v = abs(s.toInt())
            if (v > peakAbs) peakAbs = v
        }
        val peakDbfs = if (peakAbs <= 0) -96.0 else 20.0 * log10(peakAbs / 32768.0)

        val frameSamples = max(1, sampleRate * FRAME_MS / 1000)
        val frameCount = max(1, (effective.size + frameSamples - 1) / frameSamples)
        val frameDb = DoubleArray(frameCount)
        for (f in 0 until frameCount) {
            val start = f * frameSamples
            val end = min(effective.size, start + frameSamples)
            var sumSq = 0.0
            for (i in start until end) {
                val v = effective[i].toDouble()
                sumSq += v * v
            }
            val rms = sqrt(sumSq / max(1, end - start))
            frameDb[f] = if (rms <= 1.0) -96.0 else 20.0 * log10(rms / 32768.0)
        }

        // 以底噪自适应门限识别有效语音帧：取最低 20% 帧中位值 + 10 dB，并至少高于 -42 dBFS。
        val sortedDb = frameDb.sortedArray()
        val noiseFloor = sortedDb[min(sortedDb.lastIndex, max(0, sortedDb.size / 5))]
        val speechThresholdDb = max(-42.0, min(peakDbfs - 18.0, noiseFloor + 10.0))

        var firstSpeechFrame = -1
        var lastSpeechFrame = -1
        var speechFrames = 0
        for (f in 0 until frameCount) {
            if (frameDb[f] >= speechThresholdDb) {
                if (firstSpeechFrame < 0) firstSpeechFrame = f
                lastSpeechFrame = f
                speechFrames++
            }
        }
        val speechMs = speechFrames * FRAME_MS
        val isValid = peakDbfs >= minPeakDbfs && speechMs >= minSpeechMs && firstSpeechFrame >= 0
        if (!isValid) {
            return TrimmedAudioResult(
                isValidSpeech = false,
                wavBytes = ByteArray(0),
                durationMs = durationMs,
                trimmedDurationMs = 0,
                peakDbfs = peakDbfs
            )
        }

        val padSamples = sampleRate * trimPadMs / 1000
        val startSample = max(0, firstSpeechFrame * frameSamples - padSamples)
        val endSample = min(effective.size, (lastSpeechFrame + 1) * frameSamples + padSamples)
        val trimmed = effective.copyOfRange(startSample, endSample)
        val trimmedDurationMs = (trimmed.size * 1000L / sampleRate).toInt()
        val wavBytes = encodeWav(trimmed, sampleRate)

        return TrimmedAudioResult(
            isValidSpeech = true,
            wavBytes = wavBytes,
            durationMs = durationMs,
            trimmedDurationMs = trimmedDurationMs,
            peakDbfs = peakDbfs
        )
    }

    fun encodeWav(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataSize = samples.size * 2
        val byteRate = sampleRate * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // PCM format
            putShort(1) // Mono
            putInt(sampleRate)
            putInt(byteRate)
            putShort(2) // Block align
            putShort(16) // Bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        val pcmBuffer = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) pcmBuffer.putShort(s)

        return ByteArrayOutputStream(44 + dataSize).apply {
            write(header)
            write(pcmBuffer.array())
        }.toByteArray()
    }
}

/**
 * 端侧麦克风采音控制器：16kHz/16bit 单声道 PCM 采集 + 40ms 实时音量回调 + 端侧 Auto-VAD + 抗敲屏本地裁剪。
 */
class AudioCaptureController(
    private val maxRecordMs: Int = 15_000
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var recording = false
    @Volatile
    private var activeVadConfig: AutoVadConfig? = null
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null
    private val pcmLock = Any()
    private val pcmChunks = mutableListOf<ShortArray>()
    private var totalSamples = 0

    @SuppressLint("MissingPermission")
    fun start(
        vadConfig: AutoVadConfig? = null,
        onAmplitude: (Float) -> Unit,
        onSpeechDetected: () -> Unit = {},
        onAutoStop: (AutoStopReason) -> Unit = {},
        onError: (String) -> Unit
    ): Boolean {
        cancel()
        val minBufBytes = AudioRecord.getMinBufferSize(
            AudioCaptureProcessor.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufBytes <= 0) {
            onError("当前设备不支持录音")
            return false
        }
        val bufferBytes = max(minBufBytes * 2, AudioCaptureProcessor.SAMPLE_RATE * 2 / 10)
        val recorder = try {
            // 使用标准 MIC 音源（避免部分平板 VOICE_RECOGNITION 的高通滤波与激进 AGC 削掉三声低频谷底或放大开口气音）。
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                AudioCaptureProcessor.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
        } catch (_: Throwable) {
            null
        }
        if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder?.release()
            onError("无法初始化麦克风，请重试")
            return false
        }

        synchronized(pcmLock) {
            pcmChunks.clear()
            totalSamples = 0
        }
        audioRecord = recorder
        activeVadConfig = vadConfig
        recording = true
        try {
            recorder.startRecording()
        } catch (_: Throwable) {
            cancel()
            onError("启动麦克风失败，请重试")
            return false
        }

        val effectiveMaxMs = vadConfig?.maxDurationMs ?: maxRecordMs
        val maxSamples = AudioCaptureProcessor.SAMPLE_RATE * effectiveMaxMs / 1000
        // 40ms 一帧（640 采样点），兼顾实时音量波纹流畅度、VAD 响应精度与低开销。
        val readChunkSize = AudioCaptureProcessor.SAMPLE_RATE * 40 / 1000
        val detector = vadConfig?.let { SpeechEndDetector(it) }
        captureJob = scope.launch {
            val buffer = ShortArray(readChunkSize)
            while (isActive && recording) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    val copy = buffer.copyOf(read)
                    val reachedLimit = synchronized(pcmLock) {
                        pcmChunks.add(copy)
                        totalSamples += read
                        totalSamples >= maxSamples
                    }
                    val frameDb = AudioCaptureProcessor.computeFrameDbfs(copy, read)
                    val amp = ((frameDb + 52.0) / 42.0).toFloat().coerceIn(0f, 1f)
                    onAmplitude(amp)

                    if (detector != null) {
                        val frameDurationMs = (read * 1000L / AudioCaptureProcessor.SAMPLE_RATE).toInt().coerceAtLeast(1)
                        val event = detector.processFrame(frameDb, frameDurationMs)
                        if (event.speechJustDetected) {
                            onSpeechDetected()
                        }
                        if (event.autoStopReason != null) {
                            recording = false
                            onAutoStop(event.autoStopReason)
                            break
                        }
                    } else if (reachedLimit) {
                        recording = false
                        onAutoStop(AutoStopReason.MAX_DURATION)
                        break
                    }
                } else if (read < 0) {
                    break
                }
            }
        }
        return true
    }

    /**
     * 停止采集并裁剪打包 WAV：
     * - 手动点“读完了”时不再延迟 150ms 尾录，改为立即停麦并裁掉最后 manualStopTrimTailMs（60ms）敲屏震动；
     * - 自动停麦时结尾已是静音段，直接停麦裁剪打包。
     */
    suspend fun stopAndTrim(
        tailDelayMs: Long = 0L,
        manualStop: Boolean = false
    ): TrimmedAudioResult = withContext(Dispatchers.IO) {
        if (tailDelayMs > 0) delay(tailDelayMs)
        recording = false
        captureJob?.join()
        captureJob = null
        releaseRecorder()

        val vad = activeVadConfig
        val allSamples = synchronized(pcmLock) {
            val out = ShortArray(totalSamples)
            var offset = 0
            for (chunk in pcmChunks) {
                chunk.copyInto(out, offset)
                offset += chunk.size
            }
            pcmChunks.clear()
            totalSamples = 0
            out
        }
        AudioCaptureProcessor.analyzeAndTrimPcm(
            samples = allSamples,
            skipLeadInMs = vad?.leadInDiscardMs ?: 0,
            trimTailMs = if (manualStop) (vad?.manualStopTrimTailMs ?: 60) else 0
        )
    }

    fun cancel() {
        recording = false
        activeVadConfig = null
        captureJob?.cancel()
        captureJob = null
        releaseRecorder()
        synchronized(pcmLock) {
            pcmChunks.clear()
            totalSamples = 0
        }
    }

    private fun releaseRecorder() {
        val rec = audioRecord
        audioRecord = null
        if (rec != null) {
            try {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            } catch (_: Throwable) {
            }
            try {
                rec.release()
            } catch (_: Throwable) {
            }
        }
    }
}
