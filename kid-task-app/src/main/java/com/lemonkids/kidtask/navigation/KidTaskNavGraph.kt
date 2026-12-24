package com.lemonkids.kidtask.navigation

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.lemonkids.kidtask.feature.calendar.CalendarScreen
import com.lemonkids.kidtask.feature.home.HomeFxController
import com.lemonkids.kidtask.feature.home.HomeFxOverlay
import com.lemonkids.kidtask.feature.home.HomeScreen
import com.lemonkids.kidtask.feature.home.HomeViewModel
import com.lemonkids.kidtask.feature.home.rememberHomeFxController
import com.lemonkids.kidtask.feature.local.LocalServerSettingsLink
import com.lemonkids.kidtask.feature.plan.PlanScreen
import com.lemonkids.kidtask.feature.pomodoro.PomodoroActions
import com.lemonkids.kidtask.feature.pomodoro.PomodoroFloatingMiniCorner
import com.lemonkids.kidtask.feature.pomodoro.PomodoroUiState
import com.lemonkids.kidtask.ui.components.KidTaskTopBar
import com.lemonkids.kidtask.ui.theme.Canvas
import com.lemonkids.kidtask.ui.theme.Pink
import com.lemonkids.shared.di.SupabaseEnvironment
import com.lemonkids.shared.ui.auth.AuthViewModel
import com.lemonkids.shared.ui.auth.BindingCodeScreen

sealed class KidTaskTab(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    data object Home : KidTaskTab("home", "今日任务", Icons.Filled.Checklist)
    data object Calendar : KidTaskTab("calendar", "任务日历", Icons.Filled.CalendarMonth)
}

internal val kidTaskTabs = listOf(KidTaskTab.Home, KidTaskTab.Calendar)

object KidTaskRoutes {
    const val BINDING_CODE = "task_binding_code"
    const val MAIN = "task_main"
}

@Composable
fun KidTaskNavGraph(
    onLocalServerSettingsClick: () -> Unit = {},
    authViewModel: AuthViewModel = hiltViewModel(),
    pomodoroState: PomodoroUiState = PomodoroUiState(),
    pomodoroActions: PomodoroActions = PomodoroActions(),
    onPomodoroClick: () -> Unit = {}
) {
    val uiState by authViewModel.uiState.collectAsState()
    val context = LocalContext.current
    val deviceId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)

    if (!uiState.isFirstCheckComplete) {
        KidTaskWelcomeScreen(onLocalServerSettingsClick)
        if (uiState.requiresSessionRecovery) {
            TaskSessionRecoveryDialog(
                isRecovering = uiState.isRecoveringSession,
                message = uiState.sessionRecoveryMessage,
                onRetryRefresh = authViewModel::retrySessionRefresh,
                onRestoreWithBinding = authViewModel::restoreSavedBindingCodeFromDialog,
                onLocalServerSettingsClick = onLocalServerSettingsClick
            )
        }
        return
    }

    val navController = rememberNavController()
    val startDest = if (uiState.isLoggedIn) KidTaskRoutes.MAIN else KidTaskRoutes.BINDING_CODE

    NavHost(navController = navController, startDestination = startDest) {
        composable(KidTaskRoutes.BINDING_CODE) {
            Column(Modifier.fillMaxSize()) {
                LocalServerSettingsLink(onLocalServerSettingsClick)
                val scrollState = rememberScrollState()
                val contentModifier = Modifier.weight(1f).let {
                    if (SupabaseEnvironment.isLocal) it.verticalScroll(scrollState) else it
                }
                Box(contentModifier) {
                    BindingCodeScreen(
                        type = "task",
                        deviceId = deviceId,
                        onSuccess = {
                            navController.navigate(KidTaskRoutes.MAIN) {
                                popUpTo(0) { inclusive = true }
                            }
                        }
                    )
                }
            }
        }

        composable(KidTaskRoutes.MAIN) {
            KidTaskMainScreen(
                authViewModel = authViewModel,
                onLocalServerSettingsClick = onLocalServerSettingsClick,
                pomodoroState = pomodoroState,
                pomodoroActions = pomodoroActions
            )
        }
    }

    // 放在任务端根层且位于内容之后，确保会话失效时阻止继续提交任务等请求。
    if (uiState.requiresSessionRecovery) {
        TaskSessionRecoveryDialog(
            isRecovering = uiState.isRecoveringSession,
            message = uiState.sessionRecoveryMessage,
            onRetryRefresh = authViewModel::retrySessionRefresh,
            onRestoreWithBinding = authViewModel::restoreSavedBindingCodeFromDialog,
            onLocalServerSettingsClick = onLocalServerSettingsClick
        )
    }
}

@Composable
private fun TaskSessionRecoveryDialog(
    isRecovering: Boolean,
    message: String?,
    onRetryRefresh: () -> Unit,
    onRestoreWithBinding: () -> Unit,
    onLocalServerSettingsClick: () -> Unit
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            shape = RoundedCornerShape(24.dp),
            color = Color.White,
            shadowElevation = 20.dp
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    "登录连接需要恢复",
                    style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
                    color = Color(0xFF303030),
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    "当前登录凭证未能刷新。请先重试；如果仍无法恢复，可使用本机已保存的绑定码静默重新登录。",
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF666666)
                )
                message?.let {
                    Text(it, color = Color(0xFFE53935), fontSize = 13.sp)
                }
                LocalServerSettingsLink(onLocalServerSettingsClick)
                if (isRecovering) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Pink
                        )
                        Text("正在恢复登录…", color = Color(0xFF303030), fontSize = 14.sp)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onRetryRefresh,
                        enabled = !isRecovering,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("重试刷新")
                    }
                    Button(
                        onClick = onRestoreWithBinding,
                        enabled = !isRecovering,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Pink)
                    ) {
                        Text("使用绑定码登录")
                    }
                }
            }
        }
    }
}

@Composable
fun KidTaskMainScreen(
    authViewModel: AuthViewModel,
    onLocalServerSettingsClick: () -> Unit = {},
    pomodoroState: PomodoroUiState = PomodoroUiState(),
    pomodoroActions: PomodoroActions = PomodoroActions()
) {
    val navController = rememberNavController()
    val tabs = kidTaskTabs
    val authState by authViewModel.uiState.collectAsState()
    val homeViewModel: HomeViewModel = hiltViewModel()
    val homeState by homeViewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val selectedTab = if (currentRoute == "plan") null else currentRoute
    var showSwitchDialog by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, homeViewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                homeViewModel.refreshAfterForeground()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val fxController = rememberHomeFxController()
    var pointsImpactNonce by remember { mutableIntStateOf(0) }
    var pointsDropNonce by remember { mutableIntStateOf(0) }

    val completedCount = homeState.todayTasks.count { it.status == "DONE" || it.status == "VERIFIED" }
    val totalCount = homeState.todayTasks.size

    val onSelect: (KidTaskTab) -> Unit = { tab ->
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    if (showSwitchDialog) {
        AlertDialog(
            onDismissRequest = { showSwitchDialog = false },
            title = { Text("切换账号") },
            text = { Text("确定要切换账号吗？需要重新输入绑定码。") },
            confirmButton = {
                TextButton(onClick = { showSwitchDialog = false; authViewModel.signOut() }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showSwitchDialog = false }) { Text("取消") }
            },
            shape = RoundedCornerShape(28.dp)
        )
    }

    Box(modifier = Modifier.fillMaxSize().background(Canvas)) {
        Column(modifier = Modifier.fillMaxSize()) {
            KidTaskTopBar(
                tabs = tabs,
                selectedRoute = selectedTab,
                completedCount = completedCount,
                totalCount = totalCount,
                points = homeState.points.takeIf { homeState.isPointsLoaded },
                pointsUnavailable = homeState.isPointsLoadTimedOut,
                pointsImpactNonce = pointsImpactNonce,
                pointsDropNonce = pointsDropNonce,
                userName = authState.currentUser?.name.orEmpty(),
                hasUser = authState.currentUser != null,
                avatarUrl = authState.currentUser?.avatarUrl,
                isRefreshing = homeState.isManualRefreshing,
                onRefreshClick = {
                    homeViewModel.refreshManually()
                    pomodoroActions.onRefresh()
                },
                onSelectTab = onSelect,
                onPointsPillPositioned = { center -> fxController.pointsPillCenterInRoot = center },
                onPlanClick = { navController.navigate("plan") { launchSingleTop = true } },
                onLocalServerSettingsClick = onLocalServerSettingsClick,
                onSwitchAccountClick = { showSwitchDialog = true }
            )
            KidTaskContent(
                navController = navController,
                homeViewModel = homeViewModel,
                pomodoroState = pomodoroState,
                pomodoroActions = pomodoroActions,
                fxController = fxController,
                onPointsImpact = { pointsImpactNonce += 1 },
                onPointsDrop = { pointsDropNonce += 1 },
                modifier = Modifier.weight(1f)
            )
        }

        PomodoroFloatingMiniCorner(
            state = pomodoroState,
            visible = currentRoute != KidTaskTab.Home.route && currentRoute != KidTaskTab.Calendar.route,
            onOpenHome = { onSelect(KidTaskTab.Home) }
        )

        HomeFxOverlay(controller = fxController)
    }
}

@Composable
private fun KidTaskContent(
    navController: NavHostController,
    homeViewModel: HomeViewModel,
    pomodoroState: PomodoroUiState,
    pomodoroActions: PomodoroActions,
    fxController: HomeFxController,
    onPointsImpact: () -> Unit,
    onPointsDrop: () -> Unit,
    modifier: Modifier
) {
    NavHost(navController = navController, startDestination = KidTaskTab.Home.route, modifier = modifier) {
        composable(KidTaskTab.Home.route) {
            HomeScreen(
                viewModel = homeViewModel,
                pomodoroState = pomodoroState,
                pomodoroActions = pomodoroActions,
                fxController = fxController,
                onPointsImpact = onPointsImpact,
                onPointsDrop = onPointsDrop
            )
        }
        composable(KidTaskTab.Calendar.route) {
            CalendarScreen(
                fxController = fxController,
                onPointsImpact = onPointsImpact,
                onPointsDrop = onPointsDrop
            )
        }
        composable("plan") { PlanScreen(onBack = { navController.popBackStack() }) }
    }
}

@Composable
private fun KidTaskWelcomeScreen(onLocalServerSettingsClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = "\uD83C\uDF4B", fontSize = 56.sp)
            Spacer(Modifier.height(16.dp))
            Text("柠檬任务", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("正在准备你的小世界...", fontSize = 14.sp, color = Color.Gray)
            Spacer(Modifier.height(24.dp))
            CircularProgressIndicator(Modifier.size(32.dp))
            LocalServerSettingsLink(onLocalServerSettingsClick)
        }
    }
}
