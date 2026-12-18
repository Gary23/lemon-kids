package com.lemonkids.kidreward.feature.reward

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.lemonkids.kidreward.feature.local.LocalServerSettingsLink
import com.lemonkids.kidreward.ui.components.StatusBadge
import com.lemonkids.kidreward.ui.theme.BlossomDeep
import com.lemonkids.kidreward.ui.theme.BlossomPink
import com.lemonkids.kidreward.ui.theme.BlossomSoft
import com.lemonkids.kidreward.ui.theme.BlossomText
import com.lemonkids.kidreward.ui.theme.Hairline
import com.lemonkids.kidreward.ui.theme.Lavender
import com.lemonkids.kidreward.ui.theme.LavenderLight
import com.lemonkids.kidreward.ui.theme.LavenderSoft
import com.lemonkids.kidreward.ui.theme.LavenderText
import com.lemonkids.kidreward.ui.theme.LavenderWash
import com.lemonkids.kidreward.ui.theme.Mint
import com.lemonkids.kidreward.ui.theme.MintLight
import com.lemonkids.kidreward.ui.theme.MintSoft
import com.lemonkids.kidreward.ui.theme.MintText
import com.lemonkids.kidreward.ui.theme.PearlCanvas
import com.lemonkids.kidreward.ui.theme.PlumDeep
import com.lemonkids.kidreward.ui.theme.PlumInk
import com.lemonkids.kidreward.ui.theme.PlumMuted
import com.lemonkids.kidreward.ui.theme.PlumSecondary
import com.lemonkids.kidreward.ui.theme.RoseAlert
import com.lemonkids.kidreward.ui.theme.RoseAlertInk
import com.lemonkids.kidreward.ui.theme.RoseAlertMid
import com.lemonkids.kidreward.ui.theme.RoseAlertSoft
import com.lemonkids.kidreward.ui.theme.StarGold
import com.lemonkids.kidreward.ui.theme.SurfaceMuted
import com.lemonkids.shared.model.PointRecord
import com.lemonkids.shared.model.Reward
import com.lemonkids.shared.model.RewardRedemption
import com.lemonkids.shared.model.RewardRedemptionStatus
import com.lemonkids.shared.model.RewardSnapshot
import kotlin.math.abs
import kotlin.math.max

private enum class StarBankTab {
    WISHES,
    BAG
}

private enum class BagSubTab {
    PENDING,
    HISTORY
}

private data class RewardImagePreview(
    val title: String,
    val imageUrl: String
)

@Composable
fun RewardScreen(
    childName: String,
    hasUser: Boolean,
    requiresSessionRecovery: Boolean = false,
    onSwitchAccount: () -> Unit,
    onLocalServerSettingsClick: () -> Unit = {},
    viewModel: RewardViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    var showSwitchAccountDialog by remember { mutableStateOf(false) }
    var previousRecoveryRequired by remember { mutableStateOf(requiresSessionRecovery) }
    var activeTab by rememberSaveable { mutableStateOf(StarBankTab.WISHES) }
    var bagSubTab by rememberSaveable { mutableStateOf(BagSubTab.PENDING) }
    var previewImage by remember { mutableStateOf<RewardImagePreview?>(null) }

    LaunchedEffect(hasUser) {
        if (!hasUser) previewImage = null
    }

    LaunchedEffect(requiresSessionRecovery) {
        if (previousRecoveryRequired && !requiresSessionRecovery) {
            viewModel.refresh()
        }
        previousRecoveryRequired = requiresSessionRecovery
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshOnResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showSwitchAccountDialog) {
        AlertDialog(
            onDismissRequest = { showSwitchAccountDialog = false },
            containerColor = Color.White,
            title = { Text("确认切换账号", fontWeight = FontWeight.Bold, color = PlumInk) },
            text = {
                Text(
                    "将退出当前孩子账号（${childDisplayLabel(childName, hasUser)}），清除本机绑定码并返回绑定码登录页。",
                    color = PlumSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSwitchAccountDialog = false
                        onSwitchAccount()
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = BlossomDeep)
                ) {
                    Text("确认退出")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSwitchAccountDialog = false }) {
                    Text("取消", color = PlumSecondary)
                }
            }
        )
    }

    state.confirmation?.let { action ->
        AlertDialog(
            onDismissRequest = viewModel::dismissConfirmation,
            containerColor = Color.White,
            title = {
                Text(
                    when (action.action) {
                        RewardAction.REDEEM -> "确认兑换"
                        RewardAction.USE -> "确认标记已使用"
                        RewardAction.CANCEL -> "确认取消兑换"
                    },
                    fontWeight = FontWeight.Bold,
                    color = PlumInk
                )
            },
            text = {
                Text(
                    when (action.action) {
                        RewardAction.REDEEM -> "兑换“${action.title}”将扣除 ${action.cost} 颗星星，预计剩余 ${(state.snapshot?.balance ?: 0) - action.cost} 颗。"
                        RewardAction.USE -> "“${action.title}”将标记为已使用并保留在历史记录，使用后不能取消退星。"
                        RewardAction.CANCEL -> "取消“${action.title}”后将退回兑换时扣除的 ${action.cost} 颗星星。"
                    },
                    color = PlumSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = viewModel::submit,
                    enabled = !state.submitting,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = BlossomDeep)
                ) {
                    Text(if (state.submitting) "提交中…" else "确认")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissConfirmation, enabled = !state.submitting) {
                    Text("返回", color = PlumSecondary)
                }
            }
        )
    }

    state.feedback?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::clearFeedback,
            containerColor = Color.White,
            title = { Text("操作成功", fontWeight = FontWeight.Bold, color = PlumInk) },
            text = { Text(message, color = PlumSecondary) },
            confirmButton = {
                Button(
                    onClick = viewModel::clearFeedback,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = BlossomDeep)
                ) {
                    Text("知道了")
                }
            }
        )
    }

    val snapshot = state.snapshot
    Surface(Modifier.fillMaxSize(), color = PearlCanvas) {
        Column(Modifier.fillMaxSize()) {
            TopBankBar(
                childName = childDisplayLabel(childName, hasUser),
                refreshing = state.refreshing,
                refreshEnabled = !state.refreshing && !state.submitting,
                onRefresh = viewModel::refresh,
                onSwitchAccountClick = { showSwitchAccountDialog = true },
                onLocalServerSettingsClick = onLocalServerSettingsClick
            )

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.loading && snapshot == null -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = BlossomPink)
                        }
                    }
                    state.error != null && snapshot == null -> {
                        ErrorRetryState(message = state.error.orEmpty(), onRetry = viewModel::refresh)
                    }
                    snapshot != null -> {
                        Column(Modifier.fillMaxSize()) {
                            state.error?.let { err ->
                                InlineErrorBanner(message = err, onRetry = viewModel::refresh)
                            }
                            when (activeTab) {
                                StarBankTab.WISHES -> WishlistTabContent(
                                    snapshot = snapshot,
                                    state = state,
                                    onRedeem = viewModel::confirmRedeem,
                                    onPreviewImage = { title, url -> previewImage = RewardImagePreview(title, url) },
                                    modifier = Modifier.weight(1f).fillMaxWidth()
                                )
                                StarBankTab.BAG -> RedemptionBagTabContent(
                                    snapshot = snapshot,
                                    state = state,
                                    subTab = bagSubTab,
                                    onSelectSubTab = { bagSubTab = it },
                                    onUse = viewModel::confirmUse,
                                    onCancel = viewModel::confirmCancel,
                                    onPreviewImage = { title, url -> previewImage = RewardImagePreview(title, url) },
                                    modifier = Modifier.weight(1f).fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }

            BottomBankNavBar(
                activeTab = activeTab,
                onSelectTab = { activeTab = it }
            )
        }
    }

    previewImage?.let { preview ->
        RewardImagePreviewDialog(
            preview = preview,
            onDismiss = { previewImage = null }
        )
    }
}

@Composable
private fun TopBankBar(
    childName: String,
    refreshing: Boolean,
    refreshEnabled: Boolean,
    onRefresh: () -> Unit,
    onSwitchAccountClick: () -> Unit,
    onLocalServerSettingsClick: () -> Unit
) {
    Surface(
        color = Color.White.copy(alpha = 0.92f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(
                                Brush.linearGradient(listOf(BlossomPink, LavenderLight)),
                                RoundedCornerShape(11.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = null,
                            tint = StarGold,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = "星星银行",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = PlumInk
                    )
                    if (childName.isNotBlank()) {
                        StatusBadge(
                            label = childName,
                            background = BlossomSoft,
                            color = BlossomText
                        )
                    }
                    LocalServerSettingsLink(onLocalServerSettingsClick)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onRefresh,
                        enabled = refreshEnabled,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Hairline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color.White,
                            contentColor = PlumSecondary
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(if (refreshing) "刷新中…" else "刷新奖励", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = onSwitchAccountClick,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Hairline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color.White,
                            contentColor = PlumSecondary
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("切换账号", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = Hairline)
        }
    }
}

@Composable
private fun BottomBankNavBar(
    activeTab: StarBankTab,
    onSelectTab: (StarBankTab) -> Unit
) {
    Surface(
        color = Color.White.copy(alpha = 0.96f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            HorizontalDivider(thickness = 1.dp, color = Hairline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomTabPill(
                    selected = activeTab == StarBankTab.WISHES,
                    icon = Icons.Filled.Storefront,
                    label = "心愿橱窗",
                    onClick = { onSelectTab(StarBankTab.WISHES) },
                    modifier = Modifier.weight(1f)
                )
                BottomTabPill(
                    selected = activeTab == StarBankTab.BAG,
                    icon = Icons.Filled.CardGiftcard,
                    label = "我的兑换袋",
                    onClick = { onSelectTab(StarBankTab.BAG) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun BottomTabPill(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = if (selected) BlossomSoft else Color.Transparent
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) BlossomText else PlumMuted,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = label,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (selected) BlossomText else PlumMuted
                )
            }
        }
    }
}

@Composable
private fun WishlistTabContent(
    snapshot: RewardSnapshot,
    state: RewardUiState,
    onRedeem: (String) -> Unit,
    onPreviewImage: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val balance = snapshot.balance
    val display = snapshot.rewardDisplay()
    val featured = display.featured
    val ordinary = display.smallWishes

    BoxWithConstraints(modifier) {
        val contentWidth = maxWidth - 44.dp
        val wideHero = maxWidth >= 660.dp
        val columns = when {
            contentWidth >= 880.dp -> 4
            contentWidth >= 560.dp -> 3
            contentWidth >= 360.dp -> 2
            else -> 1
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (wideHero) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StarWalletCard(
                        balanceDisplay = formatStarAmount(balance, state.error != null),
                        balanceTag = balanceTagLabel(balance),
                        monthlyDisplay = formatStarAmount(snapshot.monthlyEarned, state.error != null),
                        modifier = Modifier.weight(0.38f)
                    )
                    if (featured != null) {
                        BigWishCard(
                            reward = featured,
                            imageUrl = state.imageUrls[featured.id],
                            balance = balance,
                            unavailable = featured.id in snapshot.unavailableOneTimeIds,
                            actionEnabled = !state.submitting && state.error == null &&
                                (state.pendingRequestId == null || state.pendingRewardId == featured.id),
                            onRedeem = { onRedeem(featured.id) },
                            onPreviewImage = onPreviewImage,
                            modifier = Modifier.weight(0.62f)
                        )
                    } else {
                        BigWishEmptyCard(modifier = Modifier.weight(0.62f))
                    }
                }
            } else {
                StarWalletCard(
                    balanceDisplay = formatStarAmount(balance, state.error != null),
                    balanceTag = balanceTagLabel(balance),
                    monthlyDisplay = formatStarAmount(snapshot.monthlyEarned, state.error != null),
                    modifier = Modifier.fillMaxWidth()
                )
                if (featured != null) {
                    BigWishCard(
                        reward = featured,
                        imageUrl = state.imageUrls[featured.id],
                        balance = balance,
                        unavailable = featured.id in snapshot.unavailableOneTimeIds,
                        actionEnabled = !state.submitting && state.error == null &&
                            (state.pendingRequestId == null || state.pendingRewardId == featured.id),
                        onRedeem = { onRedeem(featured.id) },
                        onPreviewImage = onPreviewImage,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("心愿橱窗", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = PlumInk)
                Text("挑选喜欢的礼物，用星星直接兑换", fontSize = 12.sp, color = PlumMuted)
            }

            if (ordinary.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, Hairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "暂时没有可展示的小心愿",
                        modifier = Modifier.padding(24.dp),
                        color = PlumMuted
                    )
                }
            } else {
                ordinary.chunked(columns).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        row.forEach { reward ->
                            SmallWishCard(
                                reward = reward,
                                imageUrl = state.imageUrls[reward.id],
                                balance = balance,
                                unavailable = reward.id in snapshot.unavailableOneTimeIds,
                                actionEnabled = !state.submitting && state.error == null &&
                                    (state.pendingRequestId == null || state.pendingRewardId == reward.id),
                                onRedeem = { onRedeem(reward.id) },
                                onPreviewImage = onPreviewImage,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StarWalletCard(
    balanceDisplay: StarAmountDisplay,
    balanceTag: String,
    monthlyDisplay: StarAmountDisplay,
    modifier: Modifier = Modifier
) {
    val isNeg = balanceDisplay.isNegative
    val bgBrush = if (isNeg) {
        Brush.linearGradient(listOf(RoseAlertSoft, RoseAlertMid))
    } else {
        Brush.linearGradient(listOf(BlossomSoft, LavenderSoft, LavenderWash))
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(
            1.dp,
            if (isNeg) RoseAlert.copy(alpha = 0.25f) else BlossomPink.copy(alpha = 0.16f)
        ),
        shadowElevation = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(bgBrush)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "可用零花星",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isNeg) RoseAlertInk else PlumSecondary
                )
                if (isNeg) {
                    StatusBadge(balanceTag, RoseAlert, Color.White)
                }
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = balanceDisplay.text,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (isNeg) RoseAlertInk else PlumDeep
                )
                if (balanceDisplay.showStarUnit) {
                    Text(
                        text = "颗 ⭐",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isNeg) RoseAlert else BlossomDeep,
                        modifier = Modifier.padding(bottom = 5.dp)
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.White.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, Color.White)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("本月累计星星", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = PlumInk)
                        Text("任务与家长调整", fontSize = 10.sp, color = PlumMuted)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = monthlyDisplay.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (monthlyDisplay.isNegative) RoseAlert else MintText
                        )
                        if (monthlyDisplay.showStarUnit) {
                            Text(
                                text = " 颗 ⭐",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (monthlyDisplay.isNegative) RoseAlert else MintText
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BigWishCard(
    reward: Reward,
    imageUrl: String?,
    balance: Int,
    unavailable: Boolean,
    actionEnabled: Boolean,
    onRedeem: () -> Unit,
    onPreviewImage: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val numerator = bigWishProgressNumerator(balance, reward.cost)
    val progress = (numerator.toFloat() / reward.cost.coerceAtLeast(1)).coerceIn(0f, 1f)
    val blockReason = reward.redemptionBlockReason(balance, if (unavailable) setOf(reward.id) else emptySet())
    val diff = reward.cost - balance

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Hairline),
        shadowElevation = 3.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RewardImage(
                title = reward.title,
                imageKey = reward.id,
                imagePath = reward.imagePath,
                imageUrl = imageUrl,
                onImageClick = imageUrl?.let { url -> { onPreviewImage(reward.title, url) } },
                modifier = Modifier
                    .size(112.dp)
                    .clip(RoundedCornerShape(16.dp))
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = reward.title,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = PlumInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    StatusBadge("终极目标 · 大心愿", LavenderSoft, LavenderText)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("当前攒星进度", fontSize = 12.sp, color = PlumSecondary)
                    Text(
                        "$numerator / ${reward.cost} 颗",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = PlumInk
                    )
                }
                GradientProgressBar(
                    progress = progress,
                    brush = Brush.horizontalGradient(listOf(BlossomPink, Lavender)),
                    height = 8.dp
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val hintText = when {
                        balance < 0 -> "还差 $diff 颗星星（当前欠星暂不可兑换）"
                        blockReason == null -> "星星已攒够，可以立刻兑换啦！"
                        else -> blockReason
                    }
                    Text(
                        text = hintText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            balance < 0 -> RoseAlert
                            blockReason == null -> MintText
                            else -> PlumSecondary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Button(
                        onClick = onRedeem,
                        enabled = actionEnabled && blockReason == null,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BlossomDeep,
                            contentColor = Color.White,
                            disabledContainerColor = SurfaceMuted,
                            disabledContentColor = PlumMuted
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = when {
                                balance < 0 -> "欠星不可兑"
                                blockReason == null -> "立即兑换 (${reward.cost} ⭐)"
                                diff > 0 -> "还差 $diff ⭐"
                                else -> "暂不可兑"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallWishCard(
    reward: Reward,
    imageUrl: String?,
    balance: Int,
    unavailable: Boolean,
    actionEnabled: Boolean,
    onRedeem: () -> Unit,
    onPreviewImage: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val blockReason = reward.redemptionBlockReason(balance, if (unavailable) setOf(reward.id) else emptySet())
    val canRedeem = blockReason == null
    val numerator = bigWishProgressNumerator(balance, reward.cost)
    val progress = (numerator.toFloat() / reward.cost.coerceAtLeast(1)).coerceIn(0f, 1f)
    val status = when {
        canRedeem -> "可兑换"
        !reward.repeatable && unavailable -> "已兑完"
        balance < 0 -> "欠星"
        balance < reward.cost -> "差 ${reward.cost - balance} 颗"
        else -> "暂不可兑"
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Hairline),
        shadowElevation = 2.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
            ) {
                RewardImage(
                    title = reward.title,
                    imageKey = reward.id,
                    imagePath = reward.imagePath,
                    imageUrl = imageUrl,
                    onImageClick = imageUrl?.let { url -> { onPreviewImage(reward.title, url) } },
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                    contentAlignment = Alignment.TopEnd
                ) {
                    StatusBadge(
                        label = status,
                        background = if (canRedeem) MintSoft.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.92f),
                        color = if (canRedeem) MintText else if (balance < 0) RoseAlert else PlumSecondary
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = reward.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = PlumInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = reward.description.orEmpty().ifBlank { "完成任务攒星星即可兑换" },
                        fontSize = 11.sp,
                        color = PlumMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("进度", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = PlumSecondary)
                        Text(
                            "$numerator / ${reward.cost} 颗",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = PlumSecondary
                        )
                    }
                    GradientProgressBar(
                        progress = progress,
                        brush = if (canRedeem) {
                            Brush.horizontalGradient(listOf(MintLight, Mint))
                        } else {
                            Brush.horizontalGradient(listOf(BlossomPink, Lavender))
                        },
                        height = 5.dp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${reward.cost} ★",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = BlossomText
                    )
                    Button(
                        onClick = onRedeem,
                        enabled = actionEnabled && canRedeem,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BlossomDeep,
                            contentColor = Color.White,
                            disabledContainerColor = SurfaceMuted,
                            disabledContentColor = PlumMuted
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text("兑换", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun RedemptionBagTabContent(
    snapshot: RewardSnapshot,
    state: RewardUiState,
    subTab: BagSubTab,
    onSelectSubTab: (BagSubTab) -> Unit,
    onUse: (String) -> Unit,
    onCancel: (String) -> Unit,
    onPreviewImage: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val rewardById = remember(snapshot.rewards) { snapshot.rewards.associateBy { it.id } }
    val pendingList = remember(snapshot.redemptions) {
        snapshot.redemptions
            .filter { it.status == RewardRedemptionStatus.HELD }
            .sortedByDescending { it.redeemedAt }
    }
    val historyRecords = remember(snapshot.redemptions, snapshot.legacyRedemptions) {
        (snapshot.redemptions
            .filter { it.status != RewardRedemptionStatus.HELD }
            .map { DisplayRecord(it.redeemedAt, it, null) } +
            snapshot.legacyRedemptions.map { DisplayRecord(it.timestamp, null, it) })
            .sortedByDescending { it.timestamp }
    }

    BoxWithConstraints(modifier) {
        val columns = if (maxWidth >= 660.dp) 2 else 1
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SurfaceMuted
                ) {
                    Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        BagSubTabChip(
                            label = "待使用",
                            selected = subTab == BagSubTab.PENDING,
                            onClick = { onSelectSubTab(BagSubTab.PENDING) }
                        )
                        BagSubTabChip(
                            label = "历史记录",
                            selected = subTab == BagSubTab.HISTORY,
                            onClick = { onSelectSubTab(BagSubTab.HISTORY) }
                        )
                    }
                }
                Text(
                    text = if (subTab == BagSubTab.PENDING) {
                        "待使用心愿支持「使用」或「取消兑换」退星"
                    } else {
                        "已使用、已取消及旧版只读兑换记录"
                    },
                    fontSize = 12.sp,
                    color = PlumMuted
                )
            }

            if (subTab == BagSubTab.PENDING) {
                if (pendingList.isEmpty()) {
                    BagEmptyState("还没有待使用的兑换心愿，快去心愿橱窗挑一个吧")
                } else {
                    val actionsEnabled = !state.submitting && state.error == null && state.pendingRequestId == null
                    pendingList.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            row.forEach { redemption ->
                                val reward = rewardById[redemption.rewardId]
                                val effectiveImagePath = redemption.imagePath?.takeIf { it.isNotBlank() } ?: reward?.imagePath
                                val effectiveImageUrl = state.redemptionImageUrls[redemption.id]
                                    ?: state.imageUrls[redemption.rewardId]
                                BagPendingCard(
                                    redemption = redemption,
                                    imagePath = effectiveImagePath,
                                    imageUrl = effectiveImageUrl,
                                    actionsEnabled = actionsEnabled,
                                    onUse = { onUse(redemption.id) },
                                    onCancel = { onCancel(redemption.id) },
                                    onPreviewImage = onPreviewImage,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            } else {
                if (historyRecords.isEmpty()) {
                    BagEmptyState("还没有历史兑换记录")
                } else {
                    historyRecords.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            row.forEach { item ->
                                item.redemption?.let { redemption ->
                                    val reward = rewardById[redemption.rewardId]
                                    val effectiveImagePath = redemption.imagePath?.takeIf { it.isNotBlank() }
                                        ?: reward?.imagePath
                                    val effectiveImageUrl = state.redemptionImageUrls[redemption.id]
                                        ?: state.imageUrls[redemption.rewardId]
                                    BagHistoryCard(
                                        title = redemption.title,
                                        subtitle = "消耗 ${redemption.cost} ★ · ${redemption.redeemedAt.take(10)}",
                                        statusLabel = when (redemption.status) {
                                            RewardRedemptionStatus.USED -> "已使用"
                                            RewardRedemptionStatus.CANCELLED -> "已取消（已退星）"
                                            RewardRedemptionStatus.HELD -> "待使用"
                                        },
                                        statusBg = if (redemption.status == RewardRedemptionStatus.USED) LavenderSoft else SurfaceMuted,
                                        statusColor = if (redemption.status == RewardRedemptionStatus.USED) LavenderText else PlumSecondary,
                                        imageKey = redemption.rewardId,
                                        imagePath = effectiveImagePath,
                                        imageUrl = effectiveImageUrl,
                                        onPreviewImage = onPreviewImage,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                item.legacy?.let { record ->
                                    val cost = abs(record.amount).takeIf { it > 0 }
                                    BagHistoryCard(
                                        title = record.reason,
                                        subtitle = buildString {
                                            if (cost != null) append("消耗 $cost ★ · ")
                                            append(record.timestamp.take(10))
                                        },
                                        statusLabel = "旧版只读 · 不可退星",
                                        statusBg = BlossomSoft,
                                        statusColor = BlossomText,
                                        imageKey = record.id,
                                        imagePath = null,
                                        imageUrl = null,
                                        onPreviewImage = onPreviewImage,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BagSubTabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) Color.White else Color.Transparent,
        shadowElevation = if (selected) 2.dp else 0.dp,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp),
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            color = if (selected) PlumInk else PlumSecondary
        )
    }
}

@Composable
private fun BagPendingCard(
    redemption: RewardRedemption,
    imagePath: String?,
    imageUrl: String?,
    actionsEnabled: Boolean,
    onUse: () -> Unit,
    onCancel: () -> Unit,
    onPreviewImage: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Hairline),
        shadowElevation = 2.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RewardImage(
                title = redemption.title,
                imageKey = redemption.rewardId,
                imagePath = imagePath,
                imageUrl = imageUrl,
                onImageClick = imageUrl?.let { url -> { onPreviewImage(redemption.title, url) } },
                modifier = Modifier
                    .size(104.dp)
                    .clip(RoundedCornerShape(16.dp))
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = redemption.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = PlumInk,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "消耗 ${redemption.cost} ★ · ${redemption.redeemedAt.take(10)}",
                        fontSize = 12.sp,
                        color = PlumMuted
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onCancel,
                        enabled = actionsEnabled,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RoseAlertSoft,
                            contentColor = RoseAlert,
                            disabledContainerColor = SurfaceMuted,
                            disabledContentColor = PlumMuted
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("取消兑换", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = onUse,
                        enabled = actionsEnabled,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Mint,
                            contentColor = Color.White,
                            disabledContainerColor = SurfaceMuted,
                            disabledContentColor = PlumMuted
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.width(96.dp).height(34.dp)
                    ) {
                        Text("使用", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun BagHistoryCard(
    title: String,
    subtitle: String,
    statusLabel: String,
    statusBg: Color,
    statusColor: Color,
    imageKey: String,
    imagePath: String?,
    imageUrl: String?,
    onPreviewImage: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Hairline),
        shadowElevation = 2.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RewardImage(
                title = title,
                imageKey = imageKey,
                imagePath = imagePath,
                imageUrl = imageUrl,
                onImageClick = imageUrl?.let { url -> { onPreviewImage(title, url) } },
                modifier = Modifier
                    .size(104.dp)
                    .clip(RoundedCornerShape(16.dp))
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = PlumInk,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(text = subtitle, fontSize = 12.sp, color = PlumMuted)
                }
                StatusBadge(label = statusLabel, background = statusBg, color = statusColor)
            }
        }
    }
}

@Composable
private fun BigWishEmptyCard(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Hairline),
        shadowElevation = 2.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .background(
                        Brush.linearGradient(listOf(BlossomSoft, LavenderSoft)),
                        RoundedCornerShape(18.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.CardGiftcard,
                    contentDescription = null,
                    tint = BlossomPink,
                    modifier = Modifier.size(34.dp)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "暂无进行中的大心愿",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = PlumInk
                )
                Text(
                    text = "当前未设置大心愿，或已被兑换/占用，去下方心愿橱窗挑一个喜欢的小礼物吧",
                    fontSize = 12.sp,
                    color = PlumMuted
                )
            }
        }
    }
}

@Composable
private fun BagEmptyState(message: String) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Hairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(message, fontSize = 14.sp, color = PlumMuted)
        }
    }
}

@Composable
private fun ErrorRetryState(message: String, onRetry: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = Color.White,
            border = BorderStroke(1.dp, Hairline),
            shadowElevation = 4.dp
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ErrorOutline,
                    contentDescription = null,
                    tint = RoseAlert,
                    modifier = Modifier.size(44.dp)
                )
                Text("星星银行暂时连不上啦", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = PlumInk)
                Text(message, fontSize = 13.sp, color = PlumSecondary)
                Button(
                    onClick = onRetry,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = BlossomDeep)
                ) {
                    Text("重新加载奖励")
                }
            }
        }
    }
}

@Composable
private fun InlineErrorBanner(message: String, onRetry: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 6.dp),
        shape = RoundedCornerShape(14.dp),
        color = RoseAlertSoft,
        border = BorderStroke(1.dp, RoseAlert.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(message, color = RoseAlertInk, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onRetry) { Text("重试", color = RoseAlert, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun GradientProgressBar(
    progress: Float,
    brush: Brush,
    height: androidx.compose.ui.unit.Dp
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(SurfaceMuted)
    ) {
        if (progress > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .height(height)
                    .clip(CircleShape)
                    .background(brush)
            )
        }
    }
}

private data class DisplayRecord(
    val timestamp: String,
    val redemption: RewardRedemption?,
    val legacy: PointRecord?
)

internal fun nextDoubleTapScale(currentScale: Float): Float =
    if (currentScale > 1.05f) 1f else 2f

internal fun clampPreviewOffset(
    offset: Offset,
    scale: Float,
    containerSize: IntSize
): Offset {
    if (scale <= 1f || containerSize.width <= 0 || containerSize.height <= 0) {
        return Offset.Zero
    }
    val maxX = max(0f, (containerSize.width * (scale - 1f)) / 2f)
    val maxY = max(0f, (containerSize.height * (scale - 1f)) / 2f)
    return Offset(
        x = offset.x.coerceIn(-maxX, maxX),
        y = offset.y.coerceIn(-maxY, maxY)
    )
}

@Composable
private fun RewardImagePreviewDialog(
    preview: RewardImagePreview,
    onDismiss: () -> Unit
) {
    var scale by remember(preview.imageUrl) { mutableFloatStateOf(1f) }
    var offset by remember(preview.imageUrl) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var loadFailed by remember(preview.imageUrl) { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.84f)
                    .fillMaxHeight(0.86f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                shape = RoundedCornerShape(24.dp),
                color = Color.White,
                shadowElevation = 10.dp
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = preview.title,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = PlumInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "关闭图片预览",
                                tint = PlumSecondary
                            )
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = Hairline)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(PearlCanvas)
                            .clipToBounds()
                            .onSizeChanged { containerSize = it }
                            .pointerInput(preview.imageUrl) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        val nextScale = nextDoubleTapScale(scale)
                                        scale = nextScale
                                        offset = if (nextScale <= 1f) Offset.Zero else clampPreviewOffset(offset, nextScale, containerSize)
                                    }
                                )
                            }
                            .pointerInput(preview.imageUrl) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val updatedScale = (scale * zoom).coerceIn(1f, 3f)
                                    scale = updatedScale
                                    offset = clampPreviewOffset(offset + pan, updatedScale, containerSize)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (loadFailed) {
                            Text("图片暂无法显示，请关闭后刷新奖励重试", fontSize = 13.sp, color = PlumMuted)
                        } else {
                            AsyncImage(
                                model = preview.imageUrl,
                                contentDescription = "${preview.title}的大图预览",
                                contentScale = ContentScale.Fit,
                                onError = { loadFailed = true },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = offset.x
                                        translationY = offset.y
                                    }
                            )
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = Hairline)
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "双指捏合或双击可放大查看，点击空白处关闭",
                            fontSize = 12.sp,
                            color = PlumMuted
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RewardImage(
    title: String,
    imageKey: String,
    imagePath: String?,
    imageUrl: String?,
    onImageClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier.fillMaxSize()
) {
    var displayedPainter by remember(imageKey, imagePath, imageUrl == null) {
        mutableStateOf<Painter?>(null)
    }
    val clickableModifier = if (onImageClick != null && imageUrl != null && displayedPainter != null) {
        modifier.clickable(onClick = onImageClick)
    } else {
        modifier
    }
    Box(
        modifier = clickableModifier.background(
            Brush.linearGradient(listOf(BlossomSoft.copy(alpha = 0.65f), LavenderSoft.copy(alpha = 0.65f)))
        ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Filled.CardGiftcard,
            contentDescription = null,
            tint = BlossomPink.copy(alpha = 0.45f),
            modifier = Modifier.size(34.dp)
        )
        displayedPainter?.let { painter ->
            Image(
                painter = painter,
                contentDescription = "${title}的奖励图片",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
        if (imageUrl != null) {
            AsyncImage(
                model = imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { displayedPainter = it.painter },
                modifier = Modifier.fillMaxSize().alpha(0f)
            )
        }
    }
}
