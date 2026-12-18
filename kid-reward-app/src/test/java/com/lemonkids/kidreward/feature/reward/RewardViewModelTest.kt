package com.lemonkids.kidreward.feature.reward

import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.auth.TaskSessionUnavailableException
import com.lemonkids.shared.model.ChildPointsSummary
import com.lemonkids.shared.model.PointAdjustmentResult
import com.lemonkids.shared.model.PointRecord
import com.lemonkids.shared.model.Reward
import com.lemonkids.shared.model.RewardRedemption
import com.lemonkids.shared.model.RewardRedemptionStatus
import com.lemonkids.shared.model.RewardSnapshot
import com.lemonkids.shared.model.User
import com.lemonkids.shared.repository.AuthRepository
import com.lemonkids.shared.repository.RewardRepository
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RewardViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val viewModels = mutableListOf<RewardViewModel>()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun teardown() {
        viewModels.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }

    private fun auth(childId: String = "child-1", familyId: String = "family-1"): AuthRepository =
        Proxy.newProxyInstance(
            AuthRepository::class.java.classLoader,
            arrayOf(AuthRepository::class.java)
        ) { _, method, _ ->
            when (method.name.substringBefore('-')) {
                "observeCurrentUser" -> flowOf(User(uid = childId, familyId = familyId, name = "乐乐"))
                "getCurrentUserId" -> childId
                else -> error("Unexpected ${method.name}")
            }
        } as AuthRepository

    private class FakeRewardRepository(
        private val responses: ArrayDeque<Result<RewardSnapshot>>
    ) : RewardRepository {
        var snapshotCalls = 0
        var pointsRefreshes = 0
        val signedPaths = mutableListOf<String>()

        override suspend fun getRewardSnapshot(familyId: String, childId: String): Result<RewardSnapshot> {
            snapshotCalls++
            return if (responses.size > 1) responses.removeFirst() else responses.first()
        }

        override suspend fun createRewardImageUrl(familyId: String, imagePath: String): Result<String> {
            signedPaths += imagePath
            return Result.success("signed:$imagePath")
        }

        override fun requestPointsRefresh() {
            pointsRefreshes++
        }

        override fun observeRewards(familyId: String): Flow<List<Reward>> = emptyFlow()
        override suspend fun getAllRewards(familyId: String): Result<List<Reward>> = error("unused")
        override suspend fun createReward(reward: Reward): Result<String> = error("unused")
        override suspend fun updateReward(reward: Reward): Result<Unit> = error("unused")
        override suspend fun uploadRewardImage(familyId: String, jpegBytes: ByteArray): Result<String> = error("unused")
        override suspend fun deleteRewardImage(familyId: String, imagePath: String): Result<Unit> = error("unused")
        override suspend fun setRewardActive(rewardId: String, familyId: String, active: Boolean): Result<Unit> = error("unused")
        override suspend fun deleteReward(rewardId: String, familyId: String): Result<String?> = error("unused")
        override suspend fun getChildPointsSummary(childId: String): Result<ChildPointsSummary> = error("unused")
        override suspend fun adjustChildPoints(childId: String, amount: Int, reason: String?): Result<PointAdjustmentResult> = error("unused")
        override suspend fun redeemReward(rewardId: String, childId: String, requestId: String): Result<Unit> = error("unused")
        override suspend fun cancelRewardRedemption(redemptionId: String, childId: String): Result<Unit> = error("unused")
        override suspend fun useRewardRedemption(redemptionId: String, childId: String): Result<Unit> = error("unused")
        override fun observePointRecords(childId: String): Flow<List<PointRecord>> = emptyFlow()
        override fun getCurrentPoints(childId: String): Flow<Int> = emptyFlow()
    }

    private fun snapshot(balance: Int, monthlyEarned: Int = balance) = RewardSnapshot(
        rewards = emptyList(),
        redemptions = emptyList(),
        unavailableOneTimeIds = emptySet(),
        legacyRedemptions = emptyList(),
        balance = balance,
        monthlyEarned = monthlyEarned
    )

    private fun createViewModel(
        repo: RewardRepository,
        retryDelays: List<Long> = listOf(600L, 1200L),
        loggedErrors: MutableList<Throwable> = mutableListOf()
    ): RewardViewModel = RewardViewModel(
        authRepository = auth(),
        rewardRepository = repo,
        clockMillis = { 1_000L },
        resumeRetryDelaysMillis = retryDelays,
        logError = { _, error -> loggedErrors += error }
    ).also { viewModels += it }

    @Test fun refreshOnResumeRetriesTransientEmptyListAndRecovers() = runTest {
        val repo = FakeRewardRepository(
            ArrayDeque(
                listOf(
                    Result.success(snapshot(balance = 10)),
                    Result.failure(NoSuchElementException("List is empty.")),
                    Result.success(snapshot(balance = 15))
                )
            )
        )
        val logged = mutableListOf<Throwable>()
        val vm = createViewModel(repo, loggedErrors = logged)
        advanceUntilIdle()
        assertEquals(10, vm.uiState.value.snapshot?.balance)

        vm.refreshOnResume()
        runCurrent()
        assertEquals(2, repo.snapshotCalls)
        assertNull(vm.uiState.value.error)

        advanceTimeBy(600)
        runCurrent()
        assertEquals(3, repo.snapshotCalls)
        assertEquals(15, vm.uiState.value.snapshot?.balance)
        assertNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.refreshing)
        assertEquals(0, logged.size)
    }

    @Test fun refreshOnResumeShowsErrorAfterAllRetriesFail() = runTest {
        val repo = FakeRewardRepository(
            ArrayDeque(
                listOf(
                    Result.success(snapshot(balance = 10)),
                    Result.failure(IllegalStateException("network 1")),
                    Result.failure(IllegalStateException("network 2")),
                    Result.failure(IllegalStateException("network 3"))
                )
            )
        )
        val logged = mutableListOf<Throwable>()
        val vm = createViewModel(repo, loggedErrors = logged)
        advanceUntilIdle()

        vm.refreshOnResume()
        advanceUntilIdle()
        assertEquals(4, repo.snapshotCalls)
        assertEquals("奖励读取失败，请稍后重试；若持续失败，请反馈日志", vm.uiState.value.error)
        assertFalse(vm.uiState.value.refreshing)
        assertEquals(1, logged.size)
    }

    @Test fun refreshOnResumeStopsWithoutErrorBannerWhenSessionUnavailable() = runTest {
        val repo = FakeRewardRepository(
            ArrayDeque(
                listOf(
                    Result.success(snapshot(balance = 10)),
                    Result.failure(TaskSessionUnavailableException())
                )
            )
        )
        val logged = mutableListOf<Throwable>()
        val vm = createViewModel(repo, loggedErrors = logged)
        advanceUntilIdle()

        vm.refreshOnResume()
        advanceUntilIdle()
        assertEquals(2, repo.snapshotCalls)
        assertNull(vm.uiState.value.error)
        assertNotNull(vm.uiState.value.snapshot)
        assertFalse(vm.uiState.value.loading)
        assertFalse(vm.uiState.value.refreshing)
        assertEquals(0, logged.size)
    }

    @Test fun manualRefreshDoesNotAutoRetryOnFailure() = runTest {
        val repo = FakeRewardRepository(
            ArrayDeque(
                listOf(
                    Result.success(snapshot(balance = 10)),
                    Result.failure(IllegalStateException("offline"))
                )
            )
        )
        val vm = createViewModel(repo)
        advanceUntilIdle()

        vm.refresh()
        advanceUntilIdle()
        assertEquals(2, repo.snapshotCalls)
        assertEquals("奖励读取失败，请稍后重试；若持续失败，请反馈日志", vm.uiState.value.error)
    }

    @Test fun refreshSignsDeletedAndActiveRewardImagesWithoutDuplicateSigning() = runTest {
        val snap = RewardSnapshot(
            rewards = listOf(
                Reward(id = "r1", familyId = "family-1", title = "活跃奖励", cost = 10, imagePath = "family-1/a.jpg")
            ),
            redemptions = listOf(
                RewardRedemption(
                    id = "d-deleted",
                    familyId = "family-1",
                    childId = "child-1",
                    rewardId = "r-deleted",
                    title = "已删奖励",
                    cost = 20,
                    repeatable = true,
                    status = RewardRedemptionStatus.HELD,
                    redeemedAt = "2026-12-18T08:00:00Z",
                    imagePath = "family-1/deleted.jpg"
                ),
                RewardRedemption(
                    id = "d-active-1",
                    familyId = "family-1",
                    childId = "child-1",
                    rewardId = "r1",
                    title = "活跃奖励",
                    cost = 10,
                    repeatable = true,
                    status = RewardRedemptionStatus.USED,
                    redeemedAt = "2026-12-18T08:05:00Z",
                    usedAt = "2026-12-18T09:00:00Z",
                    imagePath = "family-1/a.jpg"
                ),
                RewardRedemption(
                    id = "d-active-2",
                    familyId = "family-1",
                    childId = "child-1",
                    rewardId = "r1",
                    title = "活跃奖励",
                    cost = 10,
                    repeatable = true,
                    status = RewardRedemptionStatus.CANCELLED,
                    redeemedAt = "2026-12-18T08:10:00Z",
                    cancelledAt = "2026-12-18T09:10:00Z",
                    imagePath = "family-1/a.jpg"
                )
            ),
            unavailableOneTimeIds = emptySet(),
            legacyRedemptions = emptyList(),
            balance = 30,
            monthlyEarned = 30
        )
        val repo = FakeRewardRepository(ArrayDeque(listOf(Result.success(snap))))
        val vm = createViewModel(repo)
        advanceUntilIdle()

        assertEquals(mapOf("r1" to "signed:family-1/a.jpg"), vm.uiState.value.imageUrls)
        assertEquals(
            mapOf(
                "d-deleted" to "signed:family-1/deleted.jpg",
                "d-active-1" to "signed:family-1/a.jpg",
                "d-active-2" to "signed:family-1/a.jpg"
            ),
            vm.uiState.value.redemptionImageUrls
        )
        assertEquals(listOf("family-1/a.jpg", "family-1/deleted.jpg").sorted(), repo.signedPaths.sorted())
    }
}
