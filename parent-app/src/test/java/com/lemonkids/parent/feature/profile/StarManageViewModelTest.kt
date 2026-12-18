package com.lemonkids.parent.feature.profile

import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.model.ChildPointsSummary
import com.lemonkids.shared.model.PointAdjustmentResult
import com.lemonkids.shared.model.PointRecord
import com.lemonkids.shared.model.PointRecordType
import com.lemonkids.shared.model.Reward
import com.lemonkids.shared.model.RewardSnapshot
import com.lemonkids.shared.model.User
import com.lemonkids.shared.repository.AuthRepository
import com.lemonkids.shared.repository.ChildUserInfo
import com.lemonkids.shared.repository.RewardRepository
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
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
class StarManageViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val views = mutableListOf<androidx.lifecycle.ViewModel>()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun teardown() {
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

    private class FakeRewardRepository : RewardRepository {
        var summaryResult: suspend (String) -> Result<ChildPointsSummary> = { childId ->
            Result.success(
                ChildPointsSummary(
                    childId = childId,
                    balance = 3,
                    monthlyPoints = 12,
                    records = emptyList()
                )
            )
        }
        var adjustResult: suspend (String, Int, String?) -> Result<PointAdjustmentResult> =
            { _, amount, _ ->
                Result.success(
                    PointAdjustmentResult(
                        balance = 3 + amount,
                        monthlyPoints = 12 + amount,
                        recordId = "rec-1"
                    )
                )
            }

        val summaryCalls = mutableListOf<String>()
        val adjustCalls = mutableListOf<Triple<String, Int, String?>>()

        override suspend fun getChildPointsSummary(childId: String): Result<ChildPointsSummary> {
            summaryCalls += childId
            return summaryResult(childId)
        }

        override suspend fun adjustChildPoints(
            childId: String,
            amount: Int,
            reason: String?
        ): Result<PointAdjustmentResult> {
            adjustCalls += Triple(childId, amount, reason)
            return adjustResult(childId, amount, reason)
        }

        override fun observeRewards(familyId: String): Flow<List<Reward>> = emptyFlow()
        override suspend fun getAllRewards(familyId: String): Result<List<Reward>> = error("unused")
        override suspend fun createReward(reward: Reward): Result<String> = error("unused")
        override suspend fun updateReward(reward: Reward): Result<Unit> = error("unused")
        override suspend fun uploadRewardImage(familyId: String, jpegBytes: ByteArray): Result<String> = error("unused")
        override suspend fun deleteRewardImage(familyId: String, imagePath: String): Result<Unit> = error("unused")
        override suspend fun createRewardImageUrl(familyId: String, imagePath: String): Result<String> = error("unused")
        override suspend fun setRewardActive(rewardId: String, familyId: String, active: Boolean): Result<Unit> = error("unused")
        override suspend fun deleteReward(rewardId: String, familyId: String): Result<String?> = error("unused")
        override suspend fun getRewardSnapshot(familyId: String, childId: String): Result<RewardSnapshot> = error("unused")
        override suspend fun redeemReward(rewardId: String, childId: String, requestId: String): Result<Unit> = error("unused")
        override suspend fun cancelRewardRedemption(redemptionId: String, childId: String): Result<Unit> = error("unused")
        override suspend fun useRewardRedemption(redemptionId: String, childId: String): Result<Unit> = error("unused")
        override fun requestPointsRefresh() = Unit
        override fun observePointRecords(childId: String): Flow<List<PointRecord>> = emptyFlow()
        override fun getCurrentPoints(childId: String): Flow<Int> = emptyFlow()
    }

    private fun child(uid: String, name: String = "孩子$uid") =
        ChildUserInfo(uid = uid, name = name, totalPoints = 0)

    @Test
    fun singleChildAutoSelectedAndSummaryLoaded() = runTest(dispatcher) {
        val repository = FakeRewardRepository().apply {
            summaryResult = { childId ->
                Result.success(
                    ChildPointsSummary(
                        childId = childId,
                        balance = -4,
                        monthlyPoints = 7,
                        records = listOf(
                            PointRecord(
                                id = "r1",
                                childId = childId,
                                amount = -10,
                                balance = -4,
                                reason = "家长扣星",
                                type = PointRecordType.MANUAL,
                                timestamp = "2026-12-08T06:10:00+00:00"
                            )
                        )
                    )
                )
            }
        }
        val vm = StarManageViewModel(auth(listOf(child("a"))), repository).also { views += it }
        runCurrent()

        val state = vm.state.value
        assertEquals("a", state.selectedChildId)
        assertEquals(-4, state.summary?.balance)
        assertEquals(7, state.summary?.monthlyPoints)
        assertEquals(1, state.summary?.records?.size)
        assertNull(state.loadError)
    }

    @Test
    fun loadFailureIsNotMaskedAsZeroAndBlocksSubmit() = runTest(dispatcher) {
        val repository = FakeRewardRepository().apply {
            summaryResult = { Result.failure(IllegalStateException("network down")) }
        }
        val vm = StarManageViewModel(auth(listOf(child("a"))), repository).also { views += it }
        runCurrent()

        val state = vm.state.value
        assertNull(state.summary)
        assertNotNull(state.loadError)
        assertFalse(state.canSubmit)

        vm.onAmountChange("5")
        vm.requestSubmit()
        vm.confirmSubmit()
        runCurrent()
        assertTrue(repository.adjustCalls.isEmpty())
    }

    @Test
    fun switchingChildCancelsOldLoadAndKeepsLatestChild() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val repository = FakeRewardRepository().apply {
            summaryResult = { childId ->
                if (childId == "a") gate.await()
                Result.success(
                    ChildPointsSummary(
                        childId = childId,
                        balance = if (childId == "a") 1 else 20,
                        monthlyPoints = if (childId == "a") 2 else 30,
                        records = emptyList()
                    )
                )
            }
        }
        val vm = StarManageViewModel(auth(listOf(child("a"), child("b"))), repository).also { views += it }
        runCurrent()
        assertEquals("a", vm.state.value.selectedChildId)

        vm.selectChild("b")
        runCurrent()
        assertEquals("b", vm.state.value.selectedChildId)

        gate.complete(Unit)
        runCurrent()
        assertEquals("b", vm.state.value.selectedChildId)
        assertEquals(20, vm.state.value.summary?.balance)
    }

    @Test
    fun invalidInputsAreBlockedAndOneToNinetyNineAllowed() = runTest(dispatcher) {
        val vm = StarManageViewModel(auth(listOf(child("a"))), FakeRewardRepository()).also { views += it }
        runCurrent()

        vm.onAmountChange("0")
        assertNotNull(vm.state.value.validationError)
        assertFalse(vm.state.value.canSubmit)

        vm.onAmountChange("100")
        assertNotNull(vm.state.value.validationError)
        assertFalse(vm.state.value.canSubmit)

        vm.onAmountChange("abc")
        assertFalse(vm.state.value.canSubmit)

        vm.onAmountChange("99")
        assertNull(vm.state.value.validationError)
        assertTrue(vm.state.value.canSubmit)

        vm.onReasonChange("a".repeat(101))
        assertNotNull(vm.state.value.validationError)
        assertFalse(vm.state.value.canSubmit)
    }

    @Test
    fun deductionCanGoNegativeAfterConfirmDialogAndRefreshesSummary() = runTest(dispatcher) {
        var currentBalance = 3
        var currentMonthly = 10
        val records = mutableListOf<PointRecord>()
        val repository = FakeRewardRepository().apply {
            summaryResult = { childId ->
                Result.success(
                    ChildPointsSummary(
                        childId = childId,
                        balance = currentBalance,
                        monthlyPoints = currentMonthly,
                        records = records.toList()
                    )
                )
            }
            adjustResult = { childId, amount, reason ->
                currentBalance += amount
                currentMonthly += amount
                records.add(
                    0,
                    PointRecord(
                        id = "rec-new",
                        childId = childId,
                        amount = amount,
                        balance = currentBalance,
                        reason = reason ?: "家长扣星",
                        type = PointRecordType.MANUAL,
                        timestamp = "2026-12-08T06:20:00Z"
                    )
                )
                Result.success(
                    PointAdjustmentResult(
                        balance = currentBalance,
                        monthlyPoints = currentMonthly,
                        recordId = "rec-new"
                    )
                )
            }
        }

        val vm = StarManageViewModel(auth(listOf(child("a"))), repository).also { views += it }
        runCurrent()

        vm.selectDirection(false)
        vm.selectQuickAmount(5)
        vm.onReasonChange("  未按时完成作业  ")
        assertEquals(-2, vm.state.value.projectedBalance)

        vm.requestSubmit()
        assertTrue(vm.state.value.showConfirmDialog)

        vm.confirmSubmit()
        runCurrent()

        assertEquals(listOf(Triple("a", -5, "未按时完成作业")), repository.adjustCalls)
        val state = vm.state.value
        assertFalse(state.showConfirmDialog)
        assertEquals(-2, state.summary?.balance)
        assertEquals(5, state.summary?.monthlyPoints)
        assertEquals(1, state.summary?.records?.size)
        assertEquals("", state.amountInput)
        assertEquals("", state.reasonInput)
        assertNotNull(state.statusMessage)
    }

    @Test
    fun submitFailureKeepsUserInputAndHidesRawException() = runTest(dispatcher) {
        val repository = FakeRewardRepository().apply {
            adjustResult = { _, _, _ ->
                Result.failure(IllegalStateException("http://secret-token-leak"))
            }
        }
        val vm = StarManageViewModel(auth(listOf(child("a"))), repository).also { views += it }
        runCurrent()

        vm.onAmountChange("5")
        vm.onReasonChange("主动收拾房间")
        vm.requestSubmit()
        vm.confirmSubmit()
        runCurrent()

        val state = vm.state.value
        assertFalse(state.isSubmitting)
        assertEquals("5", state.amountInput)
        assertEquals("主动收拾房间", state.reasonInput)
        assertNotNull(state.submitError)
        assertFalse(state.submitError!!.contains("http", ignoreCase = true))
        assertFalse(state.submitError!!.contains("token", ignoreCase = true))
    }

    @Test
    fun timestampFormatsInBeijingTimezone() {
        assertEquals("2026-12-08 14:10", formatBeijingTimestamp("2026-12-08T06:10:00Z"))
        assertEquals("2026-12-08 14:10", formatBeijingTimestamp("2026-12-08T06:10:00+00:00"))
    }
}
