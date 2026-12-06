package com.lemonkids.kidliteracy.feature.home

import android.app.Application
import android.content.Context
import androidx.lifecycle.viewModelScope
import com.lemonkids.kidliteracy.feature.reading.LiteracyPracticeProgressRemoteDataSource
import com.lemonkids.kidliteracy.feature.reading.LiteracyPracticeProgressStore
import com.lemonkids.kidliteracy.feature.reading.LiteracyPracticeProgressStoreFactory
import com.lemonkids.kidliteracy.feature.reading.PracticeProgressSyncResult
import com.lemonkids.kidliteracy.feature.reading.ReadingContentSource
import com.lemonkids.kidliteracy.feature.reading.ReadingTarget
import com.lemonkids.kidliteracy.feature.reading.SyncedPracticeProgress
import com.lemonkids.kidliteracy.feature.reading.requiredCorrectReadings
import com.lemonkids.shared.model.ChildLiteracyCharacter
import com.lemonkids.shared.model.ChildLiteracySettings
import com.lemonkids.shared.model.LiteracyExample
import com.lemonkids.shared.model.RecognizedCharacter
import com.lemonkids.shared.repository.ChildLiteracyCharacterRepository
import com.lemonkids.shared.repository.LiteracySettingsRepository
import com.lemonkids.shared.repository.RecognizedCharacterRepository
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiteracyHomeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val views = mutableListOf<LiteracyHomeViewModel>()
    private var currentDate = LocalDate.of(2026, 12, 6)

    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        currentDate = LocalDate.of(2026, 12, 6)
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("lemonkids_daily_literacy_task_snapshot", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("lemonkids_daily_recognized_group_snapshot", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("lemonkids_literacy_practice_progress", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @After fun teardown() {
        views.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }

    private class FakeSettingsRepository : LiteracySettingsRepository {
        var behavior: suspend (String) -> Result<ChildLiteracySettings> =
            { childId -> Result.success(ChildLiteracySettings(childId = childId, effectiveGroupSize = 6)) }
        val calls = mutableListOf<String>()

        override suspend fun getSettings(childId: String): Result<ChildLiteracySettings> {
            calls += childId
            return behavior(childId)
        }

        override suspend fun setDailyGroupSize(childId: String, dailyGroupSize: Int): Result<ChildLiteracySettings> =
            error("首页只读取配置，不应写入")
    }

    private class FakeCharacterRepository : ChildLiteracyCharacterRepository {
        var characters: Result<List<ChildLiteracyCharacter>> = Result.success(emptyList())
        var todayTasks: Result<List<ChildLiteracyCharacter>> = Result.success(emptyList())
        var todayBehavior: (suspend (String, List<String>) -> Result<List<ChildLiteracyCharacter>>)? = null
        val todayCalls = mutableListOf<Pair<String, List<String>>>()

        override suspend fun getCharacters(childId: String) = characters

        override suspend fun getOrCreateTodayCharacters(
            childId: String,
            preferredCharacterIds: List<String>
        ): Result<List<ChildLiteracyCharacter>> {
            todayCalls += childId to preferredCharacterIds
            return todayBehavior?.invoke(childId, preferredCharacterIds) ?: todayTasks
        }
    }

    private class FakeRecognizedRepository : RecognizedCharacterRepository {
        var pages: List<Result<List<RecognizedCharacter>>> = listOf(Result.success(emptyList()))

        override suspend fun getRecognizedCharacters(
            childId: String,
            offset: Long,
            limit: Long,
            recognizedBefore: String?
        ): Result<List<RecognizedCharacter>> {
            val index = (offset / limit).toInt()
            return pages.getOrElse(index) { Result.success(emptyList()) }
        }
    }

    private class FakePracticeProgressRemoteDataSource : LiteracyPracticeProgressRemoteDataSource {
        var behavior: suspend () -> Result<PracticeProgressSyncResult> =
            { Result.success(PracticeProgressSyncResult(emptyList(), emptyList())) }

        override suspend fun loadPracticeProgress(): Result<PracticeProgressSyncResult> = behavior()

        override suspend fun syncPracticeProgress(target: ReadingTarget, correctReadings: Int): Result<Int> =
            Result.success(correctReadings)
    }

    private fun recognizedOn(day: Int, count: Int, prefix: String = "$day", audioUrl: String = "") = List(count) { index ->
        RecognizedCharacter(
            id = "$prefix-$index",
            character = "山",
            characterAudioUrl = audioUrl,
            words = listOf(LiteracyExample(text = "高山")),
            recognizedAt = LocalDate.of(2026, 11, day).toString()
        )
    }

    private fun viewModel(
        settings: FakeSettingsRepository,
        characters: FakeCharacterRepository,
        recognized: FakeRecognizedRepository,
        remoteProgress: FakePracticeProgressRemoteDataSource = FakePracticeProgressRemoteDataSource()
    ): LiteracyHomeViewModel {
        val context = RuntimeEnvironment.getApplication()
        return LiteracyHomeViewModel(
            characterRepository = characters,
            recognizedCharacterRepository = recognized,
            literacySettingsRepository = settings,
            dailyTaskSnapshotStore = DailyLiteracyTaskSnapshotStore(context),
            dailyRecognizedGroupSnapshotStore = DailyRecognizedGroupSnapshotStore(context) { currentDate },
            practiceProgressRemoteDataSource = remoteProgress,
            practiceProgressStoreFactory = LiteracyPracticeProgressStoreFactory(context)
        ).also { views += it }
    }

    private fun knownGroups(vm: LiteracyHomeViewModel) =
        vm.uiState.value.groups.filter { it.isKnown }

    private fun completeLocalCharacter(childId: String, group: LiteracyCharacterGroup, characterIndex: Int = 0) {
        val context = RuntimeEnvironment.getApplication()
        val store = LiteracyPracticeProgressStore(context, childId)
        val character = group.recognizedCharacters[characterIndex]
        character.recognizedPracticeTargets(group.recognizedCharacterRequiredReadings).forEach { target ->
            store.recordCorrectReadings(target, target.requiredCorrectReadings())
        }
    }

    @Test
    fun groupsWaitForSettingsEvenWhenSettingsReturnLast() = runTest(dispatcher) {
        val settingsGate = CompletableDeferred<Unit>()
        val settings = FakeSettingsRepository().apply {
            behavior = { childId ->
                settingsGate.await()
                Result.success(ChildLiteracySettings(childId = childId, effectiveGroupSize = 10))
            }
        }
        val characters = FakeCharacterRepository()
        val recognized = FakeRecognizedRepository().apply {
            pages = listOf(Result.success(recognizedOn(10, 10) + recognizedOn(9, 10)))
        }
        val vm = viewModel(settings, characters, recognized)

        vm.load("child")
        runCurrent()
        // 主数据已返回但配置未返回：不允许先按 6 渲染一遍。
        assertTrue(vm.uiState.value.isLoading)
        assertTrue(vm.uiState.value.groups.isEmpty())

        settingsGate.complete(Unit)
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        val groups = knownGroups(vm)
        assertEquals(2, groups.size)
        assertEquals(10, groups[0].characters.size)
        assertEquals(10, groups[1].characters.size)
        // 只发布过一次最终分组，dataVersion 仅递增 1，无二次闪烁。
        assertEquals(1L, vm.uiState.value.dataVersion)
    }

    @Test
    fun eachLoadReadsServerAgainWithoutLocalCache() = runTest(dispatcher) {
        val settings = FakeSettingsRepository()
        val recognized = FakeRecognizedRepository().apply {
            pages = listOf(Result.success(recognizedOn(10, 8) + recognizedOn(9, 8)))
        }
        val vm = viewModel(settings, FakeCharacterRepository(), recognized)

        settings.behavior = { childId ->
            Result.success(ChildLiteracySettings(childId = childId, effectiveGroupSize = 4))
        }
        vm.load("child")
        runCurrent()
        assertEquals(listOf(4, 4, 4), knownGroups(vm).map { it.characters.size })

        // 模拟无读完字且配置变化后再次刷新：直接采用最新服务端返回值重分组。
        settings.behavior = { childId ->
            Result.success(ChildLiteracySettings(childId = childId, effectiveGroupSize = 8))
        }
        vm.load("child")
        runCurrent()
        assertEquals(listOf(8, 8), knownGroups(vm).map { it.characters.size })
        assertEquals(listOf("child", "child"), settings.calls)
    }

    @Test
    fun settingsFailureFallsBackToSixWithoutBlockingHome() = runTest(dispatcher) {
        val settings = FakeSettingsRepository().apply {
            behavior = { throw IllegalStateException("网络不可用") }
        }
        val characters = FakeCharacterRepository().apply {
            todayTasks = Result.success(listOf(ChildLiteracyCharacter(id = "t1", character = "春")))
        }
        val recognized = FakeRecognizedRepository().apply {
            pages = listOf(Result.success(recognizedOn(10, 8) + recognizedOn(9, 8) + recognizedOn(8, 8)))
        }
        val vm = viewModel(settings, characters, recognized)

        vm.load("child")
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        // 配置异常零阻断：待认识组正常展示，已认识组按默认 6 拆分。
        assertEquals(1, vm.uiState.value.groups.count { !it.isKnown })
        assertEquals(listOf(6, 6, 6), knownGroups(vm).map { it.characters.size })
    }

    @Test
    fun refreshAfterRecoveryRestoresServerGroupSize() = runTest(dispatcher) {
        val settings = FakeSettingsRepository().apply {
            behavior = { throw IllegalStateException("网络不可用") }
        }
        val recognized = FakeRecognizedRepository().apply {
            pages = listOf(Result.success(recognizedOn(10, 8) + recognizedOn(9, 8) + recognizedOn(8, 8)))
        }
        val vm = viewModel(settings, FakeCharacterRepository(), recognized)

        vm.load("child")
        runCurrent()
        assertEquals(listOf(6, 6, 6), knownGroups(vm).map { it.characters.size })

        settings.behavior = { childId ->
            Result.success(ChildLiteracySettings(childId = childId, effectiveGroupSize = 8))
        }
        vm.load("child")
        runCurrent()
        assertEquals(listOf(8, 8, 8), knownGroups(vm).map { it.characters.size })
    }

    @Test
    fun allMainSourcesFailedKeepsExistingGroupsAndResetsLoading() = runTest(dispatcher) {
        val settings = FakeSettingsRepository()
        val recognized = FakeRecognizedRepository().apply {
            pages = listOf(Result.success(recognizedOn(10, 3) + recognizedOn(9, 3)))
        }
        val characters = FakeCharacterRepository()
        val vm = viewModel(settings, characters, recognized)

        vm.load("child")
        runCurrent()
        val firstGroups = vm.uiState.value.groups
        assertTrue(firstGroups.isNotEmpty())

        recognized.pages = listOf(Result.failure(IllegalStateException("离线")))
        characters.characters = Result.failure(IllegalStateException("离线"))
        characters.todayTasks = Result.failure(IllegalStateException("离线"))
        vm.load("child")
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(firstGroups, vm.uiState.value.groups)
    }

    @Test
    fun rapidReloadCancelsStaleRequestAndKeepsLatestResult() = runTest(dispatcher) {
        val staleGate = CompletableDeferred<Unit>()
        val settings = FakeSettingsRepository().apply {
            behavior = { childId ->
                if (calls.size == 1) {
                    staleGate.await()
                    Result.success(ChildLiteracySettings(childId = childId, effectiveGroupSize = 4))
                } else {
                    Result.success(ChildLiteracySettings(childId = childId, effectiveGroupSize = 8))
                }
            }
        }
        val recognized = FakeRecognizedRepository().apply {
            pages = listOf(Result.success(recognizedOn(10, 8) + recognizedOn(9, 8)))
        }
        val vm = viewModel(settings, FakeCharacterRepository(), recognized)

        vm.load("child")
        runCurrent()
        vm.load("child")
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(listOf(8, 8), knownGroups(vm).map { it.characters.size })

        // 旧请求晚返回也不得覆盖新刷新结果。
        staleGate.complete(Unit)
        runCurrent()
        assertEquals(listOf(8, 8), knownGroups(vm).map { it.characters.size })
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test
    fun offlineFallbackUsesEffectiveGroupSizeForLocalSnapshot() = runTest(dispatcher) {
        val settings = FakeSettingsRepository().apply {
            behavior = { childId ->
                Result.success(ChildLiteracySettings(childId = childId, effectiveGroupSize = 8))
            }
        }
        val candidates = List(12) { index ->
            ChildLiteracyCharacter(id = "c$index", character = "春", sortOrder = index)
        }
        val characters = FakeCharacterRepository().apply {
            characters = Result.success(candidates)
            todayTasks = Result.failure(IllegalStateException("快照服务不可达"))
        }
        val vm = viewModel(settings, characters, FakeRecognizedRepository())

        vm.load("child")
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        val pending = vm.uiState.value.groups.filter { !it.isKnown }
        assertEquals(1, pending.size)
        assertEquals(8, pending.first().characters.size)
    }

    @Test
    fun refreshRegroupsKnownCharactersByDateWhenNoCharacterCompleted() = runTest(dispatcher) {
        val settings = FakeSettingsRepository()
        val recognized = FakeRecognizedRepository().apply {
            pages = listOf(Result.success(recognizedOn(10, 6) + recognizedOn(9, 6)))
        }
        val vm = viewModel(settings, FakeCharacterRepository(), recognized)

        vm.load("child")
        runCurrent()
        assertEquals(
            listOf(listOf(LocalDate.of(2026, 11, 10)), listOf(LocalDate.of(2026, 11, 9))),
            knownGroups(vm).map { it.recognizedDates }
        )

        // 仅部分字点亮了主字 1 颗星（未读完整个字），新增 11-11 的字后刷新仍按日期重新分组。
        val store = LiteracyPracticeProgressStore(RuntimeEnvironment.getApplication(), "child")
        val partialTarget = knownGroups(vm).first().recognizedCharacters.first()
            .recognizedPracticeTargets(2).first()
        store.recordCorrectReadings(partialTarget, 1)

        recognized.pages = listOf(
            Result.success(recognizedOn(11, 6, prefix = "new") + recognizedOn(10, 6) + recognizedOn(9, 6))
        )
        vm.load("child")
        runCurrent()
        assertEquals(
            listOf(
                listOf(LocalDate.of(2026, 11, 11)),
                listOf(LocalDate.of(2026, 11, 10)),
                listOf(LocalDate.of(2026, 11, 9))
            ),
            knownGroups(vm).map { it.recognizedDates }
        )
    }

    @Test
    fun refreshLocksKnownGroupsOnceAnyGroupHasCompletedCharacterAndKeepsPendingUnchanged() = runTest(dispatcher) {
        listOf(0, 1, 2).forEach { completedGroupIndex ->
            setup()
            val settings = FakeSettingsRepository()
            val pendingTask = ChildLiteracyCharacter(id = "pending-1", character = "春")
            val characters = FakeCharacterRepository().apply {
                todayTasks = Result.success(listOf(pendingTask))
            }
            val recognized = FakeRecognizedRepository().apply {
                pages = listOf(
                    Result.success(
                        recognizedOn(10, 6, audioUrl = "https://old.mp3") +
                            recognizedOn(9, 6) +
                            recognizedOn(8, 6)
                    )
                )
            }
            val vm = viewModel(settings, characters, recognized)

            vm.load("child")
            runCurrent()
            val initialKnown = knownGroups(vm)
            assertEquals(3, initialKnown.size)

            completeLocalCharacter("child", initialKnown[completedGroupIndex])

            // 新增更近日期 11-12，同时更新已有字的音频 URL 与待认识字完成态。
            recognized.pages = listOf(
                Result.success(
                    recognizedOn(12, 6, prefix = "latest") +
                        recognizedOn(10, 6, audioUrl = "https://new.mp3") +
                        recognizedOn(9, 6) +
                        recognizedOn(8, 6)
                )
            )
            characters.todayTasks = Result.success(
                listOf(pendingTask.copy(learnedAt = "2026-12-06T10:00:00Z"))
            )

            vm.load("child")
            runCurrent()

            val lockedKnown = knownGroups(vm)
            assertEquals(
                listOf(
                    listOf(LocalDate.of(2026, 11, 10)),
                    listOf(LocalDate.of(2026, 11, 9)),
                    listOf(LocalDate.of(2026, 11, 8))
                ),
                lockedKnown.map { it.recognizedDates }
            )
            assertEquals(listOf(2, 2, 1), lockedKnown.map { it.recognizedCharacterRequiredReadings })
            // 锁定态仍静默更新既有字的最新音频 URL。
            assertEquals("https://new.mp3", lockedKnown.first().recognizedCharacters.first().characterAudioUrl)
            // 待认识组照常更新完成状态，不受已认识锁定影响。
            val pendingGroup = vm.uiState.value.groups.first { !it.isKnown }
            assertEquals(listOf("春"), pendingGroup.characters)
            assertEquals(setOf("pending-1"), pendingGroup.completedCharacterIds)
        }
    }

    @Test
    fun remoteCompletedAndUndoSyncControlRefreshLockBeforeGrouping() = runTest(dispatcher) {
        val settings = FakeSettingsRepository()
        val recognized = FakeRecognizedRepository().apply {
            pages = listOf(Result.success(recognizedOn(10, 6) + recognizedOn(9, 6) + recognizedOn(8, 6)))
        }
        val remoteProgress = FakePracticeProgressRemoteDataSource()
        val vm = viewModel(settings, FakeCharacterRepository(), recognized, remoteProgress)

        vm.load("child")
        runCurrent()
        val thirdGroupChar = knownGroups(vm)[2].recognizedCharacters.first()

        // 另一台 Pad 读完了第 3 组的字（主字 1 次 + 词 1 次）：本机刷新应在决策前识别并锁定。
        remoteProgress.behavior = {
            Result.success(
                PracticeProgressSyncResult(
                    progress = listOf(
                        SyncedPracticeProgress(ReadingContentSource.RECOGNIZED, thirdGroupChar.id, "character", 0, 1),
                        SyncedPracticeProgress(ReadingContentSource.RECOGNIZED, thirdGroupChar.id, "word", 0, 1)
                    ),
                    resets = emptyList()
                )
            )
        }
        recognized.pages = listOf(
            Result.success(recognizedOn(12, 6, prefix = "new") + recognizedOn(10, 6) + recognizedOn(9, 6) + recognizedOn(8, 6))
        )
        vm.load("child")
        runCurrent()
        assertEquals(
            listOf(
                listOf(LocalDate.of(2026, 11, 10)),
                listOf(LocalDate.of(2026, 11, 9)),
                listOf(LocalDate.of(2026, 11, 8))
            ),
            knownGroups(vm).map { it.recognizedDates }
        )

        // 家长撤销通过把该字退回 0 星后，刷新恢复按最新日期重新分组。
        remoteProgress.behavior = {
            Result.success(
                PracticeProgressSyncResult(
                    progress = emptyList(),
                    resets = listOf(
                        SyncedPracticeProgress(ReadingContentSource.RECOGNIZED, thirdGroupChar.id, "character", 0, 0),
                        SyncedPracticeProgress(ReadingContentSource.RECOGNIZED, thirdGroupChar.id, "word", 0, 0)
                    )
                )
            )
        }
        vm.load("child")
        runCurrent()
        assertEquals(
            listOf(
                listOf(LocalDate.of(2026, 11, 12)),
                listOf(LocalDate.of(2026, 11, 10)),
                listOf(LocalDate.of(2026, 11, 9))
            ),
            knownGroups(vm).map { it.recognizedDates }
        )
    }

    @Test
    fun nextChinaDayInvalidatesPreviousLockAndFallsBackWhenRemoteProgressFails() = runTest(dispatcher) {
        val settings = FakeSettingsRepository()
        val recognized = FakeRecognizedRepository().apply {
            pages = listOf(Result.success(recognizedOn(10, 6) + recognizedOn(9, 6)))
        }
        val remoteProgress = FakePracticeProgressRemoteDataSource()
        val vm = viewModel(settings, FakeCharacterRepository(), recognized, remoteProgress)

        vm.load("child")
        runCurrent()
        completeLocalCharacter("child", knownGroups(vm).first())

        // 云端进度请求失败时回退本机进度：依然准确判定已有读完字并锁定分组，不阻断首页。
        remoteProgress.behavior = { Result.failure(IllegalStateException("网络超时")) }
        recognized.pages = listOf(
            Result.success(recognizedOn(11, 6, prefix = "new") + recognizedOn(10, 6) + recognizedOn(9, 6))
        )
        vm.load("child")
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(
            listOf(listOf(LocalDate.of(2026, 11, 10)), listOf(LocalDate.of(2026, 11, 9))),
            knownGroups(vm).map { it.recognizedDates }
        )

        // 跨北京零点后，旧快照自动失效并重新按最新日期分组。
        currentDate = LocalDate.of(2026, 12, 7)
        vm.load("child")
        runCurrent()
        assertEquals(
            listOf(
                listOf(LocalDate.of(2026, 11, 11)),
                listOf(LocalDate.of(2026, 11, 10)),
                listOf(LocalDate.of(2026, 11, 9))
            ),
            knownGroups(vm).map { it.recognizedDates }
        )
    }
}
