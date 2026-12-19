package com.lemonkids.kidtask.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lemonkids.kidtask.di.KidTtsEntryPoint
import com.lemonkids.kidtask.feature.pomodoro.PomodoroActions
import com.lemonkids.kidtask.feature.pomodoro.PomodoroUiState
import com.lemonkids.kidtask.ui.theme.Canvas
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    viewModel: HomeViewModel = hiltViewModel(),
    pomodoroState: PomodoroUiState = PomodoroUiState(),
    pomodoroActions: PomodoroActions = PomodoroActions(),
    fxController: HomeFxController = rememberHomeFxController(),
    onPointsImpact: () -> Unit = {},
    onPointsDrop: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val ttsManager = remember {
        EntryPointAccessors.fromApplication(appContext, KidTtsEntryPoint::class.java).ttsManager()
    }
    val playingTaskId by ttsManager.speakingTaskId.collectAsStateWithLifecycle()
    var screenWidthPx by remember { mutableStateOf(0f) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAfterForeground()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 全部完成时触发顶部盛大礼花雨
    var prevAllDone by remember { mutableStateOf(uiState.allTasksDoneToday) }
    LaunchedEffect(uiState.allTasksDoneToday) {
        val becameAllDone = uiState.allTasksDoneToday && !prevAllDone && uiState.todayTasks.isNotEmpty()
        prevAllDone = uiState.allTasksDoneToday
        if (becameAllDone && screenWidthPx > 0f) {
            delay(260)
            fxController.spawnConfettiBurst(Offset(screenWidthPx * 0.25f, 110f), count = 22)
            fxController.spawnConfettiBurst(Offset(screenWidthPx * 0.65f, 110f), count = 22)
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords -> screenWidthPx = coords.size.width.toFloat() },
        color = Canvas
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            HomeDashboard(
                state = uiState,
                playingTaskId = playingTaskId,
                pomodoro = pomodoroState,
                pomodoroActions = pomodoroActions,
                onSpeak = { task -> ttsManager.speak(task.id, task.title, task.description) },
                onMarkDone = viewModel::markTaskDone,
                onUndo = viewModel::markTaskUndo,
                onActionFx = { _, completing, centerInRoot ->
                    val pillCenter = fxController.pointsPillCenterInRoot
                    if (completing) {
                        fxController.spawnConfettiBurst(centerInRoot, count = 16)
                        if (pillCenter != Offset.Zero) {
                            fxController.spawnFlyStar(
                                startInRoot = centerInRoot,
                                endInRoot = pillCenter,
                                isReverse = false,
                                onArrive = onPointsImpact
                            )
                        } else {
                            onPointsImpact()
                        }
                    } else {
                        fxController.spawnUndoSparkles(centerInRoot)
                        onPointsDrop()
                        if (pillCenter != Offset.Zero) {
                            fxController.spawnFlyStar(
                                startInRoot = pillCenter,
                                endInRoot = centerInRoot,
                                isReverse = true
                            )
                        }
                    }
                },
                onPomodoroCelebrate = { dialCenter ->
                    fxController.spawnConfettiBurst(dialCenter, count = 24)
                },
                onRetryCategories = viewModel::retryCategories
            )

            uiState.actionError?.let { error ->
                AlertDialog(
                    onDismissRequest = viewModel::dismissActionError,
                    title = { Text("操作失败") },
                    text = { Text(error) },
                    confirmButton = { TextButton(onClick = viewModel::dismissActionError) { Text("知道了") } }
                )
            }
        }
    }
}
