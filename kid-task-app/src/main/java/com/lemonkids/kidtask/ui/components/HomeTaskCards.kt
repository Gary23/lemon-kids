package com.lemonkids.kidtask.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lemonkids.kidtask.ui.theme.FreshMint
import com.lemonkids.kidtask.ui.theme.Lemon
import com.lemonkids.kidtask.ui.theme.LemonPressed
import com.lemonkids.kidtask.ui.theme.SlateInk
import com.lemonkids.kidtask.ui.theme.SlateMuted
import com.lemonkids.kidtask.ui.theme.Strawberry
import com.lemonkids.kidtask.ui.theme.StrawberrySoft

private val CardBorder = Color(0xFFE8EEF5)
private val DoneBackground = Color(0xFFF2FBF5)
private val DoneBorder = Color(0xFFBBF7D0)

@Composable
internal fun HomeTaskCard(
    task: TaskUiItem,
    isPlaying: Boolean,
    categoryColor: Color,
    isDone: Boolean,
    isExpired: Boolean,
    onSpeak: () -> Unit,
    onMarkDone: (String) -> Unit,
    onUndo: (String) -> Unit,
    actionsEnabled: Boolean = true,
    onActionFx: (taskId: String, completing: Boolean, centerInRoot: Offset) -> Unit = { _, _, _ -> },
    minHeight: Dp = 74.dp,
    modifier: Modifier = Modifier
) {
    val cardBg by animateColorAsState(
        targetValue = if (isDone) DoneBackground else Color.White,
        animationSpec = tween(300),
        label = "卡片底色"
    )
    val cardBorder by animateColorAsState(
        targetValue = if (isDone) DoneBorder else CardBorder,
        animationSpec = tween(300),
        label = "卡片边框"
    )
    val barColor by animateColorAsState(
        targetValue = if (isDone) FreshMint.copy(alpha = 0.6f) else categoryColor,
        animationSpec = tween(300),
        label = "分类竖条颜色"
    )

    // 打卡薄荷绿涟漪+高光扫过 / 撤销暖黄回卷光效
    val doneFx = remember { Animatable(0f) }
    val undoFx = remember { Animatable(0f) }
    var previousDone by remember(task.id) { mutableStateOf(isDone) }

    LaunchedEffect(isDone) {
        if (isDone != previousDone) {
            if (isDone) {
                doneFx.snapTo(0.01f)
                doneFx.animateTo(1f, tween(620, easing = FastOutSlowInEasing))
                doneFx.snapTo(0f)
            } else {
                undoFx.snapTo(0.01f)
                undoFx.animateTo(1f, tween(580, easing = FastOutSlowInEasing))
                undoFx.snapTo(0f)
            }
            previousDone = isDone
        }
    }

    var actionBtnCenter by remember { mutableStateOf(Offset.Zero) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(minHeight),
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        shadowElevation = if (isDone) 0.dp else 1.dp
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 左侧分类色条
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(barColor)
                )

                // 右侧主体：首行 + 第二行
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // 首行：分类胶囊 + 标题 + 朗读按钮（未完成时）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isDone) Color(0xFFDCFCE7) else categoryColor.copy(alpha = 0.45f)
                        ) {
                            Text(
                                text = task.category.ifBlank { "任务" },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                color = if (isDone) Color(0xFF15803D) else SlateInk,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Text(
                            text = task.title,
                            modifier = Modifier.weight(1f),
                            color = if (isDone) Color(0xFF475569) else SlateInk,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            textDecoration = if (isDone) TextDecoration.LineThrough else TextDecoration.None,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (!isDone) {
                            SpeakPulseButton(
                                isPlaying = isPlaying,
                                enabled = actionsEnabled,
                                onClick = onSpeak
                            )
                        }
                    }

                    // 第二行：左侧长备注（最多 2 行）或已完成积分提示，右下角操作按钮
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val contentText = when {
                            isDone -> "已完成 · 获得 +${task.rewardPoints} 积分"
                            task.description.isNotBlank() -> task.description
                            isExpired -> "已错过 · 仍可补做"
                            else -> "点击右侧打卡完成任务"
                        }
                        Text(
                            text = contentText,
                            modifier = Modifier.weight(1f),
                            color = when {
                                isDone -> Color(0xFF16A34A)
                                isExpired && task.description.isBlank() -> Strawberry
                                else -> SlateMuted
                            },
                            fontSize = 11.5.sp,
                            lineHeight = 15.5.sp,
                            fontWeight = if (isDone) FontWeight.Bold else FontWeight.Normal,
                            maxLines = if (isDone) 1 else 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (isDone) {
                            UndoRoundedButton(
                                enabled = actionsEnabled,
                                onPositioned = { actionBtnCenter = it },
                                onClick = {
                                    onActionFx(task.id, false, actionBtnCenter)
                                    onUndo(task.id)
                                }
                            )
                        } else {
                            CheckInCapsuleButton(
                                points = task.rewardPoints,
                                enabled = actionsEnabled,
                                onPositioned = { actionBtnCenter = it },
                                onClick = {
                                    onActionFx(task.id, true, actionBtnCenter)
                                    onMarkDone(task.id)
                                }
                            )
                        }
                    }
                }
            }

            // 打卡完成：薄荷绿涟漪扩散 + 斜向高光扫过
            if (doneFx.value > 0f) {
                val p = doneFx.value
                Canvas(modifier = Modifier.matchParentSize()) {
                    val rippleCenter = Offset(size.width - 36.dp.toPx(), size.height - 20.dp.toPx())
                    drawCircle(
                        color = FreshMint.copy(alpha = (1f - p) * 0.28f),
                        radius = 12.dp.toPx() + p * size.maxDimension * 1.1f,
                        center = rippleCenter
                    )
                    val gleamX = -size.width * 0.4f + p * (size.width * 1.8f)
                    val gleamW = size.width * 0.35f
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.65f * (1f - p * 0.5f)),
                                Color.Transparent
                            ),
                            start = Offset(gleamX, 0f),
                            end = Offset(gleamX + gleamW, size.height)
                        )
                    )
                }
            }

            // 撤销：暖黄回卷背景 + 内边框脉冲
            if (undoFx.value > 0f) {
                val p = undoFx.value
                val alpha = 1f - p
                Canvas(modifier = Modifier.matchParentSize()) {
                    drawRoundRect(
                        color = Color(0xFFFEF9C3).copy(alpha = alpha * 0.55f),
                        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
                    )
                    drawRoundRect(
                        color = Lemon.copy(alpha = alpha),
                        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeakPulseButton(
    isPlaying: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val infinite = rememberInfiniteTransition(label = "朗读按钮脉冲")
    val pulse by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            tween(340, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "朗读缩放"
    )
    val wavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(900, easing = LinearEasing),
            RepeatMode.Restart
        ),
        label = "朗读声波"
    )
    val iconSway by infinite.animateFloat(
        initialValue = -12f,
        targetValue = 12f,
        animationSpec = infiniteRepeatable(
            tween(260, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "图标微律动"
    )

    // 外层使用 34.dp 无裁剪容器，避免外扩声波光环与弹性缩放被裁剪
    Box(
        modifier = Modifier.size(34.dp),
        contentAlignment = Alignment.Center
    ) {
        if (isPlaying) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val baseRadius = 11.dp.toPx()
                val spread = 5.5.dp.toPx()
                val ring1 = wavePhase
                val ring2 = (wavePhase + 0.5f) % 1f
                listOf(ring1, ring2).forEach { progress ->
                    drawCircle(
                        color = Strawberry.copy(alpha = (1f - progress) * 0.85f),
                        radius = baseRadius + progress * spread,
                        style = Stroke(width = 2.2.dp.toPx())
                    )
                }
            }
        }

        Surface(
            modifier = Modifier
                .size(24.dp)
                .scale(if (isPlaying) pulse else 1f)
                .clip(CircleShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = "朗读任务" },
            shape = CircleShape,
            color = if (isPlaying) Strawberry else Color(0xFFF1F5F9)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = null,
                    tint = if (isPlaying) Color.White else Color(0xFF475569),
                    modifier = Modifier
                        .size(13.dp)
                        .graphicsLayer {
                            rotationZ = if (isPlaying) iconSway else 0f
                        }
                )
            }
        }
    }
}

@Composable
private fun CheckInCapsuleButton(
    points: Int,
    enabled: Boolean,
    onPositioned: (Offset) -> Unit,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = Modifier
            .height(29.dp)
            .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                onPositioned(Offset(pos.x + coords.size.width / 2f, pos.y + coords.size.height / 2f))
            }
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(y = 2.dp)
                .clip(CircleShape)
                .background(LemonPressed)
        )
        Surface(
            modifier = Modifier
                .height(27.dp)
                .offset(y = if (pressed) 1.5.dp else 0.dp)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick
                ),
            shape = CircleShape,
            color = Lemon
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "打卡",
                    color = Color(0xFF231B00),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.65f)
                ) {
                    Text(
                        "+$points",
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.5.dp),
                        color = Color(0xFF854D0E),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    }
}

@Composable
private fun UndoRoundedButton(
    enabled: Boolean,
    onPositioned: (Offset) -> Unit,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .height(28.dp)
            .clip(CircleShape)
            .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                onPositioned(Offset(pos.x + coords.size.width / 2f, pos.y + coords.size.height / 2f))
            }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = CircleShape,
        color = Color.White,
        border = BorderStroke(1.dp, Color(0xFFCBD5E1)),
        shadowElevation = 1.dp
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "撤销",
                color = Color(0xFF475569),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
