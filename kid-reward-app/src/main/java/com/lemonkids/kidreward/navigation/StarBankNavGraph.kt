package com.lemonkids.kidreward.navigation

import android.provider.Settings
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.lemonkids.kidreward.feature.local.LocalServerSettingsLink
import com.lemonkids.kidreward.feature.reward.RewardScreen
import com.lemonkids.kidreward.feature.reward.RewardViewModel
import com.lemonkids.kidreward.ui.theme.Pink
import com.lemonkids.shared.di.SupabaseEnvironment
import com.lemonkids.shared.ui.auth.AuthViewModel
import com.lemonkids.shared.ui.auth.BindingCodeScreen

object StarBankRoutes {
    const val BINDING_CODE = "reward_binding_code"
    const val MAIN = "reward_main"
}

@Composable
fun StarBankNavGraph(
    onLocalServerSettingsClick: () -> Unit = {},
    authViewModel: AuthViewModel = hiltViewModel()
) {
    val uiState by authViewModel.uiState.collectAsState()
    val context = LocalContext.current
    val deviceId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)

    if (!uiState.isFirstCheckComplete) {
        StarBankWelcomeScreen(onLocalServerSettingsClick)
        if (uiState.requiresSessionRecovery) {
            SessionRecoveryDialog(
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
    val startDest = if (uiState.isLoggedIn) StarBankRoutes.MAIN else StarBankRoutes.BINDING_CODE
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    LaunchedEffect(uiState.isLoggedIn, currentRoute) {
        if (!uiState.isLoggedIn && currentRoute == StarBankRoutes.MAIN) {
            navController.navigate(StarBankRoutes.BINDING_CODE) {
                popUpTo(0) { inclusive = true }
            }
        } else if (uiState.isLoggedIn && currentRoute == StarBankRoutes.BINDING_CODE) {
            navController.navigate(StarBankRoutes.MAIN) {
                popUpTo(0) { inclusive = true }
            }
        }
    }

    NavHost(navController = navController, startDestination = startDest) {
        composable(StarBankRoutes.BINDING_CODE) {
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
                        title = "输入星星银行绑定码",
                        subtitle = "请让家长在家长端生成任务绑定码（与柠檬任务共用）",
                        onSuccess = {
                            navController.navigate(StarBankRoutes.MAIN) {
                                popUpTo(0) { inclusive = true }
                            }
                        }
                    )
                }
            }
        }

        composable(StarBankRoutes.MAIN) {
            val rewardViewModel: RewardViewModel = hiltViewModel()
            RewardScreen(
                childName = uiState.currentUser?.name.orEmpty(),
                hasUser = uiState.currentUser != null,
                requiresSessionRecovery = uiState.requiresSessionRecovery,
                onSwitchAccount = {
                    rewardViewModel.clearForAccountSwitch()
                    authViewModel.signOut()
                },
                onLocalServerSettingsClick = onLocalServerSettingsClick,
                viewModel = rewardViewModel
            )
        }
    }

    // 置于内容之上，确保会话失效时阻止继续提交兑换、使用或取消请求。
    if (uiState.requiresSessionRecovery) {
        SessionRecoveryDialog(
            isRecovering = uiState.isRecoveringSession,
            message = uiState.sessionRecoveryMessage,
            onRetryRefresh = authViewModel::retrySessionRefresh,
            onRestoreWithBinding = authViewModel::restoreSavedBindingCodeFromDialog,
            onLocalServerSettingsClick = onLocalServerSettingsClick
        )
    }
}

@Composable
private fun SessionRecoveryDialog(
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
                    style = MaterialTheme.typography.titleLarge,
                    color = Color(0xFF303030),
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    "当前登录凭证未能刷新。请先重试；如果仍无法恢复，可使用本机已保存的绑定码静默重新登录。",
                    style = MaterialTheme.typography.bodyMedium,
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
private fun StarBankWelcomeScreen(onLocalServerSettingsClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = "🏦", fontSize = 56.sp)
            Spacer(Modifier.height(16.dp))
            Text("星星银行", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("正在打开你的星星金库...", fontSize = 14.sp, color = Color.Gray)
            Spacer(Modifier.height(24.dp))
            CircularProgressIndicator(Modifier.size(32.dp))
            LocalServerSettingsLink(onLocalServerSettingsClick)
        }
    }
}
