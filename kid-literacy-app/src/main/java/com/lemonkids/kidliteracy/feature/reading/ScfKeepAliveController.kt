package com.lemonkids.kidliteracy.feature.reading

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL

/**
 * SCF 端侧活跃态 30 分钟滑动窗口保活控制器：
 * - 启动 / 切回前台（onAppForeground）：刷新活跃时间并立刻发一次 GET /health 预热，藏住约 1.29s 冷启动；
 * - 真实云函数请求（onRealServerRequest）：同时刷新活跃时间与服务端触达时间；
 * - 前台全局触摸（onUserTouch）：5 秒节流刷新活跃时间；
 * - 前台空闲心跳：每 60 秒检查，仅当距离上次活跃 < 30 分钟且距离上次服务端触达 >= 3.5 分钟时发 GET /health；
 *   心跳本身绝不刷新 lastActiveAt，满 30 分钟无真实活动自动停止；
 * - 切后台/熄屏（onAppBackground）：立即暂停心跳循环。
 */
class ScfKeepAliveController(
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val healthPinger: suspend () -> Boolean = { defaultHealthPing() }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var inForeground = false
    @Volatile
    private var lastActiveAt: Long = 0L
    @Volatile
    private var lastServerTouchAt: Long = 0L
    @Volatile
    private var lastTouchRecordAt: Long = 0L

    private var heartbeatJob: Job? = null

    fun onAppForeground() {
        val now = clock()
        inForeground = true
        lastActiveAt = now
        // 启动或回前台立即预热一次（若刚在 30 秒内触达过服务端则跳过重复请求）。
        if (now - lastServerTouchAt >= FOREGROUND_PREWARM_DEBOUNCE_MS) {
            scope.launch { sendHeartbeatNow() }
        }
        startLoop()
    }

    fun onAppBackground() {
        inForeground = false
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    fun onUserTouch() {
        if (!inForeground) return
        val now = clock()
        if (now - lastTouchRecordAt < TOUCH_THROTTLE_MS) return
        lastTouchRecordAt = now
        lastActiveAt = now
    }

    fun onRealServerRequest() {
        val now = clock()
        lastActiveAt = now
        lastServerTouchAt = now
    }

    internal fun shouldSendHeartbeat(now: Long = clock()): Boolean {
        if (!inForeground) return false
        if (lastActiveAt <= 0L) return false
        val withinActiveWindow = (now - lastActiveAt) < ACTIVE_WINDOW_MS
        val idleEnough = (now - lastServerTouchAt) >= IDLE_HEARTBEAT_INTERVAL_MS
        return withinActiveWindow && idleEnough
    }

    internal fun recordHeartbeatSent(now: Long = clock()) {
        // 铁律：心跳只更新 lastServerTouchAt，绝不更新 lastActiveAt，避免自我续命。
        lastServerTouchAt = now
    }

    private fun startLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && inForeground) {
                delay(CHECK_TICK_MS)
                val now = clock()
                if (shouldSendHeartbeat(now)) {
                    sendHeartbeatNow()
                }
            }
        }
    }

    private suspend fun sendHeartbeatNow() {
        val ok = try {
            healthPinger()
        } catch (_: Throwable) {
            false
        }
        if (ok) {
            recordHeartbeatSent(clock())
        }
    }

    companion object {
        const val HEALTH_URL = "https://1255826305-i7udpf1i9o.ap-beijing.tencentscf.com/health"
        const val ACTIVE_WINDOW_MS = 30 * 60 * 1000L
        const val IDLE_HEARTBEAT_INTERVAL_MS = 210_000L // 3.5 分钟
        const val TOUCH_THROTTLE_MS = 5_000L
        const val CHECK_TICK_MS = 60_000L
        private const val FOREGROUND_PREWARM_DEBOUNCE_MS = 30_000L

        val shared: ScfKeepAliveController by lazy { ScfKeepAliveController() }

        private fun defaultHealthPing(): Boolean {
            val conn = (URL(HEALTH_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 5_000
            }
            return try {
                conn.responseCode in 200..299
            } finally {
                conn.disconnect()
            }
        }
    }
}
