package com.lemonkids.kidliteracy.feature.reading

import android.util.Base64
import android.util.Log
import com.lemonkids.kidliteracy.feature.parentpass.ParentPassStarSnapshot
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.auth.SessionRecoveryCoordinator
import com.lemonkids.shared.model.ChildLiteracyCharacter
import com.lemonkids.shared.model.LiteracyExample
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.Auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

enum class ReadingContentSource(val wireValue: String) {
    TASK("task"),
    RECOGNIZED("recognized")
}

data class ReadingTarget(
    val literacyCharacterId: String,
    val targetType: String,
    val displayText: String,
    /** 当前字、词或句在该认字任务中的固定顺序，仅用于本地练习次数隔离。 */
    val itemOrder: Int = 0,
    val sentenceText: String? = null,
    // 词组朗读时指定本轮要评测的一个词；云端会校验它确实属于该识字任务。
    val wordText: String? = null,
    /** 内容来自认字任务或独立的已认识字表。 */
    val contentSource: ReadingContentSource = ReadingContentSource.TASK,
    /**
     * 已认识字按入库日期分组后的主字朗读次数；词语仍使用既定的一次规则。
     * null 表示使用默认规则，避免影响待认识字和其他已有调用方。
     */
    val characterRequiredReadings: Int? = null,
    /** 单字点读时的“XX的X”语境短语；为空时回退 displayText 裸单字。 */
    val pointReadText: String? = null
) {
    /** 返回点读播放与本地缓存使用的实际朗读文本。 */
    fun pointReadSpokenText(): String =
        pointReadText?.trim()?.takeIf { it.isNotEmpty() } ?: displayText
}

private val POINT_READ_WORD_SPLIT_REGEX = Regex("[，,、\\s]+")
private val POINT_READ_CJK_REGEX = Regex("[\\u4E00-\\u9FFF]")

/** 从词条列表中提取第 1 个包含汉字的有效词，用于单字点读“XX的X”语境拼读。 */
internal fun extractFirstValidPointReadWord(words: List<LiteracyExample>): String? {
    for (example in words) {
        val trimmed = example.text.trim()
        if (trimmed.isEmpty()) continue
        val firstSegment = trimmed.split(POINT_READ_WORD_SPLIT_REGEX)
            .firstOrNull { segment -> segment.isNotBlank() && POINT_READ_CJK_REGEX.containsMatchIn(segment) }
        if (firstSegment != null) return firstSegment
    }
    return null
}

/** 构建主字点读语境短语（如“朴素的朴”）；无有效词语时返回 null 以回退单字。 */
internal fun buildCharacterPointReadText(character: String, words: List<LiteracyExample>): String? {
    val normalizedChar = character.trim()
    if (normalizedChar.isEmpty()) return null
    val firstWord = extractFirstValidPointReadWord(words) ?: return null
    return "${firstWord}的$normalizedChar"
}

data class SynthesizedPointReadingAudio(
    val cacheKey: String,
    val mp3Bytes: ByteArray
)

/** 一份凭证可在有效期内用于多个字、词、句的腾讯实时评测。 */
data class TencentEvaluationCredentials(
    val appId: Int,
    val secretId: String,
    val secretKey: String,
    val token: String,
    /** 腾讯临时凭证的过期时间（Unix 秒），用于避免复用即将失效的预热结果。 */
    val expiresAtEpochSeconds: Long
)

data class HelpPronunciation(
    val character: String,
    val contextText: String
)

/** 当天已由云端确认的字、词、句朗读次数。 */
data class SyncedPracticeProgress(
    val contentSource: ReadingContentSource,
    val literacyCharacterId: String,
    val targetType: String,
    val itemOrder: Int,
    val correctReadings: Int,
    val resetAtMillis: Long? = null
) {
    fun syncKey(): String = listOf(
        contentSource.wireValue,
        literacyCharacterId,
        targetType,
        itemOrder.toString()
    ).joinToString("\u001F")
}

/** 云端确认的“撤销通过”快照行；需要在普通最大值合并前精确应用。 */
data class PracticeProgressSyncResult(
    val progress: List<SyncedPracticeProgress>,
    val resets: List<SyncedPracticeProgress>
)

data class GeneratedLiteracyTask(
    val character: String,
    val words: List<GeneratedLiteracyExample>,
    val sentence: GeneratedLiteracyExample
)

/** 智能生成和人工确认阶段使用的词、句及其逐字拼音。 */
data class GeneratedLiteracyExample(val text: String)

/** 由服务端按已授权内容和已就绪音素资产组装的腾讯评测参数。 */
data class PreparedEvaluation(val refText: String, val textMode: Int)

enum class CloudReadingDecision {
    PASS,
    TRIGGER_WORD_RECHECK,
    FAIL_RETRY_FULL,
    RETRY_NEUTRAL
}

data class RecheckSegment(
    val text: String,
    /** 在目标文本汉字序列中的起止位置（不含标点）。 */
    val startIndex: Int,
    val endIndex: Int,
    val suspectChars: List<String>
)

data class CloudReadingEvaluationResult(
    val decision: CloudReadingDecision,
    /** 已映射到当前展示文本（含标点）中的字符索引集合。 */
    val wrongCharacterIndexes: Set<Int>,
    val recheckSegments: List<RecheckSegment>,
    val userMessage: String,
    val heardText: String = "",
    val heardPinyin: List<String> = emptyList(),
    val reasons: List<String> = emptyList(),
    val latencyMs: Int = 0
)

data class LiteracyTasksPreview(
    val tasks: List<GeneratedLiteracyTask>,
    val knownCharacters: List<String>,
    val skippedExistingCharacters: List<String>,
    val skippedRecognizedCharacters: List<String>
)

data class SavedLiteracyTasks(
    val createdCharacters: List<String>,
    val knownCharacters: List<String>,
    val skippedExistingCharacters: List<String>,
    val skippedRecognizedCharacters: List<String>
)

@HiltViewModel
class ReadingEvaluationViewModel @Inject constructor(
    private val supabase: SupabaseClient,
    private val sessionRecoveryCoordinator: SessionRecoveryCoordinator,
    private val practiceProgressRemoteDataSource: LiteracyPracticeProgressRemoteDataSource
) : ViewModel() {
    private val auth get() = supabase.pluginManager.getPlugin(Auth)
    private val json = Json { ignoreUnknownKeys = true }
    private val credentialMutex = Mutex()
    private var credentialCache: TencentEvaluationCredentials? = null
    private var pendingCredential: CompletableDeferred<Result<TencentEvaluationCredentials>>? = null
    @Volatile
    private var cachedEvalMode: String? = null
    private var evaluationCacheScope: EvaluationCacheScope? = null
    private val preparedEvaluations = mutableMapOf<String, PreparedEvaluation>()
    private val pendingPreparedEvaluations = mutableMapOf<String, CompletableDeferred<Result<PreparedEvaluation>>>()
    private val pointReadMutex = Mutex()
    private val pendingPointReadAudio = mutableMapOf<String, CompletableDeferred<Result<SynthesizedPointReadingAudio>>>()
    private var pointReadPrefetchJob: Job? = null

    /**
     * 评测准备参数仅在当天、当前孩子、当前首页数据批次内存活。
     * 不落盘，因此进程重启或次日均不会复用旧的词句音素参数。
     */
    fun beginDailyEvaluationCache(childId: String, homeBatchId: String) {
        val scope = EvaluationCacheScope(childId, homeBatchId, chinaToday())
        if (evaluationCacheScope != scope) {
            evaluationCacheScope = scope
            preparedEvaluations.clear()
            pendingPreparedEvaluations.clear()
        }
    }

    fun invalidateEvaluationCacheForCharacter(literacyCharacterId: String) {
        val keys = preparedEvaluations.keys.filter { it.contains("|$literacyCharacterId|") }
        keys.forEach(preparedEvaluations::remove)
    }

    /** 查询云端评测引擎开关（blind_llm / legacy_soe），默认 blind_llm；失败时静默沿用 blind_llm。 */
    suspend fun resolveReadingEvalMode(): String {
        cachedEvalMode?.let { return it }
        val resolved = runCatching {
            val response = request(
                body = """{"action":"get_reading_eval_config"}""",
                readTimeoutMillis = 3_000,
                connectTimeoutMillis = 3_000
            )
            val mode = response["mode"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()
            val engine = response["engine"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val promptVersion = response["promptVersion"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val effective = if (mode == "legacy_soe") "legacy_soe" else "blind_llm"
            Log.i("ReadingEvaluation", "config mode=$effective engine=$engine promptVersion=$promptVersion")
            effective
        }.getOrElse { error ->
            Log.w("ReadingEvaluation", "config fallback mode=blind_llm err=${error.message}")
            "blind_llm"
        }
        cachedEvalMode = resolved
        return resolved
    }

    /**
     * 云端无锚定音频大模型评测（选项 C）：
     * - 任何超时、网络异常、429 限流或 Schema 异常均归一为 RETRY_NEUTRAL（不判错、不扣星、绝不自动放行）。
     */
    suspend fun evaluateReadingAudio(
        target: ReadingTarget,
        wavBytes: ByteArray,
        audioDurationMs: Int,
        recheckSegment: String? = null
    ): CloudReadingEvaluationResult {
        val isFullSentence = target.targetType == "sentence" && recheckSegment.isNullOrBlank()
        val readTimeout = if (isFullSentence) SENTENCE_AUDIO_EVAL_TIMEOUT_MILLIS else WORD_AUDIO_EVAL_TIMEOUT_MILLIS
        val audioBase64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val attemptId = java.util.UUID.randomUUID().toString()
        val body = buildJsonObject {
            put("action", "evaluate_reading_audio")
            put("literacyCharacterId", target.literacyCharacterId)
            put("contentSource", target.contentSource.wireValue)
            put("targetType", target.targetType)
            put("itemOrder", target.itemOrder)
            put("attemptId", attemptId)
            put("audioBase64", audioBase64)
            put("audioDurationMs", audioDurationMs)
            target.wordText?.let { put("wordText", it) }
            target.sentenceText?.let { put("sentenceText", it) }
            recheckSegment?.takeIf { it.isNotBlank() }?.let { put("recheckSegment", it) }
        }.toString()

        val startedAt = System.currentTimeMillis()
        return runCatching {
            val response = request(
                body = body,
                readTimeoutMillis = readTimeout,
                connectTimeoutMillis = 3_000
            )
            val parsed = parseCloudReadingEvaluationResult(response, target.displayText, recheckSegment)
            val totalMs = System.currentTimeMillis() - startedAt
            Log.i(
                "ReadingEvaluation",
                "cloud result targetType=${target.targetType} target=${target.displayText} recheck=${recheckSegment ?: "-"} " +
                    "decision=${parsed.decision} heardText=${parsed.heardText} heardPinyin=${parsed.heardPinyin} " +
                    "wrong=${parsed.wrongCharacterIndexes} recheckOut=${parsed.recheckSegments.map { it.text }} " +
                    "reasons=${parsed.reasons} serverMs=${parsed.latencyMs} totalMs=$totalMs wavBytes=${wavBytes.size}"
            )
            parsed
        }.getOrElse { error ->
            val totalMs = System.currentTimeMillis() - startedAt
            Log.w(
                "ReadingEvaluation",
                "cloud error targetType=${target.targetType} target=${target.displayText} recheck=${recheckSegment ?: "-"} " +
                    "totalMs=$totalMs wavBytes=${wavBytes.size} err=${error.javaClass.simpleName}:${error.message}"
            )
            CloudReadingEvaluationResult(
                decision = CloudReadingDecision.RETRY_NEUTRAL,
                wrongCharacterIndexes = emptySet(),
                recheckSegments = emptyList(),
                userMessage = "没听清，请再读一遍",
                reasons = listOf("client_network_or_timeout")
            )
        }
    }

    /** 主字的 TEXT_MODE=0 参考文本完全由客户端决定，无需网络准备。 */
    fun prepareCharacterEvaluation(target: ReadingTarget, remainingReadings: Int): PreparedEvaluation =
        PreparedEvaluation(
            refText = target.displayText.repeat(remainingReadings.coerceAtLeast(1)),
            textMode = 0
        )

    /** 词句预取：相同请求合并，且最多并发 3 个，避免打开弹层时拥塞网络。 */
    fun prefetchWordAndSentenceEvaluations(targets: List<ReadingTarget>) {
        val scope = evaluationCacheScope ?: return
        viewModelScope.launch {
            val semaphore = Semaphore(3)
            coroutineScope {
                targets
                    .filter { it.targetType == "word" || it.targetType == "sentence" }
                    .map { target -> async { semaphore.withPermit { prepareCachedEvaluation(target, scope) } } }
                    .awaitAll()
            }
        }
    }

    /**
     * 进入认字页时只领取一份短期凭证。字、词、句的参考文本来自当前页面已加载的
     * 教学数据；真正录音时仍各自向腾讯发起独立评测。
     */
    suspend fun beginPageCredentials(): Result<TencentEvaluationCredentials> {
        credentialMutex.withLock { credentialCache = null }
        return credentialsForEvaluation()
    }

    /** 剩余有效期不足 5 分钟即刷新，即从签发起最多约 25 分钟复用旧凭证。 */
    suspend fun credentialsForEvaluation(): Result<TencentEvaluationCredentials> {
        val now = System.currentTimeMillis() / 1_000
        var requestOwner = false
        val deferred = credentialMutex.withLock {
            credentialCache?.takeIf { it.expiresAtEpochSeconds > now + CREDENTIAL_REFRESH_WINDOW_SECONDS }
                ?.let { return Result.success(it) }
            credentialCache = null
            pendingCredential ?: CompletableDeferred<Result<TencentEvaluationCredentials>>().also {
                pendingCredential = it
                requestOwner = true
            }
        }

        if (!requestOwner) return deferred.await()

        val result = issueCredentials()
        credentialMutex.withLock {
            if (result.isSuccess) credentialCache = result.getOrThrow()
            pendingCredential = null
        }
        deferred.complete(result)
        return result
    }

    private suspend fun issueCredentials(): Result<TencentEvaluationCredentials> = runCatching {
        val response = request(
            """{"action":"issue_credentials"}"""
        ).jsonObject
        val credentials = response.requiredObject("credentials")
        TencentEvaluationCredentials(
            appId = response.requiredString("appId").toInt(),
            secretId = credentials.requiredString("secretId"),
            secretKey = credentials.requiredString("secretKey"),
            token = credentials.requiredString("token"),
            expiresAtEpochSeconds = credentials.requiredString("expiredTime").toLong()
        ).also { Log.d("ReadingEvaluation", "已领取认字页通用评测凭证") }
    }

    suspend fun recordHelpRequest(target: ReadingTarget, character: Char, characterIndex: Int): Result<HelpPronunciation> = runCatching {
        val response = request(
            """{"action":"record_help_request","literacyCharacterId":"${target.literacyCharacterId.jsonEscape()}","targetType":"${target.targetType.jsonEscape()}","contentSource":"${target.contentSource.wireValue}","character":"${character.toString().jsonEscape()}","characterIndex":$characterIndex${target.sentenceText?.let { ",\"sentenceText\":\"${it.jsonEscape()}\"" }.orEmpty()}${target.wordText?.let { ",\"wordText\":\"${it.jsonEscape()}\"" }.orEmpty()}}"""
        )
        val help = response.requiredObject("help")
        HelpPronunciation(
            character = help.requiredString("character"),
            contextText = help.requiredString("contextText")
        )
    }

    /**
     * 按需调用百炼 Qwen-Audio-TTS 实时合成单字/词语/句子 MP3；
     * 同一内容正在预缓存或点读时合并在途请求，避免重复扣费。
     */
    suspend fun synthesizePointReadingAudio(
        target: ReadingTarget,
        spokenText: String
    ): Result<SynthesizedPointReadingAudio> {
        val normalizedText = spokenText.trim()
        val dedupKey = "${target.targetType}|$normalizedText"
        var isOwner = false
        val deferred = pointReadMutex.withLock {
            pendingPointReadAudio[dedupKey]?.let { return@withLock it }
            CompletableDeferred<Result<SynthesizedPointReadingAudio>>().also {
                pendingPointReadAudio[dedupKey] = it
                isOwner = true
            }
        }
        if (!isOwner) return deferred.await()

        val result = runCatching {
            val body = buildJsonObject {
                put("action", "synthesize_literacy_audio")
                put("literacyCharacterId", target.literacyCharacterId)
                put("contentSource", target.contentSource.wireValue)
                put("targetType", target.targetType)
                target.wordText?.let { put("wordText", it) }
                target.sentenceText?.let { put("sentenceText", it) }
                if (target.targetType == "word" && normalizedText.isNotEmpty() && normalizedText != target.displayText) {
                    put("clickedText", normalizedText)
                }
            }.toString()
            val response = request(
                body = body,
                readTimeoutMillis = POINT_READ_TTS_TIMEOUT_MILLIS,
                connectTimeoutMillis = 5_000
            )
            val cacheKey = response.requiredString("cacheKey")
            val audioBase64 = response.requiredString("audioBase64")
            val mp3Bytes = Base64.decode(audioBase64, Base64.DEFAULT)
            check(LiteracyAudioCache.isValidMp3(mp3Bytes)) { "服务端返回无效的 MP3 数据" }
            SynthesizedPointReadingAudio(cacheKey = cacheKey, mp3Bytes = mp3Bytes)
        }
        pointReadMutex.withLock {
            pendingPointReadAudio.remove(dedupKey)
        }
        deferred.complete(result)
        return result
    }

    /** 进入首页/刷新列表后低并发静默预缓存当天字词句，保障首次长按接近零延迟。 */
    fun prefetchPointReadingAudio(targets: List<ReadingTarget>, cache: LiteracyAudioCache) {
        pointReadPrefetchJob?.cancel()
        val pending = targets
            .distinctBy { "${it.targetType}|${it.pointReadSpokenText().trim()}" }
            .filter { cache.cachedFileForTarget(it.targetType, it.pointReadSpokenText()) == null }
        if (pending.isEmpty()) return

        pointReadPrefetchJob = viewModelScope.launch {
            val semaphore = Semaphore(3)
            coroutineScope {
                pending.map { target ->
                    async {
                        val spokenText = target.pointReadSpokenText()
                        semaphore.withPermit {
                            if (cache.cachedFileForTarget(target.targetType, spokenText) != null) {
                                return@withPermit
                            }
                            synthesizePointReadingAudio(target, spokenText)
                                .onSuccess { synthesized ->
                                    runCatching { cache.put(synthesized.cacheKey, synthesized.mp3Bytes) }
                                }
                                .onFailure { error ->
                                    Log.d("LiteracyAudio", "静默预缓存跳过 $spokenText: ${error.message}")
                                }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    /** 诊断旁路发送摘要与受限的腾讯原始评测 JSON；调用者不等待其结果来决定星级。 */
    suspend fun recordFailedDiagnostic(target: ReadingTarget, attemptId: String, indexes: Set<Int>,
                                       textMode: Int, evaluationLength: Int, words: JsonArray,
                                       reasons: List<String>, rawEvaluation: JsonObject?,
                                       rawEvaluationStatus: String): Result<Unit> = runCatching {
        val body = buildJsonObject {
            put("action", "record_failed_reading_diagnostic")
            put("attemptId", attemptId)
            put("literacyCharacterId", target.literacyCharacterId)
            put("targetType", target.targetType)
            put("contentSource", target.contentSource.wireValue)
            put("itemOrder", target.itemOrder)
            target.wordText?.let { put("wordText", it) }
            target.sentenceText?.let { put("sentenceText", it) }
            put("wrongCharacterIndexes", JsonArray(indexes.sorted().map(::JsonPrimitive)))
            put("failureReason", JsonArray(reasons.map(::JsonPrimitive)))
            put("textMode", textMode)
            put("evaluationTextLength", evaluationLength)
            put("words", words)
            put("rawEvaluationStatus", rawEvaluationStatus)
            rawEvaluation?.let { put("rawEvaluation", it) }
        }
        request(body.toString(), readTimeoutMillis = 5_000)
        Unit
    }.onFailure { Log.w("ReadingEvaluation", "诊断上报失败：${it.javaClass.simpleName}") }

    /** 首页加载时读取同一绑定码在其他设备产生的当天朗读进度。 */
    suspend fun loadPracticeProgress(): Result<PracticeProgressSyncResult> =
        practiceProgressRemoteDataSource.loadPracticeProgress()

    /**
     * 后台写入当天的累计次数。服务端按最大值合并，因此多设备并发上传不会使星数倒退。
     */
    suspend fun syncPracticeProgress(target: ReadingTarget, correctReadings: Int): Result<Int> =
        practiceProgressRemoteDataSource.syncPracticeProgress(target, correctReadings)

    /**
     * 家长点击“通过”时，先把点击前的字词句星级交给可信服务端写入审计表。
     * 只有请求成功，界面才会将本地星星补满。
     */
    suspend fun recordParentPass(
        literacyCharacterId: String,
        contentSource: ReadingContentSource,
        starSnapshot: ParentPassStarSnapshot
    ): Result<Unit> = runCatching {
        val serializedSnapshot = json.encodeToString(ParentPassStarSnapshot.serializer(), starSnapshot)
        request(
            """{"action":"record_parent_pass","progressDate":"${chinaToday()}","literacyCharacterId":"${literacyCharacterId.jsonEscape()}","contentSource":"${contentSource.wireValue}","starSnapshot":$serializedSnapshot}"""
        )
        Unit
    }

    /** 服务端会按记录的补星前快照恢复当天共享进度，并保留审计记录的撤销标记。 */
    suspend fun undoParentPass(recordId: String): Result<Unit> = runCatching {
        request("""{"action":"undo_parent_pass","recordId":"${recordId.jsonEscape()}"}""")
        Unit
    }

    /** 通过记录仅能由云函数按当前登录孩子的身份删除，客户端不直接写审计表。 */
    suspend fun deleteParentPass(recordId: String): Result<Unit> = runCatching {
        request("""{"action":"delete_parent_pass","recordId":"${recordId.jsonEscape()}"}""")
        Unit
    }

    /** 清空也由云函数按当前登录孩子的 child_id 限定，绝不会影响同家庭的其它孩子。 */
    suspend fun clearParentPassRecords(): Result<Unit> = runCatching {
        request("""{"action":"clear_parent_pass_records"}""")
        Unit
    }

    /**
     * 当前认字任务的所有本地练习次数达标后，按是否点读过主字决定收录位置。
     * 云函数负责确认任务归属、去重及写入 learned_at，客户端不直接写 Supabase。
     */
    suspend fun completeLiteracyCharacter(
        literacyCharacterId: String,
        hasCharacterAudioPointRead: Boolean
    ): Result<Unit> = runCatching {
        request(
            """{"action":"complete_literacy_character","progressDate":"${chinaToday()}","literacyCharacterId":"${literacyCharacterId.jsonEscape()}","hasCharacterAudioPointRead":$hasCharacterAudioPointRead}"""
        )
        Unit
    }

    /**
     * 将一条“已认识的字”转入字库。云函数在写入字库成功后才删除该条字、词、句数据。
     */
    suspend fun archiveRecognizedCharacter(recognizedCharacterId: String): Result<Unit> = runCatching {
        request(
            """{"action":"archive_recognized_character","recognizedCharacterId":"${recognizedCharacterId.jsonEscape()}"}"""
        )
        Unit
    }

    suspend fun prepareEvaluation(target: ReadingTarget, repeatCount: Int = 1): Result<PreparedEvaluation> = runCatching {
        val response = request(
            """{"action":"prepare_evaluation","literacyCharacterId":"${target.literacyCharacterId.jsonEscape()}","targetType":"${target.targetType.jsonEscape()}","contentSource":"${target.contentSource.wireValue}","repeatCount":$repeatCount${target.sentenceText?.let { ",\"sentenceText\":\"${it.jsonEscape()}\"" }.orEmpty()}${target.wordText?.let { ",\"wordText\":\"${it.jsonEscape()}\"" }.orEmpty()}}"""
        ).requiredObject("evaluation")
        PreparedEvaluation(response.requiredString("refText"), response.requiredString("textMode").toInt())
    }

    suspend fun prepareCachedEvaluation(target: ReadingTarget): Result<PreparedEvaluation> =
        prepareCachedEvaluation(target, evaluationCacheScope)

    private suspend fun prepareCachedEvaluation(
        target: ReadingTarget,
        expectedScope: EvaluationCacheScope?
    ): Result<PreparedEvaluation> {
        if (target.targetType == "character") return Result.success(prepareCharacterEvaluation(target, 1))
        if (evaluationCacheScope?.date != chinaToday()) {
            // 应用跨午夜仍在前台时，也不能让旧 map 留作后续可复用数据。
            evaluationCacheScope = null
            preparedEvaluations.clear()
            synchronized(pendingPreparedEvaluations) { pendingPreparedEvaluations.clear() }
        }
        val scope = expectedScope ?: return prepareEvaluation(target)
        // 午夜切换后绝不把前一天仍在执行的请求结果写回新缓存。
        if (scope.date != chinaToday() || scope != evaluationCacheScope) return prepareEvaluation(target)
        val key = target.evaluationCacheKey()
        preparedEvaluations[key]?.let { return Result.success(it) }
        var owner = false
        val deferred = synchronized(pendingPreparedEvaluations) {
            preparedEvaluations[key]?.let { return Result.success(it) }
            pendingPreparedEvaluations[key] ?: CompletableDeferred<Result<PreparedEvaluation>>().also {
                pendingPreparedEvaluations[key] = it
                owner = true
            }
        }
        if (!owner) return deferred.await()
        val result = prepareEvaluation(target)
        synchronized(pendingPreparedEvaluations) {
            if (result.isSuccess && evaluationCacheScope == scope && scope.date == chinaToday()) {
                preparedEvaluations[key] = result.getOrThrow()
            }
            pendingPreparedEvaluations.remove(key)
        }
        deferred.complete(result)
        return result
    }

    /** 只生成可编辑预览，不会向 Supabase 写入任何待认识任务。 */
    suspend fun previewLiteracyTasks(characters: String): Result<LiteracyTasksPreview> =
        previewLiteracyTasksRequest("""{"action":"preview_literacy_tasks","characters":"${characters.jsonEscape()}"}""")

    suspend fun previewHelpedCharacter(helpRequestId: String): Result<LiteracyTasksPreview> =
        previewLiteracyTasksRequest("""{"action":"preview_helped_character","helpRequestId":"${helpRequestId.jsonEscape()}"}""")

    suspend fun checkHelpedCharacter(helpRequestId: String): Result<Boolean> = runCatching {
        val response = request("""{"action":"check_helped_character","helpRequestId":"${helpRequestId.jsonEscape()}"}""")
        response.requiredObject("helpedCharacter")["alreadyRecognized"]?.jsonPrimitive?.booleanOrNull
            ?: error("云函数缺少已认识状态")
    }

    private suspend fun previewLiteracyTasksRequest(body: String): Result<LiteracyTasksPreview> = runCatching {
        val response = request(
            body,
            readTimeoutMillis = LITERACY_GENERATION_READ_TIMEOUT_MILLIS
        )
        val preview = response.requiredObject("preview")
        val tasks = preview["tasks"]
            ?.jsonArray
            ?.map { item ->
                val task = item.jsonObject
                GeneratedLiteracyTask(
                    character = task.requiredString("character"),
                    words = task["words"]?.jsonArray?.mapNotNull { item ->
                        item.jsonObjectOrNull()?.toGeneratedLiteracyExample()
                    }.orEmpty(),
                    sentence = task.requiredObject("sentence").toGeneratedLiteracyExample()
                )
            }
            .orEmpty()
        val knownCharacters = preview["knownCharacters"]
            ?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            .orEmpty()
        val skippedExistingCharacters = preview["skippedExistingCharacters"]
            ?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            .orEmpty()
        val skippedRecognizedCharacters = preview["skippedRecognizedCharacters"]
            ?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            .orEmpty()
        LiteracyTasksPreview(tasks, knownCharacters, skippedExistingCharacters, skippedRecognizedCharacters)
    }

    /** 家长确认或修改预览后，服务端校验内容及最新字库，再写入待认识任务。 */
    suspend fun saveLiteracyTasks(
        characters: String,
        tasks: List<GeneratedLiteracyTask>
    ): Result<SavedLiteracyTasks> = saveGeneratedLiteracyTasks(
        action = "save_literacy_tasks",
        characters = characters,
        tasks = tasks
    )

    /**
     * 智能添加的“已认识”入口。服务端会先创建根任务，再在同一数据库事务内强制
     * 迁移为已认识字；客户端不传点读状态，因此不会误写入字库。
     */
    suspend fun saveRecognizedLiteracyTasks(
        characters: String,
        tasks: List<GeneratedLiteracyTask>,
        recognizedDate: LocalDate? = null
    ): Result<SavedLiteracyTasks> = saveGeneratedLiteracyTasks(
        action = "save_recognized_literacy_tasks",
        characters = characters,
        tasks = tasks,
        recognizedDate = recognizedDate
    )

    suspend fun saveHelpedCharacter(
        helpRequestId: String,
        character: String,
        tasks: List<GeneratedLiteracyTask>,
        recognizedDate: LocalDate? = null
    ): Result<SavedLiteracyTasks> = saveGeneratedLiteracyTasks(
        action = "save_helped_character",
        characters = character,
        tasks = tasks,
        helpRequestId = helpRequestId,
        recognizedDate = recognizedDate
    ).mapCatching { saved ->
        check(character in saved.createdCharacters || character in saved.skippedRecognizedCharacters) {
            "目标字未加入已认识，请重试"
        }
        saved
    }

    private suspend fun saveGeneratedLiteracyTasks(
        action: String,
        characters: String,
        tasks: List<GeneratedLiteracyTask>,
        helpRequestId: String? = null,
        recognizedDate: LocalDate? = null
    ): Result<SavedLiteracyTasks> = runCatching {
        val serializedTasks = tasks.joinToString(prefix = "[", postfix = "]") { task ->
            val words = task.words.joinToString(prefix = "[", postfix = "]") { word ->
                word.toRequestJson()
            }
            """{"character":"${task.character.jsonEscape()}","words":$words,"sentence":${task.sentence.toRequestJson()}}"""
        }
        val recognizedDateField = recognizedDate?.let { ""","recognizedDate":"${it.toString().jsonEscape()}"""" }.orEmpty()
        val response = request(
            """{"action":"$action","characters":"${characters.jsonEscape()}","items":$serializedTasks${helpRequestId?.let { ",\"helpRequestId\":\"${it.jsonEscape()}\"" }.orEmpty()}$recognizedDateField}"""
        )
        val generated = response.requiredObject("generated")
        val createdCharacters = generated["created"]
            ?.jsonArray
            ?.mapNotNull { it.jsonObject["character"]?.jsonPrimitive?.content }
            .orEmpty()
        val knownCharacters = generated["knownCharacters"]
            ?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            .orEmpty()
        val skippedExistingCharacters = generated["skippedExistingCharacters"]
            ?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            .orEmpty()
        val skippedRecognizedCharacters = generated["skippedRecognizedCharacters"]
            ?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            .orEmpty()
        SavedLiteracyTasks(createdCharacters, knownCharacters, skippedExistingCharacters, skippedRecognizedCharacters)
    }

    private suspend fun request(
        body: String,
        readTimeoutMillis: Int = DEFAULT_READ_TIMEOUT_MILLIS,
        connectTimeoutMillis: Int = 10_000
    ): JsonObject = withContext(Dispatchers.IO) {
        ScfKeepAliveController.shared.onRealServerRequest()
        val accessToken = auth.currentSessionOrNull()?.accessToken
            ?: run {
                sessionRecoveryCoordinator.requireRecovery()
                error("登录凭证需要恢复")
            }
        val connection = (URL(FUNCTION_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMillis
            readTimeout = readTimeoutMillis
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val responseText = (if (status in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        val result = json.parseToJsonElement(responseText).jsonObject
        if (status !in 200..299) error(result["error"]?.jsonPrimitive?.content ?: "云函数请求失败（$status）")
        result
    }

    private fun JsonObject.requiredObject(name: String) = this[name]?.jsonObject ?: error("云函数缺少 $name")
    private fun JsonObject.requiredString(name: String) = this[name]?.jsonPrimitive?.content ?: error("云函数缺少 $name")

    private companion object {
        // 函数 URL 不是密钥；腾讯密钥仅由云函数下发短期 STS 凭证。
        const val FUNCTION_URL = "https://1255826305-i7udpf1i9o.ap-beijing.tencentscf.com"
        const val CREDENTIAL_REFRESH_WINDOW_SECONDS = 5 * 60L
        const val DEFAULT_READ_TIMEOUT_MILLIS = 15_000
        const val POINT_READ_TTS_TIMEOUT_MILLIS = 8_000
        const val WORD_AUDIO_EVAL_TIMEOUT_MILLIS = 4_000
        const val SENTENCE_AUDIO_EVAL_TIMEOUT_MILLIS = 6_000
        // SCF 的执行上限为 90 秒；额外保留 10 秒给网络传输和响应回传。
        const val LITERACY_GENERATION_READ_TIMEOUT_MILLIS = 100_000
    }
}

private fun JsonElement.jsonObjectOrNull(): JsonObject? = this as? JsonObject

private fun JsonObject.toGeneratedLiteracyExample() = GeneratedLiteracyExample(
    text = this["text"]?.jsonPrimitive?.content ?: error("生成内容缺少 text")
)

private fun GeneratedLiteracyExample.toRequestJson(): String {
    return """{"text":"${text.jsonEscape()}"}"""
}

private fun String.jsonEscape(): String = buildString {
    this@jsonEscape.forEach { character ->
        when (character) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(character)
        }
    }
}

private data class EvaluationCacheScope(
    val childId: String,
    val homeBatchId: String,
    val date: String
)

private fun chinaToday(): String = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString()

/** 缓存键保留目标来源、任务、类型、位置与文本，防止同文内容串用评测参数。 */
private fun ReadingTarget.evaluationCacheKey(): String = listOf(
    contentSource.wireValue,
    literacyCharacterId,
    targetType,
    itemOrder.toString(),
    wordText ?: sentenceText ?: displayText
).joinToString("|")

internal fun mapChineseIndexesToDisplayIndexes(
    displayText: String,
    chineseIndexes: Collection<Int>
): Set<Int> {
    if (chineseIndexes.isEmpty()) return emptySet()
    val targetSet = chineseIndexes.toSet()
    val mapped = mutableSetOf<Int>()
    var chineseCursor = 0
    displayText.forEachIndexed { displayIndex, ch ->
        if (ch in '\u4e00'..'\u9fff') {
            if (chineseCursor in targetSet) {
                mapped += displayIndex
            }
            chineseCursor++
        }
    }
    return mapped
}

internal fun mapRecheckSegmentToDisplayIndexes(
    displayText: String,
    segment: RecheckSegment
): Set<Int> = mapChineseIndexesToDisplayIndexes(
    displayText = displayText,
    chineseIndexes = (segment.startIndex..segment.endIndex).toList()
)

internal fun parseCloudReadingEvaluationResult(
    response: JsonObject,
    targetDisplayText: String,
    recheckSegment: String? = null
): CloudReadingEvaluationResult {
    val decisionStr = response["decision"]?.jsonPrimitive?.contentOrNull?.trim()?.uppercase()
    val decision = when (decisionStr) {
        "PASS" -> CloudReadingDecision.PASS
        "TRIGGER_WORD_RECHECK" -> CloudReadingDecision.TRIGGER_WORD_RECHECK
        "FAIL_RETRY_FULL" -> CloudReadingDecision.FAIL_RETRY_FULL
        else -> CloudReadingDecision.RETRY_NEUTRAL
    }

    val rawWrongChineseIndexes = response["wrongCharacterIndexes"]?.jsonArray
        ?.mapNotNull { it.jsonPrimitive.intOrNull }
        .orEmpty()

    val mappedWrongIndexes = if (recheckSegment.isNullOrBlank()) {
        mapChineseIndexesToDisplayIndexes(targetDisplayText, rawWrongChineseIndexes)
    } else {
        // 局部补读失败时，把补读片段内的错误字索引映射回原句展示索引。
        val segmentStartInDisplay = targetDisplayText.indexOf(recheckSegment)
        if (segmentStartInDisplay >= 0) {
            mapChineseIndexesToDisplayIndexes(recheckSegment, rawWrongChineseIndexes)
                .map { segmentStartInDisplay + it }
                .toSet()
        } else {
            emptySet()
        }
    }

    val recheckSegments = response["recheckSegments"]?.jsonArray
        ?.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val text = obj["text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val startIdx = obj["startIndex"]?.jsonPrimitive?.intOrNull ?: 0
            val endIdx = obj["endIndex"]?.jsonPrimitive?.intOrNull ?: startIdx
            val suspects = obj["suspectChars"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            RecheckSegment(text = text, startIndex = startIdx, endIndex = endIdx, suspectChars = suspects)
        }.orEmpty()

    val reasons = response["reasons"]?.jsonArray
        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
        .orEmpty()

    val userMessage = response["userMessage"]?.jsonPrimitive?.contentOrNull
        ?.takeIf { it.isNotBlank() }
        ?: when (decision) {
            CloudReadingDecision.PASS -> "读对啦！"
            CloudReadingDecision.TRIGGER_WORD_RECHECK ->
                recheckSegments.firstOrNull()?.let { "把“${it.text}”再读一遍吧" } ?: "请再读一遍"
            CloudReadingDecision.FAIL_RETRY_FULL -> "有字没读准，再读一遍吧"
            CloudReadingDecision.RETRY_NEUTRAL -> "没听清，请再读一遍"
        }

    val heardObj = response["heardSummary"] as? JsonObject
    val heardText = heardObj?.get("text")?.jsonPrimitive?.contentOrNull.orEmpty()
    val heardPinyin = heardObj?.get("pinyin")?.jsonArray
        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
        .orEmpty()

    val latencyMs = response["latencyMs"]?.jsonPrimitive?.intOrNull ?: 0

    return CloudReadingEvaluationResult(
        decision = decision,
        wrongCharacterIndexes = mappedWrongIndexes,
        recheckSegments = recheckSegments,
        userMessage = userMessage,
        heardText = heardText,
        heardPinyin = heardPinyin,
        reasons = reasons,
        latencyMs = latencyMs
    )
}
