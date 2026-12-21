package com.lemonkids.kidtask.feature.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 覆盖顶栏手动刷新协调器的核心约束：防重入连点、最短 500ms 动画窗口、双流均完成后结束与 5,000ms 超时复位。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ManualRefreshCoordinatorTest {

    @Test
    fun `刷新进行中阻止重复触发，结束后恢复可再次触发`() = runTest {
        val coordinator = ManualRefreshCoordinator()
        var triggerCalls = 0
        var finishedCalls = 0

        assertTrue(coordinator.tryStart())
        assertFalse(coordinator.tryStart())

        launch(start = CoroutineStart.UNDISPATCHED) {
            coordinator.execute(
                trigger = { triggerCalls += 1 },
                onFinished = { finishedCalls += 1 }
            )
        }

        // 未完成前连点应被拒绝
        assertFalse(coordinator.tryStart())
        assertEquals(1, triggerCalls)
        assertEquals(0, finishedCalls)

        coordinator.onTasksEmitted()
        coordinator.onPointsEmitted()
        advanceTimeBy(500)
        runCurrent()

        assertEquals(1, finishedCalls)
        assertTrue(coordinator.tryStart())
    }

    @Test
    fun `双流立即就绪时仍至少保持 500ms 刷新反馈窗口`() = runTest {
        val coordinator = ManualRefreshCoordinator()
        var isRefreshing = true

        assertTrue(coordinator.tryStart())
        launch(start = CoroutineStart.UNDISPATCHED) {
            coordinator.execute(
                trigger = {
                    coordinator.onTasksEmitted()
                    coordinator.onPointsEmitted()
                },
                onFinished = { isRefreshing = false }
            )
        }

        advanceTimeBy(499)
        runCurrent()
        assertTrue("不满 500ms 不应提前结束旋转反馈", isRefreshing)

        advanceTimeBy(1)
        runCurrent()
        assertFalse("满 500ms 且双流均已完成应立即复位", isRefreshing)
    }

    @Test
    fun `仅单一流发射时不提前结束，双流均在本轮发射后才结束`() = runTest {
        val coordinator = ManualRefreshCoordinator()
        // 本轮刷新之前已有历史发射，不能误算为本轮完成
        coordinator.onTasksEmitted()
        coordinator.onPointsEmitted()
        assertEquals(1L, coordinator.currentTasksEmissionCount)
        assertEquals(1L, coordinator.currentPointsEmissionCount)

        var isRefreshing = true
        assertTrue(coordinator.tryStart())
        launch(start = CoroutineStart.UNDISPATCHED) {
            coordinator.execute(
                trigger = {},
                onFinished = { isRefreshing = false }
            )
        }

        advanceTimeBy(200)
        coordinator.onTasksEmitted()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue("仅任务流更新而积分流尚未更新时应继续等待", isRefreshing)

        coordinator.onPointsEmitted()
        runCurrent()
        assertFalse("已超过 500ms 且双流均在本轮完成后应立即结束", isRefreshing)
    }

    @Test
    fun `断网或无响应时达到 5000ms 超时兜底自动复位`() = runTest {
        val coordinator = ManualRefreshCoordinator()
        var isRefreshing = true

        assertTrue(coordinator.tryStart())
        launch(start = CoroutineStart.UNDISPATCHED) {
            coordinator.execute(
                trigger = {},
                onFinished = { isRefreshing = false }
            )
        }

        // 即使其中一个流已经发射，另一个流一直不来也必须在 5,000ms 兜底复位
        coordinator.onTasksEmitted()
        advanceTimeBy(4_999)
        runCurrent()
        assertTrue("未满 5,000ms 超时前不应提前复位", isRefreshing)

        advanceTimeBy(1)
        runCurrent()
        assertFalse("达到 5,000ms 超时后必须复位可点击状态", isRefreshing)
        assertTrue(coordinator.tryStart())
    }

    @Test
    fun `协程被取消时也会释放占用并复位刷新状态`() = runTest {
        val coordinator = ManualRefreshCoordinator()
        var finishedCalls = 0
        var cancelled = false

        assertTrue(coordinator.tryStart())
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                coordinator.execute(
                    trigger = {},
                    onFinished = { finishedCalls += 1 }
                )
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            }
        }

        job.cancelAndJoin()
        assertTrue(cancelled)
        assertEquals(1, finishedCalls)
        assertTrue(coordinator.tryStart())
    }

    @Test
    fun `HomeUiState 默认不处于手动刷新中且不耦合全屏 loading`() {
        val state = HomeUiState()
        assertFalse(state.isManualRefreshing)
        assertFalse(state.isLoading)
    }
}
