package com.lemonkids.parent.feature.profile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import com.lemonkids.parent.ui.theme.ParentColors
import com.lemonkids.shared.ui.auth.AuthViewModel

@Composable
fun ProfileScreen(
    onLocalServerSettingsClick: () -> Unit = {},
    onFamilyManageClick: () -> Unit,
    onTaskManageClick: () -> Unit,
    onCategoryManageClick: () -> Unit,
    onRewardManageClick: () -> Unit,
    onStarManageClick: () -> Unit = {},
    onParameterSettingsClick: () -> Unit = {},
    onRecycleBinClick: () -> Unit,
    onDeviceStatusLogClick: () -> Unit,
    onReadingDiagnosticClick: () -> Unit,
    authViewModel: AuthViewModel = hiltViewModel()
) {
    val uiState by authViewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var showEditDialog by remember { mutableStateOf(false) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            context.contentResolver.openInputStream(it)?.use { stream ->
                val bytes = stream.readBytes()
                val ext = context.contentResolver.getType(it)?.split("/")?.lastOrNull() ?: "jpg"
                authViewModel.uploadAvatar(bytes, "avatar_${System.currentTimeMillis()}.$ext")
            }
        }
    }

    LaunchedEffect(uiState.errorMessage) {
        uiState.errorMessage?.let {
            snackbarHostState.showSnackbar(it)
            authViewModel.clearError()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (showEditDialog) {
            val inputName = remember { mutableStateOf(uiState.currentUser?.name ?: "") }
            AlertDialog(
                onDismissRequest = { showEditDialog = false },
                title = { Text("修改名字") },
                text = {
                    OutlinedTextField(
                        value = inputName.value,
                        onValueChange = { inputName.value = it },
                        singleLine = true,
                        label = { Text("昵称") }
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showEditDialog = false
                        authViewModel.updateName(inputName.value.trim())
                    }) { Text("确定") }
                },
                dismissButton = {
                    TextButton(onClick = { showEditDialog = false }) { Text("取消") }
                }
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Text(
                text = "家庭与设置",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(12.dp))

            // 头部资料卡
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, ParentColors.CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(ParentColors.Info, Color(0xFF1D4ED8))
                                )
                            )
                            .clickable { imagePickerLauncher.launch("image/*") },
                        contentAlignment = Alignment.Center
                    ) {
                        if (uiState.currentUser?.avatarUrl != null) {
                            AsyncImage(
                                model = uiState.currentUser?.avatarUrl,
                                contentDescription = "头像",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text(
                                text = (uiState.currentUser?.name?.take(1) ?: "家"),
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (uiState.isUploadingAvatar) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.3f)),
                                color = Color.White,
                                strokeWidth = 2.dp
                            )
                        }
                    }

                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { showEditDialog = true }
                    ) {
                        Text(
                            text = uiState.currentUser?.name ?: "家长中心",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (uiState.childUsers.isEmpty()) "点击头像可更换 · 点击昵称修改"
                            else "已绑定 ${uiState.childUsers.size} 个孩子 · 点击修改资料",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "改名 ›",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { showEditDialog = true }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // 高频快捷双列瓷片
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickTile(
                    title = "孩子星星管理",
                    subtitle = "加减星星 · 流水",
                    accentBg = ParentColors.WarmSurface,
                    accentBorder = ParentColors.WarmBorder,
                    modifier = Modifier.weight(1f),
                    onClick = onStarManageClick
                )
                QuickTile(
                    title = "心愿奖励库",
                    subtitle = "管理兑换商品",
                    accentBg = ParentColors.InfoSurface,
                    accentBorder = ParentColors.InfoBorder,
                    modifier = Modifier.weight(1f),
                    onClick = onRewardManageClick
                )
            }

            Spacer(Modifier.height(16.dp))

            ProfileSectionLabel("任务与规则配置")
            ProfileMenuGroup(
                items = listOf(
                    ProfileMenuEntry("家庭管理", if (uiState.childUsers.isEmpty()) "邀请码 · 添加孩子" else "${uiState.childUsers.size} 个孩子", onFamilyManageClick),
                    ProfileMenuEntry("任务库模板管理", "创建和维护可安排的任务", onTaskManageClick),
                    ProfileMenuEntry("任务分类管理", "配置分类任务包", onCategoryManageClick),
                    ProfileMenuEntry("家庭参数设置", "认字端每日每组字数等", onParameterSettingsClick)
                )
            )

            Spacer(Modifier.height(14.dp))

            ProfileSectionLabel("设备与系统")
            ProfileMenuGroup(
                items = buildList {
                    add(ProfileMenuEntry("设备状态与日志", "查看孩子端状态上报", onDeviceStatusLogClick))
                    add(ProfileMenuEntry("识字朗读评测诊断", "查看孩子朗读评测未通过记录", onReadingDiagnosticClick))
                    add(ProfileMenuEntry("任务回收站", "管理已删除的任务", onRecycleBinClick))
                    if (com.lemonkids.shared.di.SupabaseEnvironment.isLocal) {
                        add(ProfileMenuEntry("本地服务地址", "配置本地调试服务地址", onLocalServerSettingsClick))
                    }
                }
            )

            Spacer(Modifier.height(20.dp))

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, ParentColors.CardBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { authViewModel.signOut() }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "退出登录",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

@Composable
private fun QuickTile(
    title: String,
    subtitle: String,
    accentBg: Color,
    accentBorder: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = accentBg,
        border = BorderStroke(1.dp, accentBorder),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ProfileSectionLabel(title: String) {
    Text(
        text = title,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
    )
}

private data class ProfileMenuEntry(
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit
)

@Composable
private fun ProfileMenuGroup(items: List<ProfileMenuEntry>) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, ParentColors.CardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            items.forEachIndexed { index, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = item.onClick)
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = item.subtitle,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text("›", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (index < items.lastIndex) {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = ParentColors.SoftDivider,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                }
            }
        }
    }
}
