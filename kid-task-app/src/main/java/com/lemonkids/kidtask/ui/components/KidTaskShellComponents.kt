package com.lemonkids.kidtask.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.lemonkids.kidtask.navigation.KidTaskTab
import com.lemonkids.kidtask.ui.theme.FreshMintShadow
import com.lemonkids.kidtask.ui.theme.Lemon
import com.lemonkids.kidtask.ui.theme.LemonBorder
import com.lemonkids.kidtask.ui.theme.LemonShadow
import com.lemonkids.kidtask.ui.theme.SlateInk
import com.lemonkids.kidtask.ui.theme.SlateMuted
import com.lemonkids.kidtask.ui.theme.Strawberry
import com.lemonkids.kidtask.ui.theme.StrawberrySoft
import com.lemonkids.shared.di.SupabaseEnvironment
import kotlin.math.roundToInt

/**
 * 极简单行顶栏：品牌标识 + 今日任务/任务日历分段切换 + 紧凑进度条 + 总积分胶囊 + 手动刷新按钮 + 头像账号菜单。
 */
@Composable
fun KidTaskTopBar(
    tabs: List<KidTaskTab>,
    selectedRoute: String?,
    completedCount: Int,
    totalCount: Int,
    points: Int?,
    pointsUnavailable: Boolean,
    pointsImpactNonce: Int,
    pointsDropNonce: Int,
    userName: String,
    hasUser: Boolean,
    avatarUrl: String?,
    onSelectTab: (KidTaskTab) -> Unit,
    onPointsPillPositioned: (Offset) -> Unit,
    onPlanClick: () -> Unit,
    onLocalServerSettingsClick: () -> Unit,
    onSwitchAccountClick: () -> Unit,
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    onRefreshClick: () -> Unit = {}
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color.White
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // 左侧：品牌 + 分段切换
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(28.dp),
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFFFEF9C3),
                            border = BorderStroke(1.dp, Color(0xFFFDE047))
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("🍋", fontSize = 15.sp)
                            }
                        }
                        Text(
                            "柠檬任务",
                            color = SlateInk,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }

                    Surface(
                        shape = CircleShape,
                        color = Color(0xFFF1F5F9)
                    ) {
                        Row(
                            modifier = Modifier.padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            tabs.forEach { tab ->
                                val selected = selectedRoute == tab.route
                                Surface(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(role = Role.Tab) { onSelectTab(tab) },
                                    shape = CircleShape,
                                    color = if (selected) Color.White else Color.Transparent,
                                    shadowElevation = if (selected) 1.dp else 0.dp
                                ) {
                                    Text(
                                        text = tab.label,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                        color = if (selected) SlateInk else SlateMuted,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                // 中间：紧凑一行式流光进度条
                CompactProgressBar(
                    completedCount = completedCount,
                    totalCount = totalCount,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .widthIn(min = 120.dp, max = 260.dp)
                        .padding(horizontal = 12.dp)
                )

                // 右侧：总积分胶囊 + 手动刷新按钮 + 圆形头像菜单
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AnimatedPointsPill(
                        points = points,
                        pointsUnavailable = pointsUnavailable,
                        impactNonce = pointsImpactNonce,
                        dropNonce = pointsDropNonce,
                        onPositioned = onPointsPillPositioned
                    )

                    TopBarRefreshButton(
                        isRefreshing = isRefreshing,
                        onClick = onRefreshClick
                    )

                    Box {
                        val avatarInitial = remember(userName, hasUser) {
                            if (!hasUser || userName.isBlank()) "柠" else userName.trim().take(1)
                        }
                        Surface(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { menuExpanded = true }
                                .semantics { contentDescription = "打开账号与设置菜单" },
                            shape = CircleShape,
                            color = Color(0xFFFEF9C3),
                            border = BorderStroke(1.5.dp, Lemon)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = avatarInitial,
                                    color = Color(0xFF713F12),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                if (!avatarUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = avatarUrl,
                                        contentDescription = "孩子头像",
                                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                                        contentScale = ContentScale.Crop
                                    )
                                }
                            }
                        }

                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            modifier = Modifier.background(Color.White)
                        ) {
                            DropdownMenuItem(
                                text = { Text("📅 未来计划", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = SlateInk) },
                                onClick = {
                                    menuExpanded = false
                                    onPlanClick()
                                }
                            )
                            if (SupabaseEnvironment.isLocal) {
                                DropdownMenuItem(
                                    text = { Text("⚙️ 本地服务器设置", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = SlateInk) },
                                    onClick = {
                                        menuExpanded = false
                                        onLocalServerSettingsClick()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("↩️ 切换账号", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE11D48)) },
                                onClick = {
                                    menuExpanded = false
                                    onSwitchAccountClick()
                                }
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = Color(0xFFE8EEF5), thickness = 1.dp)
        }
    }
}

@Composable
private fun TopBarRefreshButton(
    isRefreshing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rotation = if (isRefreshing) {
        val transition = rememberInfiniteTransition(label = "顶栏刷新旋转")
        val animatedAngle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "刷新图标角度"
        )
        animatedAngle
    } else {
        0f
    }

    val description = if (isRefreshing) "正在刷新任务和星星" else "刷新任务和星星"

    Surface(
        modifier = modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(
                enabled = !isRefreshing,
                role = Role.Button,
                onClick = onClick
            )
            .semantics { contentDescription = description },
        shape = CircleShape,
        color = if (isRefreshing) Color(0xFFFEFCE8) else Color.White,
        border = BorderStroke(1.dp, if (isRefreshing) Color(0xFFFDE047) else Color(0xFFE2E8F0))
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = null,
                tint = if (isRefreshing) Color(0xFFB45309) else SlateInk,
                modifier = Modifier
                    .size(17.dp)
                    .graphicsLayer { rotationZ = rotation }
            )
        }
    }
}

@Composable
private fun CompactProgressBar(
    completedCount: Int,
    totalCount: Int,
    modifier: Modifier = Modifier
) {
    val targetProgress = if (totalCount > 0) (completedCount.toFloat() / totalCount).coerceIn(0f, 1f) else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(550, easing = FastOutSlowInEasing),
        label = "顶部紧凑进度"
    )
    val shimmerTransition = rememberInfiniteTransition(label = "进度条流光")
    val shimmerOffset by shimmerTransition.animateFloat(
        initialValue = -0.3f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "流光偏移"
    )

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(9.dp)
                .clip(CircleShape)
                .background(Color(0xFFEEF2F7))
        ) {
            if (animatedProgress > 0.005f) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animatedProgress)
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(Color(0xFF4ADE80), Color(0xFF22C55E))))
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val bandW = size.width * 0.45f
                        val startX = size.width * shimmerOffset - bandW
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.45f), Color.Transparent),
                                startX = startX,
                                endX = startX + bandW
                            )
                        )
                    }
                }
            }
        }
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = FreshMintShadow, fontWeight = FontWeight.ExtraBold)) {
                    append("$completedCount")
                }
                withStyle(SpanStyle(color = SlateInk, fontWeight = FontWeight.ExtraBold)) {
                    append("/$totalCount")
                }
            },
            fontSize = 12.5.sp
        )
    }
}

@Composable
private fun AnimatedPointsPill(
    points: Int?,
    pointsUnavailable: Boolean,
    impactNonce: Int,
    dropNonce: Int,
    onPositioned: (Offset) -> Unit
) {
    val isNegative = points != null && points < 0
    val scale = remember { Animatable(1f) }
    val ringProgress = remember { Animatable(0f) }
    val animatedPoints = remember { Animatable((points ?: 0).toFloat()) }
    var initialized by remember { mutableStateOf(false) }

    LaunchedEffect(points) {
        if (points == null) return@LaunchedEffect
        if (!initialized) {
            animatedPoints.snapTo(points.toFloat())
            initialized = true
        } else {
            animatedPoints.animateTo(points.toFloat(), tween(360, easing = FastOutSlowInEasing))
        }
    }

    LaunchedEffect(impactNonce) {
        if (impactNonce > 0) {
            ringProgress.snapTo(0f)
            scale.snapTo(1f)
            scale.animateTo(1.22f, tween(160))
            scale.animateTo(0.95f, tween(140))
            scale.animateTo(1f, tween(160))
        }
    }
    LaunchedEffect(impactNonce) {
        if (impactNonce > 0) {
            ringProgress.snapTo(0.01f)
            ringProgress.animateTo(1f, tween(480, easing = FastOutSlowInEasing))
            ringProgress.snapTo(0f)
        }
    }
    LaunchedEffect(dropNonce) {
        if (dropNonce > 0) {
            scale.snapTo(1f)
            scale.animateTo(0.90f, tween(140))
            scale.animateTo(1f, tween(200))
        }
    }

    val label = when {
        points == null && pointsUnavailable -> "⭐ 暂不可用"
        points == null -> "⭐ 读取中"
        else -> "⭐ ${animatedPoints.value.roundToInt()}"
    }

    Box(contentAlignment = Alignment.Center) {
        if (ringProgress.value > 0f) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val p = ringProgress.value
                drawRoundRect(
                    color = Lemon.copy(alpha = (1f - p) * 0.9f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(999f, 999f),
                    style = Stroke(width = 2.dp.toPx()),
                    topLeft = Offset(-p * 12f, -p * 8f),
                    size = androidx.compose.ui.geometry.Size(size.width + p * 24f, size.height + p * 16f)
                )
            }
        }
        Surface(
            modifier = Modifier
                .scale(scale.value)
                .onGloballyPositioned { coords ->
                    val pos = coords.positionInRoot()
                    onPositioned(Offset(pos.x + coords.size.width / 2f, pos.y + coords.size.height / 2f))
                },
            shape = CircleShape,
            color = if (isNegative) StrawberrySoft else Color(0xFFFFFBEB),
            border = BorderStroke(1.dp, if (isNegative) Strawberry else Color(0xFFFDE68A))
        ) {
            Text(
                text = label,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                color = if (isNegative) Strawberry else Color(0xFF92400E),
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
        }
    }
}

@Composable
fun ChildSummary(
    userName: String,
    hasUser: Boolean,
    points: Int?,
    pointsUnavailable: Boolean,
    avatarUrl: String?,
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "打开账户与设置" }
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(shape = CircleShape, color = Lemon, modifier = Modifier.size(42.dp),
                border = BorderStroke(1.dp, LemonBorder)) {
                Box(contentAlignment = Alignment.Center) {
                    Text("👧", fontSize = 24.sp)
                    if (!avatarUrl.isNullOrBlank()) AsyncImage(avatarUrl, "孩子头像",
                        Modifier.size(42.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(childNameLabel(userName, hasUser), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp,
                    color = SlateInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("今天也要加油呀", fontSize = 12.sp, color = SlateMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Filled.Settings, contentDescription = null, tint = SlateMuted, modifier = Modifier.size(18.dp))
        }
        val pointsBadge = pointsBadgePresentation(points, pointsUnavailable)
        SummaryBadge(
            Icons.Filled.Star,
            pointsBadge.label,
            if (pointsBadge.isNegative) Strawberry else LemonShadow,
            if (pointsBadge.isNegative) StrawberrySoft else LemonBorder,
            Modifier.fillMaxWidth(),
            textColor = if (pointsBadge.isNegative) Strawberry else SlateInk
        )
    }
}

internal data class PointsBadgePresentation(val label: String, val isNegative: Boolean)

internal fun pointsBadgePresentation(points: Int?, pointsUnavailable: Boolean): PointsBadgePresentation =
    if (points == null) {
        PointsBadgePresentation(
            label = if (pointsUnavailable) "星星暂不可用" else "星星读取中",
            isNegative = false
        )
    } else {
        PointsBadgePresentation(label = "$points 颗星星", isNegative = points < 0)
    }


fun childNameLabel(userName: String, hasUser: Boolean): String = when {
    !hasUser -> "姓名加载中"
    userName.isBlank() -> "未设置姓名"
    else -> userName.trim()
}

@Composable
fun SummaryBadge(icon: ImageVector, label: String, tint: Color, background: Color, modifier: Modifier = Modifier,
                 textColor: Color = SlateInk) {
    Surface(modifier = modifier, shape = CircleShape, color = background) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
            Spacer(Modifier.size(4.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = textColor, maxLines = 1)
        }
    }
}

@Composable
fun StatusBadge(label: String, background: Color, color: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = CircleShape, color = background) {
        Text(label, modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp), color = color,
            fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun LemonPressButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    Box(modifier = modifier.height(60.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .offset(y = 4.dp)
                .background(LemonShadow, CircleShape)
        )
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .offset(y = if (pressed) 4.dp else 0.dp)
                .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
            shape = CircleShape,
            color = Lemon,
            border = BorderStroke(1.dp, LemonBorder)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(label, color = SlateInk, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}
