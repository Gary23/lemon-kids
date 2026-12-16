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
 * 纯 JVM 可测音频处理器：音量归一化、本地静音能量门限、首尾静音裁剪（保留气口缓冲）及标准 WAV 打包。
 * 参数与离线基准套件 tools/reading-eval-benchmark/audio_utils.py 保持一致。
 */
object AudioCaptureProcessor {
    const val SAMPLE_RATE = 16_000
    const val DEFAULT_MIN_PEAK_DBFS = -38.0
    const val DEFAULT_MIN_SPEECH_MS = 120
    const val DEFAULT_TRIM_PAD_MS = 180
    private const val FRAME_MS = 20

    fun computeNormalizedAmplitude(samples: ShortArray, length: Int = samples.size): Float {
        if (length <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until length) {
            val s = samples[i].toDouble()
            sumSq += s * s
        }
        val rms = sqrt(sumSq / length)
        val dbfs = if (rms <= 1.0) -96.0 else 20.0 * log10(rms / 32768.0)
        // 将 -52 dBFS ~ -10 dBFS 线性映射到 0f ~ 1f，供真实声波动画使用。
        return ((dbfs + 52.0) / 42.0).toFloat().coerceIn(0f, 1f)
    }

    fun analyzeAndTrimPcm(
        samples: ShortArray,
        sampleRate: Int = SAMPLE_RATE,
        minPeakDbfs: Double = DEFAULT_MIN_PEAK_DBFS,
        minSpeechMs: Int = DEFAULT_MIN_SPEECH_MS,
        trimPadMs: Int = DEFAULT_TRIM_PAD_MS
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
        var peakAbs = 0
        for (s in samples) {
            val v = abs(s.toInt())
            if (v > peakAbs) peakAbs = v
        }
        val peakDbfs = if (peakAbs <= 0) -96.0 else 20.0 * log10(peakAbs / 32768.0)

        val frameSamples = max(1, sampleRate * FRAME_MS / 1000)
        val frameCount = max(1, (samples.size + frameSamples - 1) / frameSamples)
        val frameDb = DoubleArray(frameCount)
        for (f in 0 until frameCount) {
            val start = f * frameSamples
            val end = min(samples.size, start + frameSamples)
            var sumSq = 0.0
            for (i in start until end) {
                val v = samples[i].toDouble()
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
        val endSample = min(samples.size, (lastSpeechFrame + 1) * frameSamples + padSamples)
        val trimmed = samples.copyOfRange(startSample, endSample)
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
 * 端侧麦克风采音控制器：16kHz/16bit 单声道 PCM 采集 + 40ms 实时音量回调 + 尾音缓冲 + 本地裁剪。
 */
class AudioCaptureController(
    private val maxRecordMs: Int = 15_000
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var recording = false
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null
    private val pcmLock = Any()
    private val pcmChunks = mutableListOf<ShortArray>()
    private var totalSamples = 0

    @SuppressLint("MissingPermission")
    fun start(
        onAmplitude: (Float) -> Unit,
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
        recording = true
        try {
            recorder.startRecording()
        } catch (_: Throwable) {
            cancel()
            onError("启动麦克风失败，请重试")
            return false
        }

        val maxSamples = AudioCaptureProcessor.SAMPLE_RATE * maxRecordMs / 1000
        // 40ms 一帧（640 采样点），兼顾实时音量波纹流畅度与低开销。
        val readChunkSize = AudioCaptureProcessor.SAMPLE_RATE * 40 / 1000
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
                    onAmplitude(AudioCaptureProcessor.computeNormalizedAmplitude(copy, read))
                    if (reachedLimit) break
                } else if (read < 0) {
                    break
                }
            }
        }
        return true
    }

    /** 延迟 150ms 收尾音后停止采集，并返回静音裁剪与 WAV 打包结果。 */
    suspend fun stopAndTrim(tailDelayMs: Long = 150L): TrimmedAudioResult = withContext(Dispatchers.IO) {
        if (tailDelayMs > 0) delay(tailDelayMs)
        recording = false
        captureJob?.join()
        captureJob = null
        releaseRecorder()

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
        AudioCaptureProcessor.analyzeAndTrimPcm(allSamples)
    }

    fun cancel() {
        recording = false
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
