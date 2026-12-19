package com.lemonkids.kidtask.util

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.lemonkids.shared.model.Task
import com.lemonkids.shared.model.TaskStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * 纯状态跟踪器：维护当前朗读任务 ID 与递增唯一 utteranceId，
 * 确保旧朗读（如被新点击或预取竞态中断）的回调或兜底超时不会误清空新朗读的状态。
 */
internal class KidTtsSpeakingTracker {
    private val lock = Any()
    private val utteranceSeq = AtomicLong(0L)
    private var activeUtteranceId: String? = null

    private val _speakingTaskId = MutableStateFlow<String?>(null)
    val speakingTaskId: StateFlow<String?> = _speakingTaskId.asStateFlow()

    fun isSpeakingTask(taskId: String): Boolean = _speakingTaskId.value == taskId

    fun isCurrentUtterance(utteranceId: String?): Boolean = synchronized(lock) {
        utteranceId != null && utteranceId == activeUtteranceId
    }

    fun startSpeaking(taskId: String): String = synchronized(lock) {
        val utteranceId = "$taskId#${utteranceSeq.incrementAndGet()}"
        activeUtteranceId = utteranceId
        _speakingTaskId.value = taskId
        utteranceId
    }

    fun onUtteranceStart(utteranceId: String?) {
        synchronized(lock) {
            if (utteranceId == null || utteranceId != activeUtteranceId) return
        }
    }

    fun onUtteranceFinished(utteranceId: String?): Boolean = synchronized(lock) {
        if (utteranceId == null || utteranceId != activeUtteranceId) {
            return false
        }
        activeUtteranceId = null
        _speakingTaskId.value = null
        true
    }

    fun onFallbackTimeout(utteranceId: String): Boolean = synchronized(lock) {
        if (utteranceId != activeUtteranceId) {
            return false
        }
        activeUtteranceId = null
        _speakingTaskId.value = null
        true
    }

    fun clear() = synchronized(lock) {
        activeUtteranceId = null
        _speakingTaskId.value = null
    }
}

/**
 * 儿童端任务语音管理器：
 * 1. 优先播放本地内容哈希缓存中的百炼大模型专属音色 MP3；
 * 2. 未命中时实时调用云函数合成并落盘缓存；
 * 3. 支持进入首页后低并发静默预取今日任务语音；
 * 4. 离线、超时、云端失败或播放异常时无缝回退 Android 系统 TTS 兜底。
 */
@Singleton
class KidTtsManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val remoteGateway: TaskTtsGateway
) {
    private var tts: TextToSpeech? = null

    /** 系统兜底 TTS 是否已初始化完成 */
    val isReady: Boolean get() = _ready
    @Volatile
    private var _ready = false

    private val speakingTracker = KidTtsSpeakingTracker()
    private val playToken = AtomicLong(0L)
    private val audioCache = TaskTtsAudioCache(File(context.applicationContext.cacheDir, "task-tts-mp3"))
    private val audioPlayer = TaskAudioPlayer(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeSpeakJob: Job? = null
    private var prefetchJob: Job? = null

    /** 当前正在朗读的任务 ID，无朗读时为 null */
    val speakingTaskId: StateFlow<String?> = speakingTracker.speakingTaskId

    private val mainHandler = Handler(Looper.getMainLooper())
    private var fallbackResetRunnable: Runnable? = null

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                configureVoice()
                _ready = true
            } else {
                Log.w(TAG, "系统兜底 TTS 初始化失败，status=$status")
            }
        }
        tts?.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                speakingTracker.onUtteranceStart(utteranceId)
            }

            override fun onDone(utteranceId: String?) {
                finishIfCurrent(utteranceId)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                finishIfCurrent(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                finishIfCurrent(utteranceId)
            }
        })
    }

    private fun configureVoice() {
        val tts = this.tts ?: return
        val targetVoice = selectBestChineseVoice()
        if (targetVoice != null) {
            tts.voice = targetVoice
            Log.d(TAG, "系统兜底选择 Voice: ${targetVoice.name}")
        } else {
            tts.language = Locale.SIMPLIFIED_CHINESE
            Log.d(TAG, "系统兜底未找到特定女声，使用默认中文 TTS")
        }
        tts.setPitch(1.18f)
        tts.setSpeechRate(0.85f)
    }

    private fun selectBestChineseVoice(): Voice? {
        val voices = tts?.voices ?: return null
        val zhVoices = voices.filter { v ->
            v.locale.language == Locale.CHINESE.language || v.locale.language == "zh"
        }
        val iflytekVoices = zhVoices.filter { v ->
            v.name.lowercase().let {
                it.contains("iflytek") || it.contains("ifly") || it.contains("讯飞")
            }
        }
        if (iflytekVoices.isNotEmpty()) {
            return iflytekVoices.findFemaleVoice() ?: iflytekVoices.first()
        }
        val huaweiVoices = zhVoices.filter { v ->
            v.name.lowercase().contains("huawei")
        }
        if (huaweiVoices.isNotEmpty()) {
            return huaweiVoices.findFemaleVoice() ?: huaweiVoices.first()
        }
        return zhVoices.findFemaleVoice() ?: zhVoices.firstOrNull()
    }

    private fun List<Voice>.findFemaleVoice(): Voice? {
        val femaleNames = listOf(
            "小燕", "小蓉", "小芸", "小诗", "小美", "小莉",
            "小倩", "小雪", "小静", "小雅", "小玲", "小娟",
            "女声", "女性", "女生"
        )
        for (name in femaleNames) {
            find { it.name.contains(name) }?.let { return it }
        }
        for (kw in listOf("female", "woman", "girl")) {
            find { it.name.lowercase().contains(kw) }?.let { return it }
        }
        return null
    }

    /**
     * 朗读任务的标题和描述。
     *
     * @param taskId 任务 ID，用于跟踪朗读状态与云端归属校验
     * @param title 任务标题
     * @param description 任务详情（可选，为空时只读标题）
     */
    fun speak(taskId: String, title: String, description: String?) {
        if (speakingTracker.isSpeakingTask(taskId)) {
            stop()
            return
        }
        val spokenText = TaskTtsTextFormatter.buildSpokenText(title, description)
        if (spokenText.isEmpty()) return
        val cacheKey = TaskTtsTextFormatter.cacheKeyForSpokenText(spokenText)

        cancelActivePlaybackOnly()
        val token = playToken.incrementAndGet()
        val utteranceId = speakingTracker.startSpeaking(taskId)
        // 为网络合成 + 播放预留兜底超时，防止极端异常时动画常亮
        scheduleFallback(utteranceId, spokenText.length, extraMs = 8_000L)

        val cachedFile = audioCache.cachedFile(cacheKey)
        if (cachedFile != null) {
            playCachedFile(cachedFile, token, utteranceId, spokenText)
            return
        }

        activeSpeakJob = scope.launch {
            val result = remoteGateway.synthesizeTaskAudio(taskId, cacheKey)
            if (playToken.get() != token || !speakingTracker.isCurrentUtterance(utteranceId)) {
                return@launch
            }
            val synthesized = result.getOrNull()
            if (synthesized != null) {
                val savedFile = runCatching {
                    audioCache.put(synthesized.cacheKey, synthesized.mp3Bytes)
                }.getOrNull()
                if (savedFile != null && playToken.get() == token && speakingTracker.isCurrentUtterance(utteranceId)) {
                    playCachedFile(savedFile, token, utteranceId, spokenText)
                    return@launch
                }
            } else {
                Log.w(TAG, "百炼任务语音合成失败，回退系统 TTS: ${result.exceptionOrNull()?.message}")
            }
            fallbackToSystemTts(token, utteranceId, spokenText)
        }
    }

    /**
     * 低并发静默预取今日任务语音（待办任务优先），命中缓存的任务自动跳过。
     */
    fun prefetch(tasks: List<Task>) {
        prefetchJob?.cancel()
        val pendingItems = tasks
            .sortedBy { if (it.status == TaskStatus.PENDING) 0 else 1 }
            .mapNotNull { task ->
                val spokenText = TaskTtsTextFormatter.buildSpokenText(task.title, task.description)
                if (spokenText.isEmpty()) return@mapNotNull null
                val cacheKey = TaskTtsTextFormatter.cacheKeyForSpokenText(spokenText)
                Triple(task.id, cacheKey, spokenText)
            }
            .distinctBy { it.second }
            .filter { (_, cacheKey, _) -> audioCache.cachedFile(cacheKey) == null }

        if (pendingItems.isEmpty()) return

        prefetchJob = scope.launch {
            val semaphore = Semaphore(PREFETCH_CONCURRENCY)
            coroutineScope {
                pendingItems.map { (taskId, cacheKey, _) ->
                    async {
                        semaphore.withPermit {
                            if (audioCache.cachedFile(cacheKey) != null) return@withPermit
                            remoteGateway.synthesizeTaskAudio(taskId, cacheKey)
                                .onSuccess { synthesized ->
                                    runCatching {
                                        audioCache.put(synthesized.cacheKey, synthesized.mp3Bytes)
                                    }
                                }
                                .onFailure { error ->
                                    Log.d(TAG, "任务语音静默预取跳过 ($taskId): ${error.message}")
                                }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    fun stop() {
        playToken.incrementAndGet()
        cancelActivePlaybackOnly()
        speakingTracker.clear()
    }

    fun shutdown() {
        stop()
        prefetchJob?.cancel()
        prefetchJob = null
        audioPlayer.release()
        tts?.stop()
        tts?.shutdown()
        tts = null
        _ready = false
    }

    private fun playCachedFile(
        file: File,
        token: Long,
        utteranceId: String,
        fallbackText: String
    ) {
        if (playToken.get() != token || !speakingTracker.isCurrentUtterance(utteranceId)) return
        audioPlayer.playFile(
            file = file,
            token = token,
            onComplete = {
                if (playToken.get() == token) {
                    finishIfCurrent(utteranceId)
                }
            },
            onError = {
                if (playToken.get() == token) {
                    fallbackToSystemTts(token, utteranceId, fallbackText)
                }
            }
        )
    }

    private fun fallbackToSystemTts(
        token: Long,
        utteranceId: String,
        spokenText: String
    ) {
        if (playToken.get() != token || !speakingTracker.isCurrentUtterance(utteranceId)) return
        val t = this.tts
        if (t == null) {
            finishIfCurrent(utteranceId)
            return
        }
        val result = t.speak(spokenText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (result == TextToSpeech.ERROR) {
            finishIfCurrent(utteranceId)
        }
    }

    private fun finishIfCurrent(utteranceId: String?) {
        if (speakingTracker.onUtteranceFinished(utteranceId)) {
            cancelFallback()
        }
    }

    private fun cancelActivePlaybackOnly() {
        activeSpeakJob?.cancel()
        activeSpeakJob = null
        cancelFallback()
        audioPlayer.stop()
        tts?.stop()
    }

    @Synchronized
    private fun cancelFallback() {
        fallbackResetRunnable?.let { mainHandler.removeCallbacks(it) }
        fallbackResetRunnable = null
    }

    @Synchronized
    private fun scheduleFallback(utteranceId: String, textLength: Int, extraMs: Long = 0L) {
        cancelFallback()
        val timeoutMs = (textLength * 280L + extraMs).coerceIn(3000L, 25000L)
        val runnable = Runnable {
            speakingTracker.onFallbackTimeout(utteranceId)
        }
        fallbackResetRunnable = runnable
        mainHandler.postDelayed(runnable, timeoutMs)
    }

    private companion object {
        const val TAG = "KidTtsManager"
        const val PREFETCH_CONCURRENCY = 2
    }
}
