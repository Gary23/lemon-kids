package com.lemonkids.parent.feature.profile

import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.model.ChildLiteracySettings
import com.lemonkids.shared.model.User
import com.lemonkids.shared.repository.AuthRepository
import com.lemonkids.shared.repository.ChildUserInfo
import com.lemonkids.shared.repository.LiteracySettingsRepository
import com.lemonkids.shared.repository.impl.LiteracySettingsSaveFailed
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

    private fun child(uid: String) = ChildUserInfo(uid = uid, name = "孩子$uid", totalPoints = 0)

    @Test
    fun defaultSettingsShowTodaySixAndAllowSave() = runTest(dispatcher) {
        val repository = FakeSettingsRepository()
        val vm = ParameterSettingsViewModel(auth(listOf(child("a"))), repository).also { views += it }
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
        val vm = ParameterSettingsViewModel(auth(listOf(child("a"))), repository).also { views += it }
        runCurrent()

        val state = vm.state.value
        assertNull(state.settings)
        assertNotNull(state.loadError)
        assertEquals("", state.inputText)
        assertFalse(state.canSave)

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
        val vm = ParameterSettingsViewModel(
            auth(listOf(child("a"), child("b"))),
            repository
        ).also { views += it }
        runCurrent()
        assertEquals("a", vm.state.value.selectedChildId)

        vm.selectChild("b")
        runCurrent()
        assertEquals("b", vm.state.value.selectedChildId)

        gate.complete(Unit)
        runCurrent()
        assertEquals("b", vm.state.value.selectedChildId)
        assertEquals(9, vm.state.value.settings?.effectiveGroupSize)
    }

    @Test
    fun inputValidationAcceptsOnlyOneToNinetyNine() = runTest(dispatcher) {
        val vm = ParameterSettingsViewModel(auth(listOf(child("a"))), FakeSettingsRepository())
            .also { views += it }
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
        val vm = ParameterSettingsViewModel(auth(listOf(child("a"))), FakeSettingsRepository())
            .also { views += it }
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
        val vm = ParameterSettingsViewModel(auth(listOf(child("a"))), repository).also { views += it }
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
        val vm = ParameterSettingsViewModel(auth(listOf(child("a"))), repository).also { views += it }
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
        val vm = ParameterSettingsViewModel(auth(listOf(child("a"))), repository).also { views += it }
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
}
