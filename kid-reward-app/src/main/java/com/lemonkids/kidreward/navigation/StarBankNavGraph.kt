package com.lemonkids.kidreward.navigation

import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
import com.lemonkids.kidreward.ui.theme.BlossomDeep
import com.lemonkids.kidreward.ui.theme.BlossomPink
import com.lemonkids.kidreward.ui.theme.Hairline
import com.lemonkids.kidreward.ui.theme.LavenderLight
import com.lemonkids.kidreward.ui.theme.PearlCanvas
import com.lemonkids.kidreward.ui.theme.PlumInk
import com.lemonkids.kidreward.ui.theme.PlumMuted
import com.lemonkids.kidreward.ui.theme.PlumSecondary
import com.lemonkids.kidreward.ui.theme.RoseAlert
import com.lemonkids.kidreward.ui.theme.StarGold
import com.lemonkids.kidreward.ui.theme.SurfaceMuted
import com.lemonkids.shared.ui.auth.AuthViewModel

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
            StarBankBindingCodeScreen(
                deviceId = deviceId,
                onLocalServerSettingsClick = onLocalServerSettingsClick,
                onSuccess = {
                    navController.navigate(StarBankRoutes.MAIN) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                authViewModel = authViewModel
            )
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
private fun StarBankBindingCodeScreen(
    deviceId: String,
    onLocalServerSettingsClick: () -> Unit,
    onSuccess: () -> Unit,
    authViewModel: AuthViewModel
) {
    val uiState by authViewModel.uiState.collectAsState()
    var code by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(uiState.bindingCodeStatus) {
        if (uiState.bindingCodeStatus == "success") {
            onSuccess()
        }
    }

    Surface(Modifier.fillMaxSize(), color = PearlCanvas) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                LocalServerSettingsLink(onLocalServerSettingsClick)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .background(
                            Brush.linearGradient(listOf(BlossomPink, LavenderLight)),
                            RoundedCornerShape(16.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = StarGold,
                        modifier = Modifier.size(30.dp)
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "欢迎来到星星银行",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = PlumInk
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "请让家长在家长端生成 6 位「任务绑定码」（与柠檬任务共用同一绑定码），绑定后即可查看零花星并兑换心愿。",
                    fontSize = 14.sp,
                    color = PlumSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 520.dp)
                )
                Spacer(Modifier.height(24.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
                    shape = RoundedCornerShape(24.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, Hairline),
                    shadowElevation = 6.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            text = "输入 6 位绑定码",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = PlumInk
                        )

                        // 使用单一 BasicTextField + 分段格子展示，保证任意软键盘输入流畅不跳焦点。
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { focusRequester.requestFocus() }
                        ) {
                            BasicTextField(
                                value = code,
                                onValueChange = { input ->
                                    val digits = input.filter { it.isDigit() }.take(6)
                                    code = digits
                                },
                                enabled = !uiState.isLoading,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                cursorBrush = SolidColor(Color.Transparent),
                                modifier = Modifier
                                    .size(1.dp)
                                    .focusRequester(focusRequester),
                                decorationBox = {}
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                repeat(6) { index ->
                                    val char = code.getOrNull(index)?.toString().orEmpty()
                                    val isCurrent = index == code.length.coerceAtMost(5) && code.length < 6
                                    Box(
                                        modifier = Modifier
                                            .size(width = 50.dp, height = 56.dp)
                                            .background(
                                                if (char.isNotEmpty()) Color.White else SurfaceMuted,
                                                RoundedCornerShape(14.dp)
                                            )
                                            .border(
                                                width = if (isCurrent) 2.dp else 1.dp,
                                                color = if (isCurrent) BlossomPink else Hairline,
                                                shape = RoundedCornerShape(14.dp)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = char,
                                            fontSize = 22.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = PlumInk
                                        )
                                    }
                                }
                            }
                        }

                        uiState.errorMessage?.let { err ->
                            Text(
                                text = err,
                                color = RoseAlert,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Button(
                            onClick = { authViewModel.enterBindingCode(code, deviceId, "task") },
                            enabled = code.length == 6 && !uiState.isLoading,
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BlossomDeep,
                                contentColor = Color.White,
                                disabledContainerColor = SurfaceMuted,
                                disabledContentColor = PlumMuted
                            )
                        ) {
                            if (uiState.isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("绑定并进入星星银行", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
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
            border = BorderStroke(1.dp, Hairline),
            shadowElevation = 20.dp
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    "登录连接需要恢复",
                    style = MaterialTheme.typography.titleLarge,
                    color = PlumInk,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "当前登录凭证未能刷新。请先重试；如果仍无法恢复，可使用本机已保存的绑定码静默重新登录。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = PlumSecondary
                )
                message?.let {
                    Text(it, color = RoseAlert, fontSize = 13.sp)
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
                            color = BlossomPink
                        )
                        Text("正在恢复登录…", color = PlumInk, fontSize = 14.sp)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onRetryRefresh,
                        enabled = !isRecovering,
                        shape = CircleShape,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("重试刷新", color = PlumSecondary)
                    }
                    Button(
                        onClick = onRestoreWithBinding,
                        enabled = !isRecovering,
                        shape = CircleShape,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = BlossomDeep)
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
    Surface(modifier = Modifier.fillMaxSize(), color = PearlCanvas) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .background(
                            Brush.linearGradient(listOf(BlossomPink, LavenderLight)),
                            RoundedCornerShape(18.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = StarGold,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text("星星银行", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = PlumInk)
                Spacer(Modifier.height(6.dp))
                Text("正在打开你的星星金库…", fontSize = 14.sp, color = PlumSecondary)
                Spacer(Modifier.height(24.dp))
                CircularProgressIndicator(Modifier.size(30.dp), color = BlossomPink)
                Spacer(Modifier.height(12.dp))
                LocalServerSettingsLink(onLocalServerSettingsClick)
            }
        }
    }
}
