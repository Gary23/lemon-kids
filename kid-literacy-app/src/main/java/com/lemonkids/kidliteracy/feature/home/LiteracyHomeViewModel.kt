package com.lemonkids.kidliteracy.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.util.Log
import com.lemonkids.kidliteracy.feature.reading.LiteracyPracticeProgressRemoteDataSource
import com.lemonkids.kidliteracy.feature.reading.LiteracyPracticeProgressStoreFactory
import com.lemonkids.kidliteracy.feature.reading.PracticeProgressSyncResult
import com.lemonkids.kidliteracy.feature.reading.ReadingContentSource
import com.lemonkids.kidliteracy.feature.reading.ReadingTarget
import com.lemonkids.kidliteracy.feature.reading.practiceProgressKey
import com.lemonkids.kidliteracy.feature.reading.requiredCorrectReadings
import com.lemonkids.shared.model.ChildLiteracyCharacter
import com.lemonkids.shared.model.ChildLiteracySettings
import com.lemonkids.shared.model.LiteracySettingsRules
import com.lemonkids.shared.model.RecognizedCharacter
import com.lemonkids.shared.repository.ChildLiteracyCharacterRepository
import com.lemonkids.shared.repository.LiteracySettingsRepository
import com.lemonkids.shared.repository.RecognizedCharacterRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import javax.inject.Inject

data class LiteracyHomeUiState(
    val isLoading: Boolean = true,
    val groups: List<LiteracyCharacterGroup> = emptyList(),
    /** 每次成功刷新首页时递增，用于使仅内存的评测缓存准确失效。 */
    val dataVersion: Long = 0,
    /** 标记本次加载是否已合并云端当天朗读进度，避免组合层重复请求。 */
    val remotePracticeProgressSynced: Boolean = false
)

data class LiteracyCharacterGroup(
    val type: LiteracyGroupType,
    val groupNumber: Int,
    /** 已认识字分组覆盖的收录日期（中国时区，从近到远），待认识分组为空。 */
    val recognizedDates: List<LocalDate> = emptyList(),
    /** 待认识分组的当天任务快照日期；旧快照日期无效时为空。 */
    val taskDate: LocalDate? = null,
    /** 首页只展示汉字；完整认字数据用于进入字、词、句学习页。 */
    val characters: List<String>,
    /** 待认识分组进入学习页时所需的完整认字任务数据。 */
    val learningCharacters: List<ChildLiteracyCharacter> = emptyList(),
    /** 已认识分组进入学习页时所需的独立表数据。 */
    val recognizedCharacters: List<RecognizedCharacter> = emptyList(),
    /**
     * 已认识字复习时主字需要读对的次数。
     *
     * 首页按展示分组从近到远读 2、2、1 次；相邻日期可合并为同一展示组，
     * 待认识字仍固定沿用自身的三次规则。
     */
    val recognizedCharacterRequiredReadings: Int = 2,
    /** 当日任务完成后仍保留在原任务中的完成态。 */
    val completedCharacterIds: Set<String> = emptySet()
) {
    val isKnown: Boolean get() = type == LiteracyGroupType.KNOWN
    val canStartLearning: Boolean get() = learningCharacters.isNotEmpty() || recognizedCharacters.isNotEmpty()
}

enum class LiteracyGroupType { KNOWN, TO_LEARN }

internal fun LiteracyCharacterGroup.homeHeading(): String = if (isKnown) "已认识的字" else "待认识的字"

internal fun LiteracyCharacterGroup.homeDateLabel(): String? = if (isKnown) {
    recognizedDates.takeIf { it.isNotEmpty() }
        ?.joinToString(separator = " · ") { "${it.monthValue}月${it.dayOfMonth}日" }
        ?: "第${groupNumber}组"
} else {
    taskDate?.let { "${it.monthValue}月${it.dayOfMonth}日" }
}

@HiltViewModel
class LiteracyHomeViewModel @Inject constructor(
    private val characterRepository: ChildLiteracyCharacterRepository,
    private val recognizedCharacterRepository: RecognizedCharacterRepository,
    private val literacySettingsRepository: LiteracySettingsRepository,
    private val dailyTaskSnapshotStore: DailyLiteracyTaskSnapshotStore,
    private val dailyRecognizedGroupSnapshotStore: DailyRecognizedGroupSnapshotStore,
    private val practiceProgressRemoteDataSource: LiteracyPracticeProgressRemoteDataSource,
    private val practiceProgressStoreFactory: LiteracyPracticeProgressStoreFactory
) : ViewModel() {

    private val _uiState = MutableStateFlow(LiteracyHomeUiState())
    val uiState: StateFlow<LiteracyHomeUiState> = _uiState.asStateFlow()

    /** 并发刷新竞态防御：新加载开始前取消旧请求，避免旧结果晚返回覆盖新刷新。 */
    private var loadJob: Job? = null

    /**
     * “已认识的字”存库物理删除后，从今日已认识快照移除对应单字，保持未存库字的锁定分组结构。
     */
    fun onRecognizedCharacterArchived(childId: String, recognizedCharacterId: String) {
        dailyRecognizedGroupSnapshotStore.removeCharacter(childId, recognizedCharacterId)
    }

    /**
     * 每次回到首页或点击刷新都重新查询云端；当天待认识字由服务端共享快照固定。
     *
     * 每日每组字数（家长端配置，1～99，默认 6，严格次日北京时间 00:00 生效）在
     * 这里与主数据及当天共享朗读进度并发拉取：不做本地缓存、不加额外短超时，全部结果汇合后
     * 先确定生效字数，再按如下门控处理首页分组：
     * - 待认识 1 组：完全不受刷新重分组影响，保持当天服务端共享快照（及本地回退）。
     * - 已认识 3 组：先针对今日已有已认识快照合并云端进度（识别另一台 Pad 已读完或家长撤销）；
     *   若 3 个已认识分组中任意一组已有至少 1 个整字读完的字（主字达标且全部非空词达标），
     *   锁定保持当天已有分组不变（仅同步音频元数据），不再按日期重新分组；
     *   若 3 组均无任何读完的字（或今日尚无快照），则按最新收录日期与生效字数重新分组并落盘快照。
     */
    fun load(childId: String) {
        if (childId.isBlank()) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                // 参数获取时机：与已认识字、全部任务、服务端当天快照、当天朗读进度并发启动。
                // 待认识组由服务端 RPC 在同一事务内先读配置再选字，天然无竞态；
                // 已认识 3 组与离线回退在下方 await() 汇合后才使用这里的结果。
                val settingsResult = async { loadSettingsSafely(childId) }
                val recognizedResult = async { loadRecentRecognizedCharacters(childId) }
                val literacyResult = async { characterRepository.getCharacters(childId) }
                val remoteProgressResult = async { loadRemotePracticeProgressSafely() }
                // 将旧版本已有的本地当天快照作为首次升级时的候选，避免升级当天换题；
                // 服务端已有快照时它不会覆盖服务端结果。
                val localTodayTask = dailyTaskSnapshotStore.getToday(childId)
                val todayTaskResult = async {
                    characterRepository.getOrCreateTodayCharacters(
                        childId = childId,
                        preferredCharacterIds = localTodayTask?.characters.orEmpty().map { it.id }
                    )
                }
                val settings = settingsResult.await()
                val recognized = recognizedResult.await()
                val literacy = literacyResult.await()
                val todayTasks = todayTaskResult.await()
                val remoteProgress = remoteProgressResult.await().getOrNull()

                // 严格先于分组生成：先从服务端结果解析当日生效字数（非法值兜底 6），
                // 再把它传入已认识分组与离线回退，避免先按 6 渲染再二次重排。
                val effectiveGroupSize = LiteracySettingsRules.sanitizeGroupSize(
                    settings.getOrNull()?.effectiveGroupSize
                )

                todayTasks.onSuccess { tasks ->
                    Log.i(
                        DAILY_SNAPSHOT_LOG_TAG,
                        "当天任务快照已加载：${tasks.size} 个，其中 ${tasks.count { it.learnedAt != null }} 个已完成"
                    )
                }.onFailure { error ->
                    // 不阻塞离线使用，但必须保留原因，避免服务端快照失败后静默变更当天选字。
                    Log.w(DAILY_SNAPSHOT_LOG_TAG, "当天任务快照加载失败，已回退本机缓存", error)
                }

                if (recognized.isSuccess || literacy.isSuccess || todayTasks.isSuccess) {
                    val todayTask = if (todayTasks.isSuccess) {
                        todayTasks.getOrNull()
                            .orEmpty()
                            .takeIf { it.isNotEmpty() }
                            ?.let { dailyTaskSnapshotStore.replaceToday(childId, it) }
                    } else {
                        // 数据库快照暂时不可达时，保持原有本机当天任务，避免离线时换题；
                        // 无本机快照时按当日生效字数从候选字生成本地回退分组。
                        dailyTaskSnapshotStore.getOrCreate(
                            childId,
                            literacy.getOrNull().orEmpty().filterNot { it.isFullyLearned() },
                            maxCharacters = effectiveGroupSize
                        )
                    }
                    val pendingGroups = todayTask?.toLearningGroup().orEmpty()
                    val progressStore = practiceProgressStoreFactory.forChild(childId)
                    val existingKnownSnapshot = dailyRecognizedGroupSnapshotStore.getToday(childId)

                    // 在决定是否重新分组前，先针对既有已认识分组合并云端最新进度（含撤销通过），
                    // 确保跨 Pad 已读完状态能准确触发锁定或撤销解锁。
                    if (existingKnownSnapshot != null && remoteProgress != null) {
                        val existingTargets = existingKnownSnapshot.flatMap(LiteracyCharacterGroup::practiceTargetsForSync)
                        progressStore.applyRemoteProgressReset(
                            remoteProgress.resets.associate { it.syncKey() to it.correctReadings },
                            existingTargets
                        )
                        progressStore.mergeRemoteProgress(
                            remoteProgress.progress.associate { it.syncKey() to it.correctReadings },
                            existingTargets
                        )
                    }
                    val progressBeforeDecision = progressStore.snapshot()
                    val hasCompletedInSnapshot =
                        existingKnownSnapshot?.hasAnyCompletedRecognizedCharacter(progressBeforeDecision) == true

                    val knownGroups = if (existingKnownSnapshot != null && hasCompletedInSnapshot) {
                        // 任意已认识分组已有读完的字：锁定当天既有分组不变，不按日期重分组，
                        // 仅就地同步服务端最新音频 URL/版本元数据。
                        val refreshed = existingKnownSnapshot.refreshKnownAudioFrom(recognized.getOrNull())
                        if (refreshed != existingKnownSnapshot) {
                            dailyRecognizedGroupSnapshotStore.replaceToday(childId, refreshed)
                        }
                        refreshed
                    } else if (recognized.isSuccess) {
                        val recalculated = recognized.getOrNull().orEmpty().toKnownGroups(effectiveGroupSize)
                        if (recalculated.isNotEmpty()) {
                            dailyRecognizedGroupSnapshotStore.replaceToday(childId, recalculated)
                        } else {
                            dailyRecognizedGroupSnapshotStore.clearToday(childId)
                        }
                        recalculated
                    } else {
                        existingKnownSnapshot.orEmpty()
                    }

                    // 新字优先：孩子进入首页后先看到当天待认识的字，再看到复习字。
                    val finalGroups = pendingGroups + knownGroups
                    if (remoteProgress != null && finalGroups.isNotEmpty()) {
                        val finalTargets = finalGroups.flatMap(LiteracyCharacterGroup::practiceTargetsForSync)
                        progressStore.applyRemoteProgressReset(
                            remoteProgress.resets.associate { it.syncKey() to it.correctReadings },
                            finalTargets
                        )
                        progressStore.mergeRemoteProgress(
                            remoteProgress.progress.associate { it.syncKey() to it.correctReadings },
                            finalTargets
                        )
                    }

                    _uiState.value = LiteracyHomeUiState(
                        isLoading = false,
                        dataVersion = _uiState.value.dataVersion + 1,
                        groups = finalGroups,
                        remotePracticeProgressSynced = remoteProgress != null
                    )
                } else {
                    // 主数据源都不可用时，保留已展示的数据，避免请求失败清空首页。
                    _uiState.update { it.copy(isLoading = false) }
                }
            } catch (cancelled: CancellationException) {
                // 被更新的刷新取消时不复位 isLoading，由新请求继续接管加载状态。
                throw cancelled
            } finally {
                // 正常结束或任何非取消异常都必须结束加载动画，刷新按钮不会永久转圈。
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    private suspend fun loadRemotePracticeProgressSafely(): Result<PracticeProgressSyncResult> = try {
        practiceProgressRemoteDataSource.loadPracticeProgress()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w(DAILY_SNAPSHOT_LOG_TAG, "读取云端朗读进度失败，回退本地进度判断已认识分组状态", error)
        Result.failure(error)
    }

    /**
     * 无缓存、无额外短超时地读取当日生效字数。任何非取消异常（离线、网络慢、
     * 表未迁移、权限错误、解码失败等）只记日志并返回失败，由调用方兜底默认 6；
     * 绝不抛给首页、不触发 SessionRecoveryCoordinator、不中断其余并发任务。
     */
    private suspend fun loadSettingsSafely(childId: String): Result<ChildLiteracySettings> = try {
        literacySettingsRepository.getSettings(childId)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w(DAILY_SNAPSHOT_LOG_TAG, "认字参数设置读取失败，本次按默认每组 6 字展示", error)
        Result.failure(error)
    }

    /**
     * 取今天之前最近的收录日期，用于生成最多三组首页复习内容。
     *
     * 最多三组可能由六个日期两两合并而成；单日超过每组上限（家长端设置，默认 6）
     * 时会按上限拆分，未放下的字继续与更早日期组合。因此同一天收录的字必须完整
     * 保留，分页读取到第七个日期出现（或没有更多数据）才能确定前六个日期的字已
     * 全部拿到。这里的 6 是“日期个数”，与每组字数无关，不随家长端配置变化。
     */
    private suspend fun loadRecentRecognizedCharacters(childId: String): Result<List<RecognizedCharacter>> {
        val characters = mutableListOf<RecognizedCharacter>()
        var offset = 0L

        while (true) {
            val pageResult = recognizedCharacterRepository.getRecognizedCharacters(
                childId = childId,
                offset = offset,
                limit = RECOGNIZED_CHARACTER_PAGE_SIZE,
                recognizedBefore = todayStartInChina().toString()
            )
            val page = pageResult.getOrElse { return Result.failure(it) }
            characters += page

            val dates = characters.mapNotNull(RecognizedCharacter::recognizedDateInChina).distinct()
            if (dates.size > RECENT_RECOGNIZED_DATE_FETCH_LIMIT || page.size < RECOGNIZED_CHARACTER_PAGE_SIZE) {
                return Result.success(characters.filter { it.recognizedDateInChina() in dates.take(RECENT_RECOGNIZED_DATE_FETCH_LIMIT) })
            }
            offset += page.size
        }
    }
}

private fun ChildLiteracyCharacter.isFullyLearned(): Boolean = learnedAt != null

private fun todayStartInChina() = LocalDate.now(CHINA_ZONE).atStartOfDay(CHINA_ZONE).toInstant()

private val CHINA_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
private const val DAILY_SNAPSHOT_LOG_TAG = "LiteracyDailySnapshot"
private const val RECOGNIZED_CHARACTER_PAGE_SIZE = 100L
private const val RECENT_RECOGNIZED_GROUP_LIMIT = 3
// 为凑齐最多 3 组、每组最多合并 2 个日期而需要拉取的不同日期个数；与每组字数无关，保持 6 不变。
private const val RECENT_RECOGNIZED_DATE_FETCH_LIMIT = RECENT_RECOGNIZED_GROUP_LIMIT * 2

/**
 * 按家长端设置的当日生效字数生成最多 3 组已认识复习分组。
 *
 * 日期取值、倒序、单日拆分、相邻日期合并与 2/2/1 朗读门槛全部保持原规则，
 * 仅每组字数上限由入参决定；非法入参（<=0 或 >99）安全回退默认 6。
 */
internal fun List<RecognizedCharacter>.toKnownGroups(
    maxCharactersPerGroup: Int = LiteracySettingsRules.DEFAULT_GROUP_SIZE
): List<LiteracyCharacterGroup> {
    val effectiveLimit = LiteracySettingsRules.sanitizeGroupSize(maxCharactersPerGroup)
    val charactersByDate = mapNotNull { character ->
        character.recognizedDateInChina()?.let { date -> date to character }
    }
        .groupBy({ it.first }, { it.second })
        .entries
        .sortedByDescending { it.key }
    val groups = buildList {
        var dateIndex = 0
        var pending: KnownCharacterDateChunk? = null

        while (pending != null || dateIndex < charactersByDate.size) {
            val current = pending ?: charactersByDate[dateIndex].let { (date, characters) ->
                dateIndex += 1
                KnownCharacterDateChunk(date, characters)
            }

            if (current.characters.size >= effectiveLimit) {
                // 每个展示组最多 effectiveLimit 个字；同日未放下的字继续向更早日期递推。
                add(
                    KnownCharacterDateGroup(
                        dates = listOf(current.date),
                        characters = current.characters.take(effectiveLimit)
                    )
                )
                pending = current.characters
                    .drop(effectiveLimit)
                    .takeIf { it.isNotEmpty() }
                    ?.let {
                        KnownCharacterDateChunk(
                            date = current.date,
                            characters = it,
                            mustCombineWithPreviousDate = true
                        )
                    }
                continue
            }

            val previousDate = charactersByDate.getOrNull(dateIndex)
            if (previousDate == null) {
                add(KnownCharacterDateGroup(dates = listOf(current.date), characters = current.characters))
                pending = null
            } else if (current.mustCombineWithPreviousDate) {
                val previousCharactersToCombine = previousDate.value.take(
                    effectiveLimit - current.characters.size
                )
                add(
                    KnownCharacterDateGroup(
                        dates = listOf(current.date, previousDate.key),
                        characters = current.characters + previousCharactersToCombine
                    )
                )
                val previousCharactersRemaining = previousDate.value.drop(previousCharactersToCombine.size)
                dateIndex += 1
                pending = previousCharactersRemaining.takeIf { it.isNotEmpty() }?.let {
                    KnownCharacterDateChunk(
                        date = previousDate.key,
                        characters = it,
                        mustCombineWithPreviousDate = true
                    )
                }
            } else if (
                current.characters.size + previousDate.value.size <= effectiveLimit
            ) {
                add(
                    KnownCharacterDateGroup(
                        dates = listOf(current.date, previousDate.key),
                        characters = current.characters + previousDate.value
                    )
                )
                dateIndex += 1
                pending = null
            } else {
                add(KnownCharacterDateGroup(dates = listOf(current.date), characters = current.characters))
                pending = null
            }
        }
    }

    return groups.take(RECENT_RECOGNIZED_GROUP_LIMIT).mapIndexed { index, group ->
        LiteracyCharacterGroup(
            type = LiteracyGroupType.KNOWN,
            groupNumber = index + 1,
            recognizedDates = group.dates,
            characters = group.characters.map { it.character },
            recognizedCharacters = group.characters,
            recognizedCharacterRequiredReadings = if (index < 2) 2 else 1
        )
    }
}

private data class KnownCharacterDateGroup(
    val dates: List<LocalDate>,
    val characters: List<RecognizedCharacter>
)

private data class KnownCharacterDateChunk(
    val date: LocalDate,
    val characters: List<RecognizedCharacter>,
    val mustCombineWithPreviousDate: Boolean = false
)

/** Supabase 时间戳统一换算成中国日期；异常格式不应影响其余已认识字加载。 */
private fun RecognizedCharacter.recognizedDateInChina(): LocalDate? = recognizedAt?.let { value ->
    runCatching { OffsetDateTime.parse(value).atZoneSameInstant(CHINA_ZONE).toLocalDate() }
        .recoverCatching { LocalDate.parse(value.take(10)) }
        .getOrNull()
}

internal fun DailyLiteracyTaskSnapshot.toLearningGroup(): List<LiteracyCharacterGroup> =
    characters.takeIf { it.isNotEmpty() }?.let { characters ->
        listOf(
            LiteracyCharacterGroup(
                type = LiteracyGroupType.TO_LEARN,
                groupNumber = 1,
                taskDate = runCatching { LocalDate.parse(date) }.getOrNull(),
                characters = characters.map { it.character },
                learningCharacters = characters,
                completedCharacterIds = completedCharacterIds
            )
        )
    }.orEmpty()

/** 返回待认识单字需要参与进度同步和读完判定的练习目标（字、词、句）。 */
internal fun ChildLiteracyCharacter.pendingPracticeTargets(): List<ReadingTarget> = buildList {
    add(ReadingTarget(id, "character", character, audioUrl = characterAudioUrl, audioVersion = characterAudioVersion))
    words.forEachIndexed { index, example ->
        example.text.takeIf { it.isNotBlank() }?.let { text ->
            add(ReadingTarget(id, "word", text, audioUrl = example.audioUrl, audioVersion = example.audioVersion, itemOrder = index, wordText = text))
        }
    }
    sentences.forEachIndexed { index, example ->
        example.text.takeIf { it.isNotBlank() }?.let { text ->
            add(ReadingTarget(id, "sentence", text, audioUrl = example.audioUrl, audioVersion = example.audioVersion, itemOrder = index, sentenceText = text))
        }
    }
}

/** 返回已认识复习单字的练习目标（仅主字与全部非空词语，与首页变绿口径一致）。 */
internal fun RecognizedCharacter.recognizedPracticeTargets(characterRequiredReadings: Int): List<ReadingTarget> = buildList {
    add(
        ReadingTarget(
            literacyCharacterId = id,
            targetType = "character",
            displayText = character,
            audioUrl = characterAudioUrl,
            audioVersion = characterAudioVersion,
            contentSource = ReadingContentSource.RECOGNIZED,
            characterRequiredReadings = characterRequiredReadings
        )
    )
    words.forEachIndexed { index, example ->
        example.text.takeIf { it.isNotBlank() }?.let { text ->
            add(
                ReadingTarget(
                    literacyCharacterId = id,
                    targetType = "word",
                    displayText = text,
                    audioUrl = example.audioUrl,
                    audioVersion = example.audioVersion,
                    itemOrder = index,
                    wordText = text,
                    contentSource = ReadingContentSource.RECOGNIZED
                )
            )
        }
    }
}

internal fun RecognizedCharacter.isRecognizedPracticeComplete(
    practiceProgress: Map<String, Int>,
    characterRequiredReadings: Int
): Boolean = recognizedPracticeTargets(characterRequiredReadings).all { target ->
    (practiceProgress[target.practiceProgressKey()] ?: 0) >= target.requiredCorrectReadings()
}

/**
 * 判定已认识 3 个分组中是否已有任意一个读完的字（与首页字格变绿规则完全同源）。
 *
 * 仅部分点亮星星但未整字读完，或家长已撤销通过退回未读完时返回 false。
 */
internal fun List<LiteracyCharacterGroup>.hasAnyCompletedRecognizedCharacter(
    practiceProgress: Map<String, Int>
): Boolean = any { group ->
    group.isKnown && group.recognizedCharacters.any { character ->
        character.isRecognizedPracticeComplete(practiceProgress, group.recognizedCharacterRequiredReadings)
    }
}

/** 首页当前可见的所有学习项目，用于将云端进度精确映射回本地卡片。 */
internal fun LiteracyCharacterGroup.practiceTargetsForSync(): List<ReadingTarget> = buildList {
    learningCharacters.forEach { addAll(it.pendingPracticeTargets()) }
    recognizedCharacters.forEach { addAll(it.recognizedPracticeTargets(recognizedCharacterRequiredReadings)) }
}

/** 锁定分组保持组结构、日期与 2/2/1 门槛不变，仅按 id 同步最新音频元数据。 */
private fun List<LiteracyCharacterGroup>.refreshKnownAudioFrom(
    latestRecognized: List<RecognizedCharacter>?
): List<LiteracyCharacterGroup> {
    if (latestRecognized.isNullOrEmpty()) return this
    val latestById = latestRecognized.associateBy { it.id }
    return map { group ->
        if (!group.isKnown) return@map group
        val updatedCharacters = group.recognizedCharacters.map { cached ->
            val latest = latestById[cached.id] ?: return@map cached
            cached.copy(
                characterAudioUrl = latest.characterAudioUrl,
                characterAudioVersion = latest.characterAudioVersion,
                characterAudioHash = latest.characterAudioHash,
                words = cached.words.mapIndexed { index, cachedWord ->
                    latest.words.getOrNull(index)
                        ?.takeIf { it.text == cachedWord.text }
                        ?.let {
                            cachedWord.copy(
                                audioUrl = it.audioUrl,
                                audioVersion = it.audioVersion,
                                audioHash = it.audioHash
                            )
                        } ?: cachedWord
                }
            )
        }
        group.copy(recognizedCharacters = updatedCharacters)
    }
}
