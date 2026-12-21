package com.lemonkids.parent.feature.profile

import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.model.AlarmBackgroundMusicAsset
import com.lemonkids.shared.model.AlarmBackgroundMusicStorage
import com.lemonkids.shared.model.ChildLiteracySettings
import com.lemonkids.shared.model.ChildPomodoroSettings
import com.lemonkids.shared.model.FamilyAlarmMusicUpload
import com.lemonkids.shared.model.User
import com.lemonkids.shared.repository.AlarmBackgroundMusicRepository
import com.lemonkids.shared.repository.AuthRepository
import com.lemonkids.shared.repository.ChildUserInfo
import com.lemonkids.shared.repository.LiteracySettingsRepository
import com.lemonkids.shared.repository.PomodoroSettingsRepository
import com.lemonkids.shared.repository.impl.LiteracySettingsSaveFailed
import com.lemonkids.shared.repository.impl.PomodoroSettingsReadFailed
import com.lemonkids.shared.repository.impl.PomodoroSettingsSaveFailed
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ParameterSettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val views = mutableListOf<androidx.lifecycle.ViewModel>()

    @Before fun setup() { Dispatchers.setMain(dispatcher) }

    @After fun teardown() {
        views.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }

    private fun auth(
        children: List<ChildUserInfo>,
        familyId: String? = "family"
    ): AuthRepository = Proxy.newProxyInstance(
        AuthRepository::class.java.classLoader,
        arrayOf(AuthRepository::class.java)
    ) { _, method, _ ->
        when (method.name.substringBefore('-')) {
            "observeCurrentUser" -> flowOf(User(familyId = familyId))
            "fetchChildUsers" -> unbox(Result.success(children))
            else -> error("Unexpected ${method.name}")
        }
    } as AuthRepository

    private fun unbox(value: Any?): Any? =
        if (value is Result<*>) {
            Result::class.java.getDeclaredMethod("unbox-impl").invoke(value)
        } else {
            value
        }

    private class FakeSettingsRepository : LiteracySettingsRepository {
        var getResult: suspend (String) -> Result<ChildLiteracySettings> =
            { childId -> Result.success(ChildLiteracySettings(childId = childId)) }
        var saveResult: (String, Int) -> Result<ChildLiteracySettings> =
            { childId, value ->
                Result.success(
                    ChildLiteracySettings(
                        childId = childId,
                        effectiveGroupSize = 6,
                        pendingGroupSize = value,
                        pendingEffectiveDate = "2026-12-05"
                    )
                )
            }

        val getCalls = mutableListOf<String>()
        val saveCalls = mutableListOf<Pair<String, Int>>()

        override suspend fun getSettings(childId: String): Result<ChildLiteracySettings> {
            getCalls += childId
            return getResult(childId)
        }

        override suspend fun setDailyGroupSize(
            childId: String,
            dailyGroupSize: Int
        ): Result<ChildLiteracySettings> {
            saveCalls += childId to dailyGroupSize
            return saveResult(childId, dailyGroupSize)
        }
    }

    private class FakePomodoroSettingsRepository : PomodoroSettingsRepository {
        var getResult: suspend (String) -> Result<ChildPomodoroSettings> =
            { childId -> Result.success(ChildPomodoroSettings(childId = childId, familyId = "family")) }
        var saveResult: suspend (String, String?) -> Result<ChildPomodoroSettings> =
            { childId, musicId ->
                Result.success(
                    ChildPomodoroSettings(
                        childId = childId,
                        familyId = "family",
                        alertMusicId = musicId
                    )
                )
            }

        val getCalls = mutableListOf<String>()
        val saveCalls = mutableListOf<Pair<String, String?>>()

        override suspend fun getSettings(childId: String): Result<ChildPomodoroSettings> {
            getCalls += childId
            return getResult(childId)
        }

        override suspend fun setAlertMusic(childId: String, musicId: String?): Result<ChildPomodoroSettings> {
            saveCalls += childId to musicId
            return saveResult(childId, musicId)
        }
    }

    private inner class FakeMusicRepository : AlarmBackgroundMusicRepository {
        var catalogResult: suspend () -> Result<List<AlarmBackgroundMusicAsset>> =
            { Result.success(listOf(operatedAsset("forest_morning", "森林清晨"))) }
        var uploadResult: suspend (String, FamilyAlarmMusicUpload) -> Result<AlarmBackgroundMusicAsset> =
            { _, upload ->
                Result.success(
                    familyAsset("family_00000000000000000000000000000001", upload.displayName)
                )
            }

        override suspend fun getPublishedMusic(): Result<List<AlarmBackgroundMusicAsset>> = catalogResult()
        override suspend fun createDownloadUrl(music: AlarmBackgroundMusicAsset): Result<String> =
            Result.success("https://example.invalid/signed")

        override suspend fun uploadFamilyMusic(
            familyId: String,
            upload: FamilyAlarmMusicUpload
        ): Result<AlarmBackgroundMusicAsset> = uploadResult(familyId, upload)
    }

    private fun createVm(
        children: List<ChildUserInfo> = listOf(child("a")),
        literacyRepo: LiteracySettingsRepository = FakeSettingsRepository(),
        pomodoroRepo: PomodoroSettingsRepository = FakePomodoroSettingsRepository(),
        musicRepo: AlarmBackgroundMusicRepository = FakeMusicRepository()
    ): ParameterSettingsViewModel = ParameterSettingsViewModel(
        auth(children),
        literacyRepo,
        pomodoroRepo,
        musicRepo
    ).also { views += it }

    private fun child(uid: String) = ChildUserInfo(uid = uid, name = "孩子$uid", totalPoints = 0)

    private fun operatedAsset(id: String, name: String) = AlarmBackgroundMusicAsset(
        id = id,
        name = name,
        version = "1",
        objectPath = "published/$id/1/background.mp3",
        mimeType = "audio/mpeg",
        sizeBytes = 102400,
        sha256 = "a".repeat(64),
        durationMs = 45000,
        storageBucket = AlarmBackgroundMusicStorage.OPERATED_BUCKET
    )

    private fun familyAsset(id: String, name: String) = AlarmBackgroundMusicAsset(
        id = id,
        name = name,
        version = "1",
        objectPath = "custom/12345678-1234-1234-1234-1234567890ab/$id/v1/background.ogg",
        mimeType = "audio/ogg",
        sizeBytes = 204800,
        sha256 = "b".repeat(64),
        durationMs = 60000,
        storageBucket = AlarmBackgroundMusicStorage.FAMILY_BUCKET
    )

    @Test
    fun defaultSettingsShowTodaySixAndAllowSave() = runTest(dispatcher) {
        val repository = FakeSettingsRepository()
        val vm = createVm(literacyRepo = repository)
        runCurrent()

        val state = vm.state.value
        assertEquals("a", state.selectedChildId)
        assertEquals(6, state.settings?.effectiveGroupSize)
        assertEquals("6", state.inputText)
        assertNull(state.loadError)
        assertTrue(state.canSave)
    }

    @Test
    fun loadFailureIsNotMaskedAsDefaultAndBlocksSave() = runTest(dispatcher) {
        val repository = FakeSettingsRepository().apply {
            getResult = { Result.failure(IllegalStateException("missing table")) }
        }
        val vm = createVm(literacyRepo = repository)
        runCurrent()

        val state = vm.state.value
        assertNull(state.settings)
        assertNotNull(state.loadError)
        assertEquals("", state.inputText)
        assertFalse(state.canSave)
        // 认字失败不阻断番茄钟提醒音乐加载与保存
        assertNotNull(state.pomodoroSettings)
        assertTrue(state.canSavePomodoroMusic)

        vm.save()
        runCurrent()
        assertTrue(repository.saveCalls.isEmpty())
    }

    @Test
    fun switchingChildCancelsOldLoadAndKeepsLatestChild() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val repository = FakeSettingsRepository().apply {
            getResult = { childId ->
                if (childId == "a") gate.await()
                Result.success(
                    ChildLiteracySettings(
                        childId = childId,
                        effectiveGroupSize = if (childId == "a") 8 else 9
                    )
                )
            }
        }
        val pomodoroRepo = FakePomodoroSettingsRepository().apply {
            getResult = { childId ->
                if (childId == "a") gate.await()
                Result.success(
                    ChildPomodoroSettings(
                        childId = childId,
                        familyId = "family",
                        alertMusicId = if (childId == "b") "forest_morning" else null
                    )
                )
            }
        }
        val vm = createVm(
            children = listOf(child("a"), child("b")),
            literacyRepo = repository,
            pomodoroRepo = pomodoroRepo
        )
        runCurrent()
        assertEquals("a", vm.state.value.selectedChildId)

        vm.selectChild("b")
        runCurrent()
        assertEquals("b", vm.state.value.selectedChildId)

        gate.complete(Unit)
        runCurrent()
        assertEquals("b", vm.state.value.selectedChildId)
        assertEquals(9, vm.state.value.settings?.effectiveGroupSize)
        assertEquals("forest_morning", vm.state.value.pomodoroSettings?.alertMusicId)
        assertEquals("forest_morning", vm.state.value.selectedPomodoroMusicId)
    }

    @Test
    fun inputValidationAcceptsOnlyOneToNinetyNine() = runTest(dispatcher) {
        val vm = createVm()
        runCurrent()

        vm.onInputChange("0")
        assertNotNull(vm.state.value.validationError)
        assertFalse(vm.state.value.canSave)

        vm.onInputChange("100")
        assertNotNull(vm.state.value.validationError)
        assertFalse(vm.state.value.canSave)

        vm.onInputChange("abc")
        assertNotNull(vm.state.value.validationError)
        assertFalse(vm.state.value.canSave)

        vm.onInputChange("1")
        assertNull(vm.state.value.validationError)
        assertTrue(vm.state.value.canSave)

        vm.onInputChange("99")
        assertNull(vm.state.value.validationError)
        assertTrue(vm.state.value.canSave)
    }

    @Test
    fun stepperStaysWithinRange() = runTest(dispatcher) {
        val vm = createVm()
        runCurrent()

        vm.onInputChange("1")
        vm.decrement()
        assertEquals("1", vm.state.value.inputText)

        vm.onInputChange("99")
        vm.increment()
        assertEquals("99", vm.state.value.inputText)
    }

    @Test
    fun saveShowsTodayUnchangedAndTomorrowEffective() = runTest(dispatcher) {
        val repository = FakeSettingsRepository()
        val vm = createVm(literacyRepo = repository)
        runCurrent()

        vm.onInputChange("8")
        vm.save()
        runCurrent()

        assertEquals(listOf("a" to 8), repository.saveCalls)
        val state = vm.state.value
        assertEquals(8, state.settings?.pendingGroupSize)
        assertEquals("8", state.inputText)
        assertNotNull(state.statusMessage)
        assertTrue(state.statusMessage!!.contains("今日仍为 6"))
        assertTrue(state.statusMessage!!.contains("12月5日"))
        assertTrue(state.statusMessage!!.contains("8 个/组"))
    }

    @Test
    fun revertingToCurrentValueClearsPendingChange() = runTest(dispatcher) {
        val repository = FakeSettingsRepository().apply {
            getResult = {
                Result.success(
                    ChildLiteracySettings(
                        childId = "a",
                        effectiveGroupSize = 6,
                        pendingGroupSize = 8,
                        pendingEffectiveDate = "2026-12-05"
                    )
                )
            }
            saveResult = { _, _ ->
                Result.success(ChildLiteracySettings(childId = "a", effectiveGroupSize = 6))
            }
        }
        val vm = createVm(literacyRepo = repository)
        runCurrent()
        assertEquals("8", vm.state.value.inputText)

        vm.onInputChange("6")
        vm.save()
        runCurrent()

        val state = vm.state.value
        assertNull(state.settings?.pendingGroupSize)
        assertEquals("6", state.inputText)
        assertNotNull(state.statusMessage)
        assertTrue(state.statusMessage!!.contains("取消次日变更"))
    }

    @Test
    fun saveFailureKeepsInputAndShowsSafeMessage() = runTest(dispatcher) {
        val repository = FakeSettingsRepository().apply {
            saveResult = { _, _ -> Result.failure(LiteracySettingsSaveFailed()) }
        }
        val vm = createVm(literacyRepo = repository)
        runCurrent()

        vm.onInputChange("8")
        vm.save()
        runCurrent()

        val state = vm.state.value
        assertEquals("8", state.inputText)
        assertNotNull(state.saveError)
        assertFalse(state.saveError!!.contains("http", ignoreCase = true))
        assertFalse(state.saveError!!.contains("token", ignoreCase = true))
        assertFalse(state.isSaving)
    }

    @Test
    fun pendingDateIsFormattedForDisplay() {
        assertEquals("12月5日", formatPendingDate("2026-12-05"))
        assertEquals("次日", formatPendingDate(null))
    }

    @Test
    fun pomodoroMusicSelectAndSaveAndRevertToDefault() = runTest(dispatcher) {
        val pomodoroRepo = FakePomodoroSettingsRepository()
        val vm = createVm(pomodoroRepo = pomodoroRepo)
        runCurrent()

        assertNull(vm.state.value.selectedPomodoroMusicId)
        assertEquals(1, vm.state.value.musicCatalog.size)

        vm.selectPomodoroMusic("forest_morning")
        vm.savePomodoroMusic()
        runCurrent()

        assertEquals("forest_morning", vm.state.value.pomodoroSettings?.alertMusicId)
        assertTrue(vm.state.value.pomodoroStatusMessage!!.contains("森林清晨"))

        vm.selectPomodoroMusic(null)
        vm.savePomodoroMusic()
        runCurrent()

        assertEquals(listOf("a" to "forest_morning", "a" to null), pomodoroRepo.saveCalls)
        assertNull(vm.state.value.pomodoroSettings?.alertMusicId)
        assertTrue(vm.state.value.pomodoroStatusMessage!!.contains("系统默认铃声"))
    }

    @Test
    fun pomodoroUploadAddsToCatalogAndAutoSelects() = runTest(dispatcher) {
        val vm = createVm()
        runCurrent()

        vm.uploadPomodoroMusic(
            FamilyAlarmMusicUpload(
                displayName = "妈妈晚安曲",
                mimeType = "audio/ogg",
                bytes = ByteArray(1024),
                durationMs = 45_000
            )
        )
        runCurrent()

        val state = vm.state.value
        assertFalse(state.isUploadingPomodoroMusic)
        assertNull(state.pomodoroUploadError)
        assertEquals("family_00000000000000000000000000000001", state.selectedPomodoroMusicId)
        assertTrue(state.musicCatalog.any { it.name == "妈妈晚安曲" })
    }

    @Test
    fun pomodoroUploadAndSaveFailuresAreSafeAndDoNotBlockLiteracy() = runTest(dispatcher) {
        val pomodoroRepo = FakePomodoroSettingsRepository().apply {
            saveResult = { _, _ -> Result.failure(PomodoroSettingsSaveFailed()) }
        }
        val musicRepo = FakeMusicRepository().apply {
            uploadResult = { _, _ -> Result.failure(IllegalStateException("https://secret.invalid?token=abc")) }
        }
        val vm = createVm(pomodoroRepo = pomodoroRepo, musicRepo = musicRepo)
        runCurrent()

        vm.uploadPomodoroMusic(
            FamilyAlarmMusicUpload("测试", "audio/mpeg", ByteArray(128), 35_000)
        )
        runCurrent()
        assertNotNull(vm.state.value.pomodoroUploadError)
        assertFalse(vm.state.value.pomodoroUploadError!!.contains("secret.invalid"))
        assertFalse(vm.state.value.pomodoroUploadError!!.contains("token"))

        vm.selectPomodoroMusic("forest_morning")
        vm.savePomodoroMusic()
        runCurrent()
        assertNotNull(vm.state.value.pomodoroSaveError)

        // 认字设置依然可以正常保存
        assertTrue(vm.state.value.canSave)
    }

    @Test
    fun pomodoroLoadFailureDoesNotBlockLiteracySettings() = runTest(dispatcher) {
        val pomodoroRepo = FakePomodoroSettingsRepository().apply {
            getResult = { Result.failure(PomodoroSettingsReadFailed()) }
        }
        val vm = createVm(pomodoroRepo = pomodoroRepo)
        runCurrent()

        val state = vm.state.value
        assertNotNull(state.pomodoroLoadError)
        assertFalse(state.canSavePomodoroMusic)
        assertNotNull(state.settings)
        assertTrue(state.canSave)
    }
}
