package com.lemonkids.parent.feature.profile

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.model.ChildPointsSummary
import com.lemonkids.shared.model.PointAdjustmentResult
import com.lemonkids.shared.model.PointRecord
import com.lemonkids.shared.model.Reward
import com.lemonkids.shared.model.RewardSnapshot
import com.lemonkids.shared.model.User
import com.lemonkids.shared.model.UserRole
import com.lemonkids.shared.repository.AuthRepository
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
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RewardManageViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val views = mutableListOf<RewardManageViewModel>()

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun teardown() {
        views.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }

    private fun auth(familyId: String = "family-1", role: UserRole = UserRole.PARENT): AuthRepository =
        Proxy.newProxyInstance(
            AuthRepository::class.java.classLoader,
            arrayOf(AuthRepository::class.java)
        ) { _, method, _ ->
            when (method.name.substringBefore('-')) {
                "observeCurrentUser" -> flowOf(User(uid = "parent-1", familyId = familyId, role = role))
                else -> error("Unexpected ${method.name}")
            }
        } as AuthRepository

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clear = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clear) data.clear()
                pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }
    }

    private fun fakeContext(prefs: SharedPreferences = InMemorySharedPreferences()): Context =
        object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        }

    private class FakeRewardRepository(initial: List<Reward>) : RewardRepository {
        val storedRewards = initial.toMutableList()
        val deletedRewardCalls = mutableListOf<Pair<String, String>>()
        val deletedImageCalls = mutableListOf<Pair<String, String>>()
        var deleteRewardHandler: suspend (String, String) -> Result<String?> = { rewardId, _ ->
            val removed = storedRewards.firstOrNull { it.id == rewardId }
            storedRewards.removeAll { it.id == rewardId }
            Result.success(removed?.imagePath)
        }
        var deleteImageHandler: suspend (String, String) -> Result<Unit> = { _, _ -> Result.success(Unit) }

        override suspend fun getAllRewards(familyId: String): Result<List<Reward>> =
            Result.success(storedRewards.filter { it.familyId == familyId })

        override suspend fun deleteReward(rewardId: String, familyId: String): Result<String?> {
            deletedRewardCalls += rewardId to familyId
            return deleteRewardHandler(rewardId, familyId)
        }

        override suspend fun deleteRewardImage(familyId: String, imagePath: String): Result<Unit> {
            deletedImageCalls += familyId to imagePath
            return deleteImageHandler(familyId, imagePath)
        }

        override suspend fun createRewardImageUrl(familyId: String, imagePath: String): Result<String> =
            Result.success("https://signed.local/$imagePath")

        override fun observeRewards(familyId: String): Flow<List<Reward>> = emptyFlow()
        override suspend fun createReward(reward: Reward): Result<String> = error("unused")
        override suspend fun updateReward(reward: Reward): Result<Unit> = error("unused")
        override suspend fun uploadRewardImage(familyId: String, jpegBytes: ByteArray): Result<String> = error("unused")
        override suspend fun setRewardActive(rewardId: String, familyId: String, active: Boolean): Result<Unit> = error("unused")
        override suspend fun getRewardSnapshot(familyId: String, childId: String): Result<RewardSnapshot> = error("unused")
        override suspend fun getChildPointsSummary(childId: String): Result<ChildPointsSummary> = error("unused")
        override suspend fun adjustChildPoints(childId: String, amount: Int, reason: String?): Result<PointAdjustmentResult> = error("unused")
        override suspend fun redeemReward(rewardId: String, childId: String, requestId: String): Result<Unit> = error("unused")
        override suspend fun cancelRewardRedemption(redemptionId: String, childId: String): Result<Unit> = error("unused")
        override suspend fun useRewardRedemption(redemptionId: String, childId: String): Result<Unit> = error("unused")
        override fun requestPointsRefresh() {}
        override fun observePointRecords(childId: String): Flow<List<PointRecord>> = emptyFlow()
        override fun getCurrentPoints(childId: String): Flow<Int> = emptyFlow()
    }

    private fun reward(id: String, imagePath: String? = null, featured: Boolean = false) = Reward(
        id = id,
        familyId = "family-1",
        title = "奖励 $id",
        cost = 20,
        repeatable = !featured,
        isActive = true,
        imagePath = imagePath,
        isFeatured = featured
    )

    @Test
    fun deleteRemovesRewardAndCleansUpImage() = runTest {
        val imagePath = "family-1/11111111-1111-1111-1111-111111111111.jpg"
        val r1 = reward("r1", imagePath = imagePath, featured = true)
        val r2 = reward("r2")
        val repo = FakeRewardRepository(listOf(r1, r2))
        val vm = RewardManageViewModel(repo, auth(), fakeContext()).also { views += it }
        advanceUntilIdle()
        assertEquals(listOf("r1", "r2"), vm.uiState.value.rewards.map { it.id })

        vm.delete(r1)
        advanceUntilIdle()

        assertEquals(listOf("r1" to "family-1"), repo.deletedRewardCalls)
        assertEquals(listOf("family-1" to imagePath), repo.deletedImageCalls)
        assertEquals(listOf("r2"), vm.uiState.value.rewards.map { it.id })
        assertFalse(vm.uiState.value.isBusy)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun deleteQueuesImageCleanupRetryWhenStorageDeleteFails() = runTest {
        val imagePath = "family-1/22222222-2222-2222-2222-222222222222.jpg"
        val r1 = reward("r1", imagePath = imagePath)
        val prefs = InMemorySharedPreferences()
        val repo = FakeRewardRepository(listOf(r1)).apply {
            var attempts = 0
            deleteImageHandler = { _, _ ->
                attempts++
                if (attempts <= 2) Result.failure(IllegalStateException("storage offline"))
                else Result.success(Unit)
            }
        }
        val vm = RewardManageViewModel(repo, auth(), fakeContext(prefs)).also { views += it }
        advanceUntilIdle()

        vm.delete(r1)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.rewards.isEmpty())
        assertNull(vm.uiState.value.errorMessage)
        assertEquals(2, repo.deletedImageCalls.size)
        assertEquals(setOf(imagePath), prefs.getStringSet("paths", mutableSetOf()))

        vm.refresh()
        advanceUntilIdle()

        assertEquals(3, repo.deletedImageCalls.size)
        assertTrue(prefs.getStringSet("paths", mutableSetOf()).orEmpty().isEmpty())
    }

    @Test
    fun deleteFailureKeepsRewardAndShowsError() = runTest {
        val r1 = reward("r1")
        val repo = FakeRewardRepository(listOf(r1)).apply {
            deleteRewardHandler = { _, _ -> Result.failure(IllegalStateException("network timeout")) }
        }
        val vm = RewardManageViewModel(repo, auth(), fakeContext()).also { views += it }
        advanceUntilIdle()

        vm.delete(r1)
        advanceUntilIdle()

        assertEquals(listOf("r1"), vm.uiState.value.rewards.map { it.id })
        assertEquals("删除奖励失败：network timeout", vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isBusy)
    }

    @Test
    fun concurrentDeleteIsIgnoredWhileOperating() = runTest {
        val gate = CompletableDeferred<Result<String?>>()
        val r1 = reward("r1")
        val r2 = reward("r2")
        val repo = FakeRewardRepository(listOf(r1, r2)).apply {
            deleteRewardHandler = { _, _ -> gate.await() }
        }
        val vm = RewardManageViewModel(repo, auth(), fakeContext()).also { views += it }
        advanceUntilIdle()

        vm.delete(r1)
        runCurrent()
        assertTrue(vm.uiState.value.isBusy)

        vm.delete(r2)
        runCurrent()
        assertEquals(1, repo.deletedRewardCalls.size)

        repo.storedRewards.removeAll { it.id == "r1" }
        gate.complete(Result.success(null))
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isBusy)
        assertEquals(listOf("r2"), vm.uiState.value.rewards.map { it.id })
    }

    @Test
    fun deleteSkipsStorageCleanupWhenServerRetainsRedeemedImage() = runTest {
        val imagePath = "family-1/33333333-3333-3333-3333-333333333333.jpg"
        val r1 = reward("r1", imagePath = imagePath)
        val prefs = InMemorySharedPreferences()
        val repo = FakeRewardRepository(listOf(r1)).apply {
            deleteRewardHandler = { rewardId, _ ->
                storedRewards.removeAll { it.id == rewardId }
                Result.success(null)
            }
        }
        val vm = RewardManageViewModel(repo, auth(), fakeContext(prefs)).also { views += it }
        advanceUntilIdle()

        vm.delete(r1)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.rewards.isEmpty())
        assertTrue(repo.deletedImageCalls.isEmpty())
        assertTrue(prefs.getStringSet("paths", mutableSetOf()).orEmpty().isEmpty())
        assertNull(vm.uiState.value.errorMessage)
    }
}
