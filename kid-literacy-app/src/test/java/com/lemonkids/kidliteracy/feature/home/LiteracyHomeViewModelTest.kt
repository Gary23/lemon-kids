package com.lemonkids.kidliteracy.feature.home

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.model.ChildLiteracyCharacter
import com.lemonkids.shared.model.ChildLiteracySettings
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

    @Before fun setup() { Dispatchers.setMain(dispatcher) }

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

    private fun recognizedOn(day: Int, count: Int) = List(count) { index ->
        RecognizedCharacter(
            id = "$day-$index",
            character = "山",
            recognizedAt = LocalDate.of(2026, 11, day).toString()
        )
    }

    private fun viewModel(
        settings: FakeSettingsRepository,
        characters: FakeCharacterRepository,
        recognized: FakeRecognizedRepository
    ): LiteracyHomeViewModel {
        val context = RuntimeEnvironment.getApplication()
        return LiteracyHomeViewModel(
            characterRepository = characters,
            recognizedCharacterRepository = recognized,
            literacySettingsRepository = settings,
            dailyTaskSnapshotStore = DailyLiteracyTaskSnapshotStore(context)
        ).also { views += it }
    }

    private fun knownGroups(vm: LiteracyHomeViewModel) =
        vm.uiState.value.groups.filter { it.isKnown }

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

        // 模拟次日生效后再次刷新：直接采用最新服务端返回值。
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
}