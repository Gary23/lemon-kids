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
import com.lemonkids.kidliteracy.feature.reading.practiceProgressKey
import com.lemonkids.kidliteracy.feature.reading.practiceProgressSyncKey
import com.lemonkids.shared.model.ChildLiteracyCharacter
import com.lemonkids.shared.model.ChildLiteracySettings
import com.lemonkids.shared.model.LiteracyExample
import com.lemonkids.shared.model.RecognizedCharacter
import com.lemonkids.shared.repository.ChildLiteracyCharacterRepository
import com.lemonkids.shared.repository.LiteracySettingsRepository
import com.lemonkids.shared.repository.RecognizedCharacterRepository
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        val forces = mutableListOf<Boolean>()
        val todayCalls = mutableListOf<Pair<String, List<String>>>()

        override suspend fun getCharacters(childId: String) = characters

        override suspend fun getOrCreateTodayCharacters(
            childId: String,
            preferredCharacterIds: List<String>,
            forceRebuildIfUnstarted: Boolean
        ): Result<List<ChildLiteracyCharacter>> {
            forces += forceRebuildIfUnstarted
            todayCalls += childId to preferredCharacterIds
            return todayBehavior?.invoke(childId, preferredCharacterIds) ?: todayTasks
        }
    }

    private class FakeRecognizedRepository : RecognizedCharacterRepository {
        data class Request(val number: Int, val childId: String, val recognizedBefore: String?)

        var pages: List<Result<List<RecognizedCharacter>>> = listOf(Result.success(emptyList()))
        var behavior: (suspend (Request) -> Result<List<RecognizedCharacter>>)? = null
        val requests = mutableListOf<Request>()
        val returned = mutableListOf<Request>()

        override suspend fun getRecognizedCharacters(
            childId: String,
            offset: Long,
            limit: Long,
            recognizedBefore: String?
        ): Result<List<RecognizedCharacter>> {
            val request = Request(requests.size + 1, childId, recognizedBefore)
            requests += request
            val result = behavior?.invoke(request)
                ?: pages.getOrElse((offset / limit).toInt()) { Result.success(emptyList()) }
            returned += request
            return result
        }
    }

    private class FakePracticeProgressRemoteDataSource : LiteracyPracticeProgressRemoteDataSource {
        var behavior: suspend () -> Result<PracticeProgressSyncResult> =
            { Result.success(PracticeProgressSyncResult(emptyList(), emptyList())) }

        override suspend fun loadPracticeProgress(): Result<PracticeProgressSyncResult> = behavior()

        override suspend fun syncPracticeProgress(target: ReadingTarget, correctReadings: Int): Result<Int> =
            Result.success(correctReadings)
    }

    private fun recognizedOn(day: Int, count: Int, prefix: String = "$day") = List(count) { index ->
        RecognizedCharacter(
            id = "$prefix-$index",
            character = "山",
            words = listOf(LiteracyExample(text = "高山")),
            recognizedAt = LocalDate.of(2026, 11, day).toString()
        )
    }

    private fun viewModel(
        settings: FakeSettingsRepository,
        characters: FakeCharacterRepository,
        recognized: FakeRecognizedRepository,
        remoteProgress: FakePracticeProgressRemoteDataSource = FakePracticeProgressRemoteDataSource(),
        snapshotStore: DailyRecognizedGroupSnapshotStore = recognizedSnapshotStore()
    ): LiteracyHomeViewModel {
        val context = RuntimeEnvironment.getApplication()
        return LiteracyHomeViewModel(
            characterRepository = characters,
            recognizedCharacterRepository = recognized,
            literacySettingsRepository = settings,
            dailyTaskSnapshotStore = DailyLiteracyTaskSnapshotStore(context) { currentDate },
            dailyRecognizedGroupSnapshotStore = snapshotStore,
            practiceProgressRemoteDataSource = remoteProgress,
            practiceProgressStoreFactory = LiteracyPracticeProgressStoreFactory(context)
        ).also { views += it }
    }

    private fun recognizedSnapshotStore() =
        DailyRecognizedGroupSnapshotStore(RuntimeEnvironment.getApplication()) { currentDate }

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
                        recognizedOn(10, 6) +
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

            // 新增更近日期 11-12，同时更新待认识字完成态。
            recognized.pages = listOf(
                Result.success(
                    recognizedOn(12, 6, prefix = "latest") +
                        recognizedOn(10, 6) +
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
            assertEquals(listOf(1, 1, 1), lockedKnown.map { it.recognizedCharacterRequiredReadings })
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

    @Test fun manualRefreshOnlyRebuildsAnUnstartedGroup() = runTest(dispatcher) {
        val task = ChildLiteracyCharacter(id = "x", character = "夏", words = listOf(LiteracyExample("夏天")))
        val repo = FakeCharacterRepository().apply { todayTasks = Result.success(listOf(task)) }
        val vm = viewModel(FakeSettingsRepository(), repo, FakeRecognizedRepository())
        vm.load("kid")
        runCurrent()
        vm.load("kid")
        runCurrent()
        assertEquals(listOf("x"), repo.todayCalls.last().second)
        vm.refresh("kid")
        runCurrent()
        assertEquals(listOf(false, false, true), repo.forces)
        assertTrue(repo.todayCalls.last().second.isEmpty())
        val store = LiteracyPracticeProgressStore(RuntimeEnvironment.getApplication(), "kid")
        val word = task.pendingPracticeTargets().last()
        store.recordCorrectReadings(word)
        repo.todayTasks = Result.success(listOf(task.copy(id = "y")))
        vm.refresh("kid")
        runCurrent()
        assertFalse(repo.forces.last())
        assertTrue(vm.uiState.value.groupConflict)
        assertEquals("x", vm.uiState.value.groups.first().learningCharacters.single().id)
        assertEquals(word, store.pendingTargets().single())
        store.markProgressSynced(word.practiceProgressKey(), 0)
        assertTrue(store.pendingTargets().isNotEmpty())
        store.markProgressSynced(word.practiceProgressKey(), 1)
        assertTrue(store.pendingTargets().isEmpty())
    }

    @Test fun writeDuringRefreshInvalidatesResultAndPreservesCompletion() = runTest(dispatcher) {
        val x = ChildLiteracyCharacter(id = "x", character = "夏")
        val repo = FakeCharacterRepository().apply { todayTasks = Result.success(listOf(x)) }
        val vm = viewModel(FakeSettingsRepository(), repo, FakeRecognizedRepository())
        vm.load("kid")
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        repo.todayBehavior = { _, _ -> gate.await(); Result.success(listOf(x.copy(id = "y"))) }
        vm.refresh("kid")
        runCurrent()
        val context = RuntimeEnvironment.getApplication()
        LiteracyPracticeProgressStore(context, "kid").recordCorrectReadings(x.pendingPracticeTargets().first())
        DailyLiteracyTaskSnapshotStore(context) { currentDate }.markCompleted("kid", "x")
        repo.todayBehavior = null
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(false, true, false), repo.forces)
        assertEquals(setOf("x"), vm.uiState.value.groups.first().completedCharacterIds)
    }

    @Test fun removalPreservesRemainingOrderEvenAfterFailureAndLateLoad() = runTest(dispatcher) {
        val repo = FakeCharacterRepository()
        val known = FakeRecognizedRepository().apply { pages = listOf(Result.success(recognizedOn(10, 2))) }
        val settings = FakeSettingsRepository()
        val vm = viewModel(settings, repo, known)
        vm.load("kid")
        runCurrent()
        completeLocalCharacter("kid", knownGroups(vm).first())
        val gate = CompletableDeferred<Unit>()
        settings.behavior = { gate.await(); Result.failure(Exception()) }
        vm.load("kid")
        runCurrent()
        vm.onRecognizedCharacterArchived("kid", "10-0")
        gate.complete(Unit)
        runCurrent()
        assertEquals("10-1", knownGroups(vm).single().recognizedCharacters.single().id)
        known.pages = listOf(Result.success(recognizedOn(12, 5)))
        vm.load("kid")
        runCurrent()
        assertEquals("10-1", knownGroups(vm).single().recognizedCharacters.single().id)
        vm.onRecognizedCharacterArchived("kid", "10-1")
        known.pages = listOf(Result.failure(Exception()))
        repo.todayTasks = Result.failure(Exception())
        repo.characters = Result.failure(Exception())
        vm.load("kid")
        runCurrent()
        assertTrue(knownGroups(vm).isEmpty())
    }

    private fun groupSize(size: Int) = FakeSettingsRepository().apply {
        behavior = { childId -> Result.success(ChildLiteracySettings(childId = childId, effectiveGroupSize = size)) }
    }

    private fun fourDaysOfRecognized() = (10 downTo 7).flatMap { day ->
        recognizedOn(day, 8).map { it.copy(words = listOf(LiteracyExample("高山"), LiteracyExample("山峰"))) }
    }

    private fun FakeRecognizedRepository.respondWith(candidates: List<RecognizedCharacter>) {
        pages = listOf(Result.success(candidates))
    }

    private fun assertKnownGroups(
        vm: LiteracyHomeViewModel,
        snapshot: DailyRecognizedGroupSnapshotStore,
        expected: List<List<RecognizedCharacter>>,
        numbers: List<Int> = (1..expected.size).toList(),
        locked: Boolean = false,
        childId: String = "child"
    ) {
        val groups = knownGroups(vm)
        assertEquals(numbers, groups.map { it.groupNumber })
        assertEquals(expected.map { group -> group.map { it.id } }, groups.map { group -> group.recognizedCharacters.map { it.id } })
        assertEquals(
            expected.map { group -> group.map { LocalDate.parse(it.recognizedAt) }.distinct() },
            groups.map { it.recognizedDates }
        )
        assertEquals(groups.takeIf { it.isNotEmpty() }, snapshot.getToday(childId))
        assertEquals(locked, snapshot.preservesOrder(childId))
    }

    private fun TestScope.verifyWholeGroupRemoval(
        moveToPending: (Int) -> Boolean,
        refreshMidway: Boolean = false,
        withPartialProgress: Boolean = false
    ) {
        val candidates = fourDaysOfRecognized()
        val repo = FakeRecognizedRepository().apply { respondWith(candidates) }
        val tasks = FakeCharacterRepository()
        val snapshot = recognizedSnapshotStore()
        val vm = viewModel(groupSize(8), tasks, repo, snapshotStore = snapshot)
        vm.load("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, candidates.take(24).chunked(8))
        assertTrue(vm.uiState.value.groups.all { it.isKnown })

        if (withPartialProgress) {
            val progress = LiteracyPracticeProgressStore(RuntimeEnvironment.getApplication(), "child")
            candidates[0].recognizedPracticeTargets(1).take(1).forEach { progress.recordCorrectReadings(it) }
            candidates[8].recognizedPracticeTargets(1).take(2).forEach { progress.recordCorrectReadings(it) }
        }

        val pending = mutableListOf<ChildLiteracyCharacter>()
        candidates.take(8).forEachIndexed { index, character ->
            if (moveToPending(index)) {
                pending += ChildLiteracyCharacter(id = "task-${character.id}", character = character.character)
            }
            tasks.todayTasks = Result.success(pending.toList())
            repo.respondWith(candidates.drop(index + 1))
            vm.onRecognizedCharacterArchived("child", character.id)
            assertFalse(snapshot.preservesOrder("child"))
            vm.load("child")
            runCurrent()
            val firstGroup = candidates.subList(index + 1, 8)
            val expected = (listOf(firstGroup).filter { it.isNotEmpty() } + candidates.drop(8).chunked(8)).take(3)
            assertKnownGroups(vm, snapshot, expected)
            if (refreshMidway && index == 3) {
                vm.refresh("child")
                runCurrent()
                assertKnownGroups(vm, snapshot, expected)
            }
        }
        vm.refresh("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, candidates.drop(8).chunked(8))
        val expectedPendingGroups = listOf(pending.toList()).filter { it.isNotEmpty() }
        assertEquals(expectedPendingGroups, vm.uiState.value.groups.filterNot { it.isKnown }.map { it.learningCharacters })
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test fun movingFirstGroupToPendingRestoresThreeKnownGroups() = runTest(dispatcher) {
        verifyWholeGroupRemoval(moveToPending = { true })
    }

    @Test fun archivingFirstGroupRestoresThreeKnownGroups() = runTest(dispatcher) {
        verifyWholeGroupRemoval(moveToPending = { false })
    }

    @Test fun alternatingRemovalPathsAllowsAutomaticAndManualRegrouping() = runTest(dispatcher) {
        verifyWholeGroupRemoval(moveToPending = { it % 2 == 0 }, refreshMidway = true)
    }

    @Test fun readingOnlyTheCharacterOrOneOfTwoWordsDoesNotLockGroups() = runTest(dispatcher) {
        verifyWholeGroupRemoval(moveToPending = { false }, withPartialProgress = true)
    }

    @Test fun removalUsesMainCharacterAndFirstTwoNonBlankWordTargets() = runTest(dispatcher) {
        val wordCases = listOf(
            emptyList<String>() to emptyList(),
            listOf("高山") to listOf(0),
            listOf("", "山峰", " ", "山水", "山路") to listOf(1, 3)
        )
        wordCases.forEachIndexed { index, (words, completedWordOrders) ->
            val childId = "child-$index"
            val candidates = recognizedOn(10, 2).map {
                it.copy(words = words.map { word -> LiteracyExample(word) })
            }
            val repo = FakeRecognizedRepository().apply { respondWith(candidates) }
            val snapshot = recognizedSnapshotStore()
            val vm = viewModel(groupSize(8), FakeCharacterRepository(), repo, snapshotStore = snapshot)
            vm.load(childId)
            runCurrent()
            val progress = LiteracyPracticeProgressStore(RuntimeEnvironment.getApplication(), childId)
            val completed = candidates.first()
            progress.recordCorrectReadings(
                ReadingTarget(completed.id, "character", completed.character, contentSource = ReadingContentSource.RECOGNIZED)
            )
            completedWordOrders.forEach { order ->
                val word = words[order]
                progress.recordCorrectReadings(
                    ReadingTarget(completed.id, "word", word, itemOrder = order, wordText = word, contentSource = ReadingContentSource.RECOGNIZED)
                )
            }

            assertFalse(snapshot.preservesOrder(childId))
            vm.onRecognizedCharacterArchived(childId, completed.id)
            assertKnownGroups(vm, snapshot, listOf(candidates.drop(1)), locked = true, childId = childId)
        }
    }

    @Test fun partialRemovalMergesAdjacentDatesAndRefreshUsesNewCandidates() = runTest(dispatcher) {
        val recent = recognizedOn(10, 5)
        val previous = recognizedOn(9, 4)
        val older = recognizedOn(8, 8)
        val oldest = recognizedOn(7, 8)
        val repo = FakeRecognizedRepository().apply { respondWith(recent + previous + older + oldest) }
        val snapshot = recognizedSnapshotStore()
        val vm = viewModel(groupSize(8), FakeCharacterRepository(), repo, snapshotStore = snapshot)
        vm.load("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, listOf(recent, previous, older))

        vm.onRecognizedCharacterArchived("child", recent.first().id)
        val combined = recent.drop(1) + previous
        repo.respondWith(combined + older + oldest)
        vm.load("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, listOf(combined, older, oldest))

        val newest = recognizedOn(11, 8)
        repo.respondWith(newest + combined + older + oldest)
        vm.refresh("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, listOf(newest, combined, older))

        val five = oldest.take(5)
        repo.respondWith(five)
        vm.load("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, listOf(five))
        val anotherFive = older.take(5)
        repo.respondWith(anotherFive + five)
        vm.refresh("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, listOf(anotherFive, five))
    }

    private fun TestScope.verifyCompletionInRemainingGroup(remoteCompletion: Boolean) {
        val candidates = fourDaysOfRecognized()
        val repo = FakeRecognizedRepository().apply { respondWith(candidates) }
        val snapshot = recognizedSnapshotStore()
        val remote = FakePracticeProgressRemoteDataSource()
        val vm = viewModel(groupSize(8), FakeCharacterRepository(), repo, remote, snapshot)
        vm.load("child")
        runCurrent()
        val groupIndex = if (remoteCompletion) 2 else 1
        val completed = candidates[groupIndex * 8]
        if (remoteCompletion) {
            val readings = completed.recognizedPracticeTargets(1).map {
                SyncedPracticeProgress(ReadingContentSource.RECOGNIZED, completed.id, it.targetType, it.itemOrder, 1)
            }
            remote.behavior = { Result.success(PracticeProgressSyncResult(readings, emptyList())) }
            vm.load("child")
            runCurrent()
        } else {
            completeLocalCharacter("child", knownGroups(vm)[groupIndex])
        }
        val progress = LiteracyPracticeProgressStoreFactory(RuntimeEnvironment.getApplication()).forChild("child")
        assertTrue(completed.isRecognizedPracticeComplete(progress.snapshot(), 1))
        assertKnownGroups(vm, snapshot, candidates.take(24).chunked(8))

        val remaining = candidates.subList(8, 24).chunked(8)
        candidates.take(8).forEachIndexed { index, character ->
            vm.onRecognizedCharacterArchived("child", character.id)
            assertTrue(snapshot.preservesOrder("child"))
            repo.respondWith(candidates.drop(index + 1))
            vm.load("child")
            runCurrent()
            val first = candidates.subList(index + 1, 8)
            if (first.isEmpty()) {
                assertKnownGroups(vm, snapshot, remaining, listOf(2, 3), locked = true)
            } else {
                assertKnownGroups(vm, snapshot, listOf(first) + remaining, locked = true)
            }
        }
        vm.refresh("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, remaining, listOf(2, 3), locked = true)
    }

    @Test fun localCompletionInRemainingGroupKeepsOriginalGroups() = runTest(dispatcher) {
        verifyCompletionInRemainingGroup(remoteCompletion = false)
    }

    @Test fun previouslyMergedRemoteCompletionKeepsOriginalGroupsAfterRemoval() = runTest(dispatcher) {
        verifyCompletionInRemainingGroup(remoteCompletion = true)
    }

    @Test fun removingOnlyCompletedCharacterLocksLaterTrimmingAndReloads() = runTest(dispatcher) {
        val first = recognizedOn(10, 3)
        val otherGroups = listOf(recognizedOn(9, 2), recognizedOn(8, 2))
        val repo = FakeRecognizedRepository().apply { respondWith(first + otherGroups.flatten()) }
        val snapshot = recognizedSnapshotStore()
        val vm = viewModel(groupSize(3), FakeCharacterRepository(), repo, snapshotStore = snapshot)
        vm.load("child")
        runCurrent()
        completeLocalCharacter("child", knownGroups(vm).first())
        assertKnownGroups(vm, snapshot, listOf(first) + otherGroups)

        vm.onRecognizedCharacterArchived("child", first[0].id)
        assertKnownGroups(vm, snapshot, listOf(first.drop(1)) + otherGroups, locked = true)
        vm.onRecognizedCharacterArchived("child", first[1].id)
        val remaining = listOf(first.drop(2)) + otherGroups
        assertKnownGroups(vm, snapshot, remaining, locked = true)

        repo.respondWith(recognizedOn(11, 6) + first.drop(2) + otherGroups.flatten())
        vm.load("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, remaining, locked = true)
        vm.refresh("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, remaining, locked = true)
    }

    @Test fun nonSnapshotRemovalDoesNotLockEvenWithCompletedCharacter() = runTest(dispatcher) {
        val candidates = fourDaysOfRecognized()
        val repo = FakeRecognizedRepository().apply { respondWith(candidates) }
        val snapshot = recognizedSnapshotStore()
        val vm = viewModel(groupSize(8), FakeCharacterRepository(), repo, snapshotStore = snapshot)
        vm.load("child")
        runCurrent()
        val visible = candidates.take(24).chunked(8)
        completeLocalCharacter("child", knownGroups(vm).first())
        vm.onRecognizedCharacterArchived("child", candidates[24].id)
        assertKnownGroups(vm, snapshot, visible)

        val newest = recognizedOn(11, 8)
        val completeTargets = candidates.first().recognizedPracticeTargets(1)
        LiteracyPracticeProgressStore(RuntimeEnvironment.getApplication(), "child").applyRemoteProgressReset(
            completeTargets.associate { it.practiceProgressSyncKey() to 0 }, completeTargets
        )
        repo.respondWith(newest + candidates)
        vm.refresh("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, listOf(newest) + visible.take(2))
    }

    @Test fun removingLastLockedMemberAndSuccessfulEmptyResultBothClearSnapshot() = runTest(dispatcher) {
        val candidates = recognizedOn(10, 2)
        val repo = FakeRecognizedRepository().apply { respondWith(candidates) }
        val snapshot = recognizedSnapshotStore()
        val vm = viewModel(groupSize(8), FakeCharacterRepository(), repo, snapshotStore = snapshot)
        vm.load("child")
        runCurrent()
        completeLocalCharacter("child", knownGroups(vm).first())
        vm.onRecognizedCharacterArchived("child", candidates[0].id)
        assertKnownGroups(vm, snapshot, listOf(candidates.drop(1)), locked = true)
        vm.onRecognizedCharacterArchived("child", candidates[1].id)
        assertKnownGroups(vm, snapshot, emptyList())

        repo.respondWith(emptyList())
        vm.load("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, emptyList())

        val earlier = recognizedOn(9, 3)
        repo.respondWith(candidates + earlier)
        vm.load("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, listOf(earlier))

        repo.respondWith(emptyList())
        vm.refresh("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, emptyList())
    }

    @Test fun requestSpanningChinaMidnightIsDiscardedAndRestartsWithNewBoundary() = runTest(dispatcher) {
        val candidates = recognizedOn(10, 3)
        val newDayCandidates = recognizedOn(11, 3)
        val repo = FakeRecognizedRepository().apply { respondWith(candidates) }
        val tasks = FakeCharacterRepository()
        val snapshot = recognizedSnapshotStore()
        val vm = viewModel(groupSize(8), tasks, repo, snapshotStore = snapshot)
        vm.load("child")
        runCurrent()
        completeLocalCharacter("child", knownGroups(vm).first())
        vm.onRecognizedCharacterArchived("child", candidates.first().id)
        assertKnownGroups(vm, snapshot, listOf(candidates.drop(1)), locked = true)
        val oldGate = CompletableDeferred<Unit>()
        val newGate = CompletableDeferred<Unit>()
        repo.behavior = { request ->
            if (request.number == 2) {
                oldGate.await()
                Result.success(candidates)
            } else {
                newGate.await()
                Result.success(newDayCandidates)
            }
        }
        val initialVersion = vm.uiState.value.dataVersion
        vm.refresh("child")
        runCurrent()
        currentDate = currentDate.plusDays(1)
        assertFalse(snapshot.preservesOrder("child"))
        oldGate.complete(Unit)
        runCurrent()
        assertEquals(listOf(1, 2), repo.returned.map { it.number })
        assertEquals(
            listOf("2026-12-05T16:00:00Z", "2026-12-05T16:00:00Z", "2026-12-06T16:00:00Z"),
            repo.requests.map { it.recognizedBefore }
        )
        assertEquals(listOf(false, true, false), tasks.forces)
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(initialVersion, vm.uiState.value.dataVersion)
        assertNull(snapshot.getToday("child"))

        newGate.complete(Unit)
        runCurrent()
        assertEquals(initialVersion + 1, vm.uiState.value.dataVersion)
        assertFalse(vm.uiState.value.isLoading)
        assertKnownGroups(vm, snapshot, listOf(newDayCandidates))
    }

    @Test fun firstRemovalOnNewDaySurvivesReloadAndDoesNotCarryPreviousDayIds() = runTest(dispatcher) {
        val candidates = recognizedOn(10, 4)
        val repo = FakeRecognizedRepository().apply { respondWith(candidates) }
        val snapshot = recognizedSnapshotStore()
        val vm = viewModel(groupSize(8), FakeCharacterRepository(), repo, snapshotStore = snapshot)
        vm.load("child")
        runCurrent()
        vm.onRecognizedCharacterArchived("child", candidates[0].id)
        vm.load("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, listOf(candidates.drop(1)))

        currentDate = currentDate.plusDays(1)
        vm.onRecognizedCharacterArchived("child", candidates[1].id)
        vm.load("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, listOf(listOf(candidates[0]) + candidates.drop(2)))
        assertEquals("2026-12-06T16:00:00Z", repo.requests.last().recognizedBefore)
    }

    @Test fun removalBeforeFirstLoadAndOtherChildRemovalAreIsolated() = runTest(dispatcher) {
        val candidates = recognizedOn(10, 4)
        val repo = FakeRecognizedRepository().apply { respondWith(candidates) }
        val snapshot = recognizedSnapshotStore()
        val vm = viewModel(groupSize(8), FakeCharacterRepository(), repo, snapshotStore = snapshot)
        vm.onRecognizedCharacterArchived("child", candidates[0].id)
        vm.load("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, listOf(candidates.drop(1)))

        val gate = CompletableDeferred<Unit>()
        repo.behavior = { gate.await(); Result.success(candidates) }
        snapshot.replaceToday("other", candidates.toKnownGroups(8))
        val othersProgress = LiteracyPracticeProgressStore(RuntimeEnvironment.getApplication(), "other")
        candidates[1].recognizedPracticeTargets(1).forEach { othersProgress.recordCorrectReadings(it) }
        vm.refresh("child")
        runCurrent()
        val loading = vm.uiState.value
        vm.onRecognizedCharacterArchived("other", candidates[1].id)
        assertEquals(loading, vm.uiState.value)
        assertTrue(snapshot.preservesOrder("other"))
        assertEquals(
            listOf(candidates[0]) + candidates.drop(2),
            snapshot.getToday("other")?.single()?.recognizedCharacters
        )
        gate.complete(Unit)
        runCurrent()
        assertEquals(loading.dataVersion + 1, vm.uiState.value.dataVersion)
        assertKnownGroups(vm, snapshot, listOf(candidates.drop(1)))

        vm.load("other")
        runCurrent()
        assertKnownGroups(
            vm, snapshot, listOf(listOf(candidates[0]) + candidates.drop(2)), locked = true, childId = "other"
        )
        assertEquals(listOf("child", "child", "other"), repo.requests.map { it.childId })
    }

    @Test fun lateResponsesCannotOverwriteLoadingOrPublishedGroupsAfterTwoRemovals() = runTest(dispatcher) {
        val candidates = fourDaysOfRecognized()
        val newest = recognizedOn(11, 8)
        val repo = FakeRecognizedRepository().apply { respondWith(candidates) }
        val snapshot = recognizedSnapshotStore()
        val vm = viewModel(groupSize(8), FakeCharacterRepository(), repo, snapshotStore = snapshot)
        vm.load("child")
        runCurrent()
        assertKnownGroups(vm, snapshot, candidates.take(24).chunked(8))

        val gates = List(3) { CompletableDeferred<Unit>() }
        repo.behavior = { request ->
            // 模拟仓库忽略取消并实际迟到返回，ViewModel 的 await 仍可能因取消直接退出。
            withContext(NonCancellable) { gates[request.number - 2].await() }
            Result.success(if (request.number == 4) newest + candidates else candidates)
        }
        vm.load("child")
        runCurrent()
        vm.onRecognizedCharacterArchived("child", candidates[0].id)
        vm.load("child")
        runCurrent()
        vm.onRecognizedCharacterArchived("child", candidates[1].id)
        vm.load("child")
        runCurrent()
        assertEquals(listOf(1, 2, 3, 4), repo.requests.map { it.number })
        val loading = vm.uiState.value
        assertTrue(loading.isLoading)
        val trimmed = listOf(candidates.subList(2, 8)) + candidates.subList(8, 24).chunked(8)
        assertKnownGroups(vm, snapshot, trimmed)

        gates[0].complete(Unit)
        runCurrent()
        assertEquals(listOf(1, 2), repo.returned.map { it.number })
        assertEquals(loading, vm.uiState.value)
        assertKnownGroups(vm, snapshot, trimmed)

        gates[2].complete(Unit)
        runCurrent()
        val published = vm.uiState.value
        assertFalse(published.isLoading)
        assertEquals(loading.dataVersion + 1, published.dataVersion)
        val recalculated = listOf(newest, candidates.subList(2, 8), candidates.subList(8, 16))
        assertKnownGroups(vm, snapshot, recalculated)

        gates[1].complete(Unit)
        runCurrent()
        assertEquals(listOf(1, 2, 4, 3), repo.returned.map { it.number })
        assertEquals(published, vm.uiState.value)
        assertKnownGroups(vm, snapshot, recalculated)
    }

    private fun TestScope.verifyOfflineFallback(allSourcesFail: Boolean) {
        val candidates = fourDaysOfRecognized()
        val repo = FakeRecognizedRepository().apply { respondWith(candidates) }
        val tasks = FakeCharacterRepository()
        val snapshot = recognizedSnapshotStore()
        val settings = groupSize(8)
        val initial = viewModel(settings, tasks, repo, snapshotStore = snapshot)
        initial.load("child")
        runCurrent()
        candidates.take(8).forEach { initial.onRecognizedCharacterArchived("child", it.id) }
        val trimmed = candidates.subList(8, 24).chunked(8)
        assertKnownGroups(initial, snapshot, trimmed, listOf(2, 3))

        val offline = IllegalStateException("离线")
        repo.pages = listOf(Result.failure(offline))
        if (allSourcesFail) {
            tasks.characters = Result.failure(offline)
            tasks.todayTasks = Result.failure(offline)
        }
        val vm = if (allSourcesFail) initial else viewModel(settings, tasks, repo, snapshotStore = snapshot)
        val initialVersion = vm.uiState.value.dataVersion
        vm.load("child")
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        assertKnownGroups(vm, snapshot, trimmed, listOf(2, 3))
        assertEquals(initialVersion + if (allSourcesFail) 0 else 1, vm.uiState.value.dataVersion)
        vm.refresh("child")
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        assertKnownGroups(vm, snapshot, trimmed, listOf(2, 3))
        assertEquals(initialVersion + if (allSourcesFail) 0 else 2, vm.uiState.value.dataVersion)

        repo.respondWith(candidates.drop(8))
        tasks.characters = Result.success(emptyList())
        tasks.todayTasks = Result.success(emptyList())
        vm.refresh("child")
        runCurrent()
        assertFalse(vm.uiState.value.isLoading)
        assertKnownGroups(vm, snapshot, candidates.drop(8).chunked(8))
    }

    @Test fun recognizedSourceFailureFallsBackToTrimmedSnapshotAfterReopeningHome() = runTest(dispatcher) {
        verifyOfflineFallback(allSourcesFail = false)
    }

    @Test fun allMainSourcesFailingKeepsTrimmedGroupsInCurrentSession() = runTest(dispatcher) {
        verifyOfflineFallback(allSourcesFail = true)
    }

    @Test fun midnightIsolatesPendingQueueAndResetsDoNotEraseLaterPractice() {
        val context = RuntimeEnvironment.getApplication()
        val productionProgress = LiteracyPracticeProgressStoreFactory(context).forChild("kid")
        assertEquals(LocalDate.now(ZoneId.of("Asia/Shanghai")).toString(), productionProgress.today())
        val progress = LiteracyPracticeProgressStore(context, "kid") { currentDate }
        val tasks = DailyLiteracyTaskSnapshotStore(context) { currentDate }
        val x = ChildLiteracyCharacter(id = "x", character = "夏")
        val target = x.pendingPracticeTargets().first()
        tasks.replaceToday("kid", listOf(x))
        progress.recordCorrectReadings(target)
        val key = target.practiceProgressSyncKey()
        progress.applyRemoteProgressReset(mapOf(key to 0), listOf(target), mapOf(key to 1L))
        assertEquals(1, progress.pendingTargets().size)
        currentDate = currentDate.plusDays(1)
        assertTrue(progress.pendingTargets().isEmpty())
        assertTrue(progress.snapshot().isEmpty())
        assertEquals(null, tasks.getToday("kid"))
    }
}
