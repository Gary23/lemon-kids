package com.lemonkids.kidtask.feature.pomodoro

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lemonkids.kidtask.ui.theme.FreshMint
import com.lemonkids.kidtask.ui.theme.FreshMintShadow
import com.lemonkids.kidtask.ui.theme.Lemon
import com.lemonkids.kidtask.ui.theme.LemonPressed
import com.lemonkids.kidtask.ui.theme.SlateInk
import com.lemonkids.kidtask.ui.theme.SlateMuted
import com.lemonkids.kidtask.ui.theme.Strawberry
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val FocusBorder = Color(0xFFFFE4E6)
private val BreakBorder = Color(0xFFBBF7D0)
private val FocusTrack = Color(0xFFFFF1F2)
private val BreakTrack = Color(0xFFDCFCE7)
private val FocusLiquidBg = Color(0xFFFFF8F9)
private val BreakLiquidBg = Color(0xFFF3FDF7)

@Composable
fun PomodoroSidePanel(
    state: PomodoroUiState,
    onStartFocus: () -> Unit,
    onStartBreak: () -> Unit,
    onPauseResume: () -> Unit,
    onReset: () -> Unit,
    onStopAlert: () -> Unit,
    onApplySettings: (focusMinutes: Int, breakMinutes: Int, isBreakMode: Boolean) -> Unit,
    onCelebrateCenter: (Offset) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var dialCenterInRoot by remember { mutableStateOf(Offset.Zero) }
    val isBreakMode = state.phase == PomodoroPhase.BREAK || state.phase == PomodoroPhase.READY_FOR_BREAK
    val isActivelyRunning = state.isRunning && !state.isPaused

    // 倒计时结束时触发面板轻弹缩放 + 中心礼花庆祝
    val celebrateScale = remember { Animatable(1f) }
    var lastAlert by remember { mutableStateOf(PomodoroAlert.NONE) }
    LaunchedEffect(state.alert) {
        if (state.alert != PomodoroAlert.NONE && state.alert != lastAlert) {
            if (dialCenterInRoot != Offset.Zero) {
                onCelebrateCenter(dialCenterInRoot)
            }
            celebrateScale.snapTo(1f)
            celebrateScale.animateTo(1.05f, tween(180))
            celebrateScale.animateTo(0.98f, tween(140))
            celebrateScale.animateTo(1f, tween(180))
        }
        lastAlert = state.alert
    }

    val panelBorderColor by animateColorAsState(
        targetValue = if (isBreakMode) BreakBorder else FocusBorder,
        animationSpec = tween(350),
        label = "番茄钟面板边框色"
    )
    val gearRotation by animateFloatAsState(
        targetValue = if (showSettings) 60f else 0f,
        animationSpec = tween(260),
        label = "设置齿轮旋转"
    )

    Surface(
        modifier = modifier
            .fillMaxHeight()
            .scale(celebrateScale.value),
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(1.dp, panelBorderColor),
        shadowElevation = 3.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 顶部：标题 + 齿轮设置按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "🍅 番茄钟",
                    color = SlateInk,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Surface(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { showSettings = true }
                        .semantics { contentDescription = "设置专注与休息时长" },
                    shape = CircleShape,
                    color = Color(0xFFF8FAFC),
                    border = BorderStroke(1.dp, Color(0xFFE8EEF5))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = null,
                            tint = SlateMuted,
                            modifier = Modifier
                                .size(15.dp)
                                .rotate(gearRotation)
                        )
                    }
                }
            }

            // 中部：流体波浪 + 旋转虚线轨道 + 双呼吸光环 + 渐变进度圆环表盘
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                val dialSize = minOf(maxWidth, maxHeight).coerceIn(112.dp, 152.dp)
                PomodoroAnimatedDial(
                    state = state,
                    isBreakMode = isBreakMode,
                    isActivelyRunning = isActivelyRunning,
                    dialSize = dialSize,
                    modifier = Modifier.onGloballyPositioned { coords ->
                        val pos = coords.positionInRoot()
                        dialCenterInRoot = Offset(
                            pos.x + coords.size.width / 2f,
                            pos.y + coords.size.height / 2f
                        )
                    }
                )
            }

            // 控制按钮区
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                val primaryLabel = when {
                    isActivelyRunning -> "暂停"
                    state.isPaused -> "继续"
                    state.phase == PomodoroPhase.READY_FOR_BREAK -> "开始休息"
                    else -> "开始专注"
                }
                val onPrimaryClick: () -> Unit = {
                    when {
                        state.isRunning -> onPauseResume()
                        state.phase == PomodoroPhase.READY_FOR_BREAK -> onStartBreak()
                        else -> onStartFocus()
                    }
                }

                PomodoroPrimaryPillButton(
                    label = primaryLabel,
                    isRunning = isActivelyRunning,
                    onClick = onPrimaryClick
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PomodoroSecondaryPillButton(
                        label = "重置",
                        onClick = onReset,
                        modifier = Modifier.weight(1f)
                    )
                    if (state.alert != PomodoroAlert.NONE) {
                        PomodoroSecondaryPillButton(
                            label = "停铃",
                            accentColor = Color(0xFFE11D48),
                            onClick = onStopAlert,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 底部：今日收获番茄数
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                HorizontalDivider(
                    modifier = Modifier.padding(top = 6.dp, bottom = 7.dp),
                    color = Color(0xFFE8EEF5)
                )
                Text(
                    text = "今日 🍅 × ${state.todayCount?.toString() ?: "--"}",
                    color = SlateMuted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    if (showSettings) {
        PomodoroSettingsModal(
            initialFocus = state.focusMinutes,
            initialBreak = state.breakMinutes,
            initialBreakMode = isBreakMode,
            alertMusicName = state.alertMusicName,
            alertMusicCacheReady = state.alertMusicCacheReady,
            onDismiss = { showSettings = false },
            onConfirm = { focus, rest, breakMode ->
                showSettings = false
                onApplySettings(focus, rest, breakMode)
            }
        )
    }
}

@Composable
private fun PomodoroAnimatedDial(
    state: PomodoroUiState,
    isBreakMode: Boolean,
    isActivelyRunning: Boolean,
    dialSize: Dp,
    modifier: Modifier = Modifier
) {
    val fraction = PomodoroPresentationRules.fraction(state)
    val smoothFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(260, easing = LinearEasing),
        label = "番茄钟进度"
    )
    val timeText = PomodoroPresentationRules.remainingText(state)
    val minStr = timeText.substringBefore(":")
    val secStr = timeText.substringAfter(":")

    val phaseText = when {
        state.alert == PomodoroAlert.FOCUS_END -> "专注完成！"
        state.alert == PomodoroAlert.BREAK_END -> "休息结束！"
        isActivelyRunning -> if (isBreakMode) "轻松休息中" else "专注倒计时"
        state.isPaused -> "已暂停"
        isBreakMode -> "休息 ${state.breakMinutes} 分钟"
        else -> "专注 ${state.focusMinutes} 分钟"
    }

    val infinite = rememberInfiniteTransition(label = "番茄钟表盘循环动效")
    val wavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "波浪相位"
    )
    val orbitDeg by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(18000, easing = LinearEasing), RepeatMode.Restart),
        label = "虚线轨道旋转"
    )
    val halo1 by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "呼吸光环1"
    )
    val halo2 by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
            initialStartOffset = androidx.compose.animation.core.StartOffset(1200)
        ),
        label = "呼吸光环2"
    )
    val knobPulse by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "进度珠脉冲"
    )
    val colonAlpha by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(500, easing = LinearEasing), RepeatMode.Reverse),
        label = "冒号闪烁"
    )

    val ringColors = if (isBreakMode) {
        listOf(Color(0xFF4ADE80), Color(0xFF10B981))
    } else {
        listOf(Color(0xFFFB7185), Color(0xFFF43F5E))
    }
    val trackColor = if (isBreakMode) BreakTrack else FocusTrack
    val liquidBg = if (isBreakMode) BreakLiquidBg else FocusLiquidBg
    val waveFront = if (isBreakMode) Color(0x8CBBF7D0) else Color(0x7AFECDD3)
    val waveBack = if (isBreakMode) Color(0x5286EFAC) else Color(0x47FDA4AF)
    val orbitColor = if (isBreakMode) Color(0x4722C55E) else Color(0x38FB7185)
    val haloColor = if (isBreakMode) Color(0x6122C55E) else Color(0x59FB7185)
    val knobStroke = if (isBreakMode) Color(0xFF16A34A) else Color(0xFFF43F5E)
    val phaseColor = if (isBreakMode) FreshMintShadow else Color(0xFFE11D48)

    Box(
        modifier = modifier.size(dialSize),
        contentAlignment = Alignment.Center
    ) {
        // 内圈液体裁剪区（随剩余比例起伏下降）
        val innerSize = dialSize * 0.72f
        Box(
            modifier = Modifier
                .size(innerSize)
                .clip(CircleShape)
                .background(liquidBg)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val levelY = h * (1f - smoothFraction.coerceIn(0f, 1f))
                val phaseOffset = if (isActivelyRunning) wavePhase else 0.4f

                if (smoothFraction > 0.01f) {
                    val backPath = Path().apply {
                        moveTo(0f, h)
                        lineTo(0f, levelY)
                        val amp = 4.dp.toPx()
                        var x = 0f
                        while (x <= w + 4f) {
                            val y = levelY + sin((x / w) * 2.5f * PI + phaseOffset + 1.4f).toFloat() * amp
                            lineTo(x, y)
                            x += 4f
                        }
                        lineTo(w, h)
                        close()
                    }
                    drawPath(backPath, color = waveBack)

                    val frontPath = Path().apply {
                        moveTo(0f, h)
                        lineTo(0f, levelY)
                        val amp = 3.5.dp.toPx()
                        var x = 0f
                        while (x <= w + 4f) {
                            val y = levelY + sin((x / w) * 2.2f * PI - phaseOffset).toFloat() * amp
                            lineTo(x, y)
                            x += 4f
                        }
                        lineTo(w, h)
                        close()
                    }
                    drawPath(frontPath, color = waveFront)
                }
            }
        }

        // 外环：呼吸光环 + 旋转虚线轨道 + 进度圆环 + 发光进度珠
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val strokeWidth = 8.dp.toPx()
            val radius = size.minDimension / 2f - strokeWidth
            val orbitRadius = radius * 0.84f

            if (isActivelyRunning) {
                listOf(halo1, halo2).forEach { t ->
                    val r = radius * (0.94f + t * 0.20f)
                    val alpha = (1f - t) * 0.72f
                    drawCircle(
                        color = haloColor.copy(alpha = alpha),
                        radius = r,
                        center = center,
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
            }

            // 旋转内虚线轨道
            rotate(if (isActivelyRunning) orbitDeg else 0f, pivot = center) {
                drawCircle(
                    color = orbitColor,
                    radius = orbitRadius,
                    center = center,
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 10f), 0f)
                    )
                )
            }

            // 进度轨道底环
            drawCircle(
                color = trackColor,
                radius = radius,
                center = center,
                style = Stroke(width = strokeWidth)
            )

            // 渐变进度弧
            val sweep = 360f * smoothFraction.coerceIn(0f, 1f)
            if (sweep > 0.5f) {
                drawArc(
                    brush = Brush.linearGradient(ringColors),
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )
            }

            // 进度端点脉冲发光珠
            val theta = (smoothFraction * 2f * PI - PI / 2.0)
            val kx = center.x + (radius * cos(theta)).toFloat()
            val ky = center.y + (radius * sin(theta)).toFloat()
            val knobPos = Offset(kx, ky)
            if (isActivelyRunning) {
                drawCircle(
                    color = knobStroke.copy(alpha = 0.35f - knobPulse * 0.2f),
                    radius = (7f + knobPulse * 3.5f).dp.toPx(),
                    center = knobPos
                )
            }
            drawCircle(
                color = Color.White,
                radius = 4.8.dp.toPx(),
                center = knobPos
            )
            drawCircle(
                color = knobStroke,
                radius = 4.8.dp.toPx(),
                center = knobPos,
                style = Stroke(width = 2.8.dp.toPx())
            )
        }

        // 中央翻滚数字与阶段文字
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RollingClockUnit(value = minStr, animateRoll = isActivelyRunning)
                Text(
                    ":",
                    color = SlateInk.copy(alpha = if (isActivelyRunning) colonAlpha else 1f),
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace
                )
                RollingClockUnit(value = secStr, animateRoll = isActivelyRunning)
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = phaseText,
                color = phaseColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun RollingClockUnit(value: String, animateRoll: Boolean) {
    if (!animateRoll) {
        Text(
            text = value,
            color = SlateInk,
            fontSize = 23.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace
        )
        return
    }
    AnimatedContent(
        targetState = value,
        transitionSpec = {
            (slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(180))) togetherWith
                (slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(140)))
        },
        label = "时钟数字翻滚"
    ) { target ->
        Text(
            text = target,
            color = SlateInk,
            fontSize = 23.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun PomodoroPrimaryPillButton(
    label: String,
    isRunning: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val bgColor = if (isRunning) Strawberry else Lemon
    val shadowColor = if (isRunning) Color(0xFFE11D48) else LemonPressed
    val textColor = if (isRunning) Color.White else Color(0xFF231B00)

    Box(modifier = Modifier.fillMaxWidth().height(38.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(35.dp)
                .offset(y = 2.dp)
                .background(shadowColor, CircleShape)
        )
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(35.dp)
                .offset(y = if (pressed) 2.dp else 0.dp)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
            shape = CircleShape,
            color = bgColor
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(label, color = textColor, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun PomodoroSecondaryPillButton(
    label: String,
    onClick: () -> Unit,
    accentColor: Color = SlateMuted,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .height(32.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        shape = CircleShape,
        color = Color.White,
        border = BorderStroke(1.dp, Color(0xFFE8EEF5))
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, color = accentColor, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PomodoroSettingsModal(
    initialFocus: Int,
    initialBreak: Int,
    initialBreakMode: Boolean,
    alertMusicName: String?,
    alertMusicCacheReady: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (focusMinutes: Int, breakMinutes: Int, isBreakMode: Boolean) -> Unit
) {
    var draftFocus by rememberSaveable { mutableIntStateOf(initialFocus) }
    var draftBreak by rememberSaveable { mutableIntStateOf(initialBreak) }
    var draftBreakMode by rememberSaveable { mutableStateOf(initialBreakMode) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.width(328.dp),
            shape = RoundedCornerShape(22.dp),
            color = Color.White,
            shadowElevation = 18.dp
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("⏱️ 番茄钟时间设置", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = SlateInk)
                    Surface(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onDismiss),
                        shape = CircleShape,
                        color = Color(0xFFF1F5F9)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Close, contentDescription = "关闭", tint = SlateMuted, modifier = Modifier.size(14.dp))
                        }
                    }
                }

                // 专注时长 5/10/15/20/25/30
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("🍅 番茄钟时间（专注）", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = SlateMuted)
                        Text("$draftFocus 分钟", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = SlateInk)
                    }
                    PomodoroRules.FOCUS_MINUTES.chunked(3).forEach { rowMins ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowMins.forEach { mins ->
                                SettingOptionChip(
                                    label = "$mins 分",
                                    selected = draftFocus == mins,
                                    isBreakStyle = false,
                                    onClick = { draftFocus = mins },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // 休息时长 3/5/10/15
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("🌿 休息时间", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = SlateMuted)
                        Text("$draftBreak 分钟", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = SlateInk)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PomodoroRules.BREAK_MINUTES.forEach { mins ->
                            SettingOptionChip(
                                label = "$mins 分",
                                selected = draftBreak == mins,
                                isBreakStyle = true,
                                onClick = { draftBreak = mins },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // 当前阶段
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("当前阶段", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = SlateMuted)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SettingOptionChip(
                            label = "🍅 专注倒计时",
                            selected = !draftBreakMode,
                            isBreakStyle = false,
                            onClick = { draftBreakMode = false },
                            modifier = Modifier.weight(1f)
                        )
                        SettingOptionChip(
                            label = "🌿 休息倒计时",
                            selected = draftBreakMode,
                            isBreakStyle = true,
                            onClick = { draftBreakMode = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // 提醒音乐（只读展示）
                PomodoroAlertMusicInfoRow(
                    alertMusicName = alertMusicName,
                    alertMusicCacheReady = alertMusicCacheReady
                )

                PomodoroPrimaryPillButton(
                    label = "确定并应用",
                    isRunning = false,
                    onClick = { onConfirm(draftFocus, draftBreak, draftBreakMode) }
                )
            }
        }
    }
}

@Composable
private fun PomodoroAlertMusicInfoRow(
    alertMusicName: String?,
    alertMusicCacheReady: Boolean
) {
    val cleanName = alertMusicName?.trim()?.takeIf { it.isNotEmpty() }
    val titleText = if (cleanName == null) {
        "🔔 提醒音乐：系统默认铃声"
    } else {
        "🔔 提醒音乐：《$cleanName》（家长端设定）"
    }
    val statusText = when {
        cleanName == null -> "默认闹钟提示音"
        alertMusicCacheReady -> "已离线缓存"
        else -> "正在同步，暂用默认铃声"
    }
    val statusColor = when {
        cleanName != null && alertMusicCacheReady -> FreshMintShadow
        cleanName != null -> Color(0xFFD97706)
        else -> SlateMuted
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFFF8FAFC),
        border = BorderStroke(1.dp, Color(0xFFE8EEF5))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = titleText,
                color = SlateInk,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = statusText,
                color = statusColor,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun SettingOptionChip(
    label: String,
    selected: Boolean,
    isBreakStyle: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = when {
        selected && isBreakStyle -> Color(0xFFDCFCE7)
        selected -> Color(0xFFFFF1F2)
        else -> Color(0xFFF8FAFC)
    }
    val border = when {
        selected && isBreakStyle -> Color(0xFF86EFAC)
        selected -> Color(0xFFFDA4AF)
        else -> Color(0xFFE8EEF5)
    }
    val fg = when {
        selected && isBreakStyle -> FreshMintShadow
        selected -> Color(0xFFBE123C)
        else -> SlateInk
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(1.dp, border)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
    }
}
