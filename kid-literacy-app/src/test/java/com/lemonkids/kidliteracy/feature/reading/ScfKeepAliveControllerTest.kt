package com.lemonkids.kidliteracy.feature.reading

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScfKeepAliveControllerTest {
    @Test
    fun slidingWindowStopsAfter30MinutesAndHeartbeatNeverExtendsActiveWindow() {
        var now = 1_000_000L
        val controller = ScfKeepAliveController(
            clock = { now },
            healthPinger = { true }
        )

        // 进入前台触发活跃窗口，立即记一次服务端预热触达
        controller.onAppForeground()
        controller.recordHeartbeatSent(now)

        // 2 分钟后未到 3.5 分钟间隔，不发心跳
        now += 120_000L
        assertFalse(controller.shouldSendHeartbeat(now))

        // 4 分钟后满足 >= 3.5 分钟且在 30 分钟窗口内，发心跳
        now += 120_000L
        assertTrue(controller.shouldSendHeartbeat(now))
        controller.recordHeartbeatSent(now)
        assertFalse(controller.shouldSendHeartbeat(now))

        // 推进至距最初活跃恰好 30 分钟（尽管中间发过心跳），必须停止心跳
        now = 1_000_000L + ScfKeepAliveController.ACTIVE_WINDOW_MS
        assertFalse(controller.shouldSendHeartbeat(now))

        // 真实触摸刷新活跃时间后，重新进入 30 分钟窗口
        controller.onUserTouch()
        now += ScfKeepAliveController.IDLE_HEARTBEAT_INTERVAL_MS
        assertTrue(controller.shouldSendHeartbeat(now))

        // 真实业务请求同时刷新 lastActiveAt 与 lastServerTouchAt，立刻不需要补发心跳
        controller.onRealServerRequest()
        assertFalse(controller.shouldSendHeartbeat(now))

        // 切后台立即停止心跳
        controller.onAppBackground()
        now += ScfKeepAliveController.IDLE_HEARTBEAT_INTERVAL_MS
        assertFalse(controller.shouldSendHeartbeat(now))
    }
}
