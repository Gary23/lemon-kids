package com.lemonkids.kidtask.feature.pomodoro

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Immutable
data class PomodoroActions(
    val onStartFocus: () -> Unit = {},
    val onStartBreak: () -> Unit = {},
    val onPauseResume: () -> Unit = {},
    val onReset: () -> Unit = {},
    val onStopAlert: () -> Unit = {},
    val onApplySettings: (focusMinutes: Int, breakMinutes: Int, isBreakMode: Boolean) -> Unit = { _, _, _ -> },
    val onRefresh: () -> Unit = {}
)

/** 位于 Activity 根层，切换任务页面或服务器设置不会销毁计时 ViewModel。 */
@Composable
fun PomodoroHost(
    viewModel: PomodoroViewModel = hiltViewModel(),
    content: @Composable (PomodoroUiState, PomodoroActions, () -> Unit) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    var pausedOnce by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> pausedOnce = true
                Lifecycle.Event.ON_RESUME -> if (pausedOnce) {
                    pausedOnce = false
                    viewModel.refreshAlertMusic()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val actions = PomodoroActions(
        onStartFocus = viewModel::startFocus,
        onStartBreak = viewModel::startBreak,
        onPauseResume = viewModel::pauseResume,
        onReset = viewModel::resetCurrentRound,
        onStopAlert = viewModel::stopAlert,
        onApplySettings = viewModel::applySettingsAndMode,
        onRefresh = viewModel::refreshCounts
    )
    Box(Modifier.fillMaxSize()) {
        content(state, actions) { }
    }
}

/** 仅在非首页且计时进行中时提供轻量右上角提醒入口，点击返回首页。 */
@Composable
fun PomodoroFloatingMiniCorner(
    state: PomodoroUiState,
    visible: Boolean,
    onOpenHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!visible || !state.isBound || state.sessionId == null) return
    if (!state.hasUnfinishedRound && state.alert == PomodoroAlert.NONE) return
    Box(modifier.fillMaxSize()) {
        PomodoroMiniOverlay(
            state = state,
            onOpen = onOpenHome,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(14.dp)
        )
    }
}

enum class PomodoroDisplay { HIDDEN, LARGE, MINI }

object PomodoroDisplayRules {
    fun afterClose(state: PomodoroUiState): PomodoroDisplay =
        if (state.hasUnfinishedRound || state.alert != PomodoroAlert.NONE) PomodoroDisplay.MINI
        else PomodoroDisplay.HIDDEN
}
