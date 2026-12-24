package com.lemonkids.kidliteracy.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lemonkids.kidliteracy.R
import com.lemonkids.kidliteracy.feature.home.DailyMissionCompletionSnapshot
import com.lemonkids.kidliteracy.feature.home.MissionGroupSummary
import com.lemonkids.kidliteracy.feature.home.sampleZootopiaVictorySnapshot
import com.lemonkids.kidliteracy.ui.theme.Ink
import com.lemonkids.kidliteracy.ui.theme.LemonLiteracyTheme
import com.lemonkids.kidliteracy.ui.theme.Wheat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private enum class VictoryParticleShape { RIBBON, STAR, PAW, CIRCLE }

private data class VictoryConfettiSpec(
    val originXFraction: Float,
    val originYFraction: Float,
    val velocityX: Float,
    val velocityY: Float,
    val gravity: Float,
    val sizeDp: Float,
    val spinSpeed: Float,
    val swayAmp: Float,
    val swayPhase: Float,
    val color: Color,
    val shape: VictoryParticleShape
)

private data class ZootopiaCheerCameo(
    val avatarRes: Int,
    val name: String,
    val cheerText: String,
    val accent: Color
)

private val ZOOTOPIA_CHEER_CAMEOS = listOf(
    ZootopiaCheerCameo(R.drawable.zootopia_char_bogo, "牛局长", "特批全城表扬！", Color(0xFF1E5EC9)),
    ZootopiaCheerCameo(R.drawable.zootopia_char_clawhauser, "豹警官", "送你糖霜甜甜圈！", Color(0xFFD95B96)),
    ZootopiaCheerCameo(R.drawable.zootopia_char_flash, "闪电", "太……棒……啦！", Color(0xFF228B4E))
)

private val ZOOTOPIA_EASTER_EGG_PRAISES = listOf(
    "尼克：小警官今天太厉害了，请你吃一根红爪爪冰棍！🐾",
    "朱迪：胡萝卜录音笔已经记下你的满分表现啦！🥕",
    "牛局长：四区全线结案！破格授予今日三星黄金警徽！⭐",
    "豹警官：哇塞！我刚出炉的草莓甜甜圈全分给你！🍩",
    "朱迪 & 尼克：明天我们继续一起守护动物城吧！🚔"
)

/**
 * 电影经典道具：尼克的红爪爪冰棍（Pawpsicle）。
 * 冰棍木签 + 红莓爪垫造型 + 四个圆润小爪趾 + 冰霜高光。
 */
@Composable
internal fun PawpsicleIcon(
    modifier: Modifier = Modifier,
    size: Dp = 56.dp
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        fun x(v: Float) = w * (v / 64f)
        fun y(v: Float) = h * (v / 64f)

        rotate(degrees = -16f, pivot = Offset(w / 2f, h / 2f)) {
            // 木签
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(Color(0xFFEBC388), Color(0xFFC48C48))),
                topLeft = Offset(x(28.5f), y(42f)),
                size = Size(x(7f), y(19f)),
                cornerRadius = CornerRadius(x(3.5f), y(3.5f))
            )
            drawRoundRect(
                color = Color(0xFF8C5A22),
                topLeft = Offset(x(28.5f), y(42f)),
                size = Size(x(7f), y(19f)),
                cornerRadius = CornerRadius(x(3.5f), y(3.5f)),
                style = Stroke(width = x(1.4f))
            )

            val popBrush = Brush.radialGradient(
                colors = listOf(Color(0xFFFF7A85), Color(0xFFE62B45), Color(0xFFB31229)),
                center = Offset(x(27f), y(24f)),
                radius = x(28f)
            )
            val outline = Color(0xFF850A1C)

            // 主肉垫冰块
            drawOval(
                brush = popBrush,
                topLeft = Offset(x(15.5f), y(23f)),
                size = Size(x(33f), y(24.5f))
            )
            drawOval(
                color = outline,
                topLeft = Offset(x(15.5f), y(23f)),
                size = Size(x(33f), y(24.5f)),
                style = Stroke(width = x(1.8f))
            )

            // 四个圆润小爪趾
            val toes = listOf(
                Triple(14.5f, 22f, 5.2f),
                Triple(25.5f, 14f, 5.8f),
                Triple(38.5f, 14f, 5.8f),
                Triple(49.5f, 22f, 5.2f)
            )
            toes.forEach { (tx, ty, tr) ->
                drawCircle(brush = popBrush, radius = x(tr), center = Offset(x(tx), y(ty)))
                drawCircle(
                    color = outline,
                    radius = x(tr),
                    center = Offset(x(tx), y(ty)),
                    style = Stroke(width = x(1.5f))
                )
                // 冰霜高光点
                drawCircle(
                    color = Color.White.copy(alpha = 0.55f),
                    radius = x(tr * 0.28f),
                    center = Offset(x(tx - tr * 0.28f), y(ty - tr * 0.28f))
                )
            }

            // 冰棍表面晶莹弧线高光
            drawArc(
                color = Color.White.copy(alpha = 0.62f),
                startAngle = 205f,
                sweepAngle = 72f,
                useCenter = false,
                topLeft = Offset(x(20f), y(26.5f)),
                size = Size(x(22f), y(15f)),
                style = Stroke(width = x(2.4f), cap = StrokeCap.Round)
            )
        }
    }
}

/**
 * 电影经典道具：豹警官的草莓糖霜彩虹甜甜圈。
 */
@Composable
internal fun ZootopiaDonutIcon(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    Canvas(modifier = modifier.size(size)) {
        val r = this.size.minDimension / 2f
        val c = center
        // 烘焙面包圈外层
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFF6C27C), Color(0xFFD68D3E)),
                center = Offset(c.x - r * 0.2f, c.y - r * 0.2f),
                radius = r * 1.1f
            ),
            radius = r * 0.92f,
            center = c
        )
        // 粉色草莓糖霜
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFFFA5CE), Color(0xFFFF69AA)),
                center = Offset(c.x - r * 0.15f, c.y - r * 0.15f),
                radius = r * 0.9f
            ),
            radius = r * 0.78f,
            center = c
        )
        // 中心甜甜圈洞
        drawCircle(color = Color(0xFF1A3A6E), radius = r * 0.28f, center = c)
        drawCircle(
            color = Color(0xFFC4792B),
            radius = r * 0.28f,
            center = c,
            style = Stroke(width = r * 0.08f)
        )
        // 彩色糖针
        val sprinkles = listOf(
            Triple(-0.46f, -0.22f, Color(0xFFFFE45E)),
            Triple(0.05f, -0.52f, Color(0xFF56CCF2)),
            Triple(0.46f, -0.18f, Color(0xFF6FCF97)),
            Triple(0.36f, 0.36f, Color(0xFFFFF8E1)),
            Triple(-0.34f, 0.40f, Color(0xFF56CCF2)),
            Triple(-0.04f, 0.54f, Color(0xFFFFE45E))
        )
        sprinkles.forEachIndexed { idx, (dx, dy, col) ->
            val pos = Offset(c.x + r * dx, c.y + r * dy)
            rotate(degrees = 28f * idx, pivot = pos) {
                drawLine(
                    color = col,
                    start = Offset(pos.x - r * 0.10f, pos.y),
                    end = Offset(pos.x + r * 0.10f, pos.y),
                    strokeWidth = r * 0.09f,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

/**
 * ZPD 官方「荣耀结案 · CASE CLOSED」倾斜红金印章。
 */
@Composable
internal fun ZpdCaseClosedStamp(
    modifier: Modifier = Modifier,
    size: Dp = 108.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = -13f },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f
            drawCircle(
                color = Color(0x18E02836),
                radius = r * 0.94f
            )
            drawCircle(
                color = Color(0xFFD62332),
                radius = r * 0.92f,
                style = Stroke(width = r * 0.085f)
            )
            drawCircle(
                color = Color(0xFFD62332),
                radius = r * 0.78f,
                style = Stroke(
                    width = r * 0.032f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
                )
            )
            // 横向印章条带
            drawRoundRect(
                color = Color(0xFFD62332),
                topLeft = Offset(this.size.width * 0.06f, this.size.height * 0.34f),
                size = Size(this.size.width * 0.88f, this.size.height * 0.32f),
                cornerRadius = CornerRadius(r * 0.14f, r * 0.14f)
            )
            drawRoundRect(
                color = Color(0xFFFFF4D2),
                topLeft = Offset(this.size.width * 0.09f, this.size.height * 0.37f),
                size = Size(this.size.width * 0.82f, this.size.height * 0.26f),
                cornerRadius = CornerRadius(r * 0.10f, r * 0.10f),
                style = Stroke(width = r * 0.025f)
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "★ ZPD ★",
                color = Color(0xFFD62332),
                fontSize = 10.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 1.sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "荣耀结案",
                color = Color(0xFFFFF8E4),
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 1.5.sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "CASE CLOSED",
                color = Color(0xFFD62332),
                fontSize = 8.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.6.sp
            )
        }
    }
}

/**
 * 疯狂动物城主题「全任务（4 组字）完成胜利结算大庆典」全屏动效弹窗。
 *
 * 动画分镜时间轴：
 * - Act 0 (0–380ms)：动物城夜幕与双探照灯、动物城快轨星光入场；
 * - Act 1 (320–1150ms)：4 组巡逻区徽章（市中心/雨林/冰川/撒哈拉）按节奏连环点亮 + 渐升音阶 + 轻震动；
 * - Act 2 (920–1780ms)：朱迪 & 尼克弹跳登场 + 旋转金光射线 + 巨型 ZPD 黄金警徽 + 爪爪冰棍/胡萝卜笔/甜甜圈悬浮；
 * - Act 3 (1720–2400ms)：「荣耀结案」官方印章重磅盖下 + 微震反馈 + 凯旋号角 + 双波段动物城礼花彩带爆发；
 * - Act 4 (2320ms+)：牛局长/豹警官/闪电全员喝彩 + 彩蛋点击互动 + 儿童友好大按钮（凯旋回首页 / 再看一遍），右上角关闭按钮或系统返回键停留在当前页。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ZootopiaVictoryCelebrationOverlay(
    childName: String,
    snapshot: DailyMissionCompletionSnapshot,
    onGoHome: () -> Unit,
    onStayHere: () -> Unit,
    enableSoundByDefault: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    val soundPlayer = remember { ZootopiaVictorySoundPlayer() }
    var isMuted by remember { mutableStateOf(!enableSoundByDefault) }
    var replayEpoch by remember { mutableIntStateOf(0) }
    var bonusBurstEpoch by remember { mutableIntStateOf(0) }
    var easterEggTapCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(isMuted) {
        soundPlayer.isMuted = isMuted
    }
    DisposableEffect(soundPlayer) {
        onDispose { soundPlayer.release() }
    }

    // 编排主状态机 Animatable
    val backdropAlpha = remember { Animatable(0f) }
    val headerSlideY = remember { Animatable(-36f) }
    val headerAlpha = remember { Animatable(0f) }
    val litDistrictCount = remember { mutableIntStateOf(0) }
    val duoScale = remember { Animatable(0.55f) }
    val duoOffsetY = remember { Animatable(90f) }
    val duoAlpha = remember { Animatable(0f) }
    val badgeScale = remember { Animatable(0.25f) }
    val badgeRotate = remember { Animatable(-36f) }
    val badgeAlpha = remember { Animatable(0f) }
    val certificateAlpha = remember { Animatable(0f) }
    val certificateSlideX = remember { Animatable(48f) }
    val stampScale = remember { Animatable(2.7f) }
    val stampAlpha = remember { Animatable(0f) }
    val stampImpactRing = remember { Animatable(0f) }
    val screenShakeX = remember { Animatable(0f) }
    val mainConfettiProgress = remember { Animatable(0f) }
    val bonusConfettiProgress = remember { Animatable(0f) }
    val actionsAlpha = remember { Animatable(0f) }
    val actionsOffsetY = remember { Animatable(28f) }
    var stampLanded by remember { mutableStateOf(false) }

    // 每次进入或点击「再看一遍」从 0ms 完整重放 5 幕时间轴
    LaunchedEffect(replayEpoch) {
        stampLanded = false
        litDistrictCount.intValue = 0
        backdropAlpha.snapTo(0f)
        headerSlideY.snapTo(-36f)
        headerAlpha.snapTo(0f)
        duoScale.snapTo(0.55f)
        duoOffsetY.snapTo(90f)
        duoAlpha.snapTo(0f)
        badgeScale.snapTo(0.25f)
        badgeRotate.snapTo(-36f)
        badgeAlpha.snapTo(0f)
        certificateAlpha.snapTo(0f)
        certificateSlideX.snapTo(48f)
        stampScale.snapTo(2.7f)
        stampAlpha.snapTo(0f)
        stampImpactRing.snapTo(0f)
        screenShakeX.snapTo(0f)
        mainConfettiProgress.snapTo(0f)
        actionsAlpha.snapTo(0f)
        actionsOffsetY.snapTo(28f)

        // Act 0 (0ms): 动物城夜幕、双探照灯与顶部荣誉条滑入
        launch { backdropAlpha.animateTo(1f, tween(340, easing = FastOutSlowInEasing)) }
        launch {
            delay(110L)
            launch { headerAlpha.animateTo(1f, tween(300)) }
            launch {
                headerSlideY.animateTo(
                    0f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
        }

        // Act 1 (300ms): 4 组巡逻区徽章依次点亮 + 上行音阶 + 轻触觉反馈
        delay(300L)
        val groupCount = snapshot.groupSummaries.size.coerceAtLeast(1)
        for (idx in 0 until groupCount) {
            litDistrictCount.intValue = idx + 1
            soundPlayer.playDistrictChime(idx)
            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
            delay(165L)
        }

        // Act 2 (960ms): 朱迪&尼克弹跳跃入 + 巨型 ZPD 黄金警徽旋转升起 + 结案荣誉卡滑入
        launch { duoAlpha.animateTo(1f, tween(240)) }
        launch {
            duoScale.animateTo(
                1f,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)
            )
        }
        launch {
            duoOffsetY.animateTo(
                0f,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)
            )
        }
        launch {
            delay(180L)
            launch { badgeAlpha.animateTo(1f, tween(220)) }
            launch {
                badgeScale.animateTo(
                    1f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
            launch {
                badgeRotate.animateTo(
                    0f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
        }
        launch {
            delay(220L)
            launch { certificateAlpha.animateTo(1f, tween(320)) }
            launch {
                certificateSlideX.animateTo(
                    0f,
                    spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
                )
            }
        }

        // Act 3 (1720ms): 「荣耀结案」官方印章重磅盖章 + 冲击波 + 屏幕微震 + 凯旋号角 + 全屏动物城彩带礼花
        delay(680L)
        launch { stampAlpha.animateTo(1f, tween(130)) }
        stampScale.animateTo(0.94f, tween(190, easing = FastOutSlowInEasing))
        stampLanded = true
        soundPlayer.playStampAndFanfare()
        runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
        launch {
            stampScale.animateTo(
                1f,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
            )
        }
        launch {
            stampImpactRing.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
        }
        launch {
            for (dx in listOf(-6f, 6f, -3.5f, 3f, 0f)) {
                screenShakeX.animateTo(dx, tween(36))
            }
        }
        launch {
            mainConfettiProgress.animateTo(1f, tween(2_750, easing = LinearEasing))
        }

        // Act 4 (2300ms): 儿童大操作按钮与全员喝彩稳健呈现
        delay(420L)
        launch { actionsAlpha.animateTo(1f, tween(320)) }
        launch {
            actionsOffsetY.animateTo(
                0f,
                spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
            )
        }
    }

    // 彩蛋点击触发额外爪印彩带与音效
    LaunchedEffect(bonusBurstEpoch) {
        if (bonusBurstEpoch > 0) {
            bonusConfettiProgress.snapTo(0f)
            bonusConfettiProgress.animateTo(1f, tween(1_650, easing = LinearEasing))
        }
    }

    fun triggerInteractiveEgg() {
        easterEggTapCount++
        bonusBurstEpoch++
        soundPlayer.playSparklePop()
        runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    }

    // 持续律动环境光效（探照灯、金光射线、角色悬浮、动物城快轨、天空烟花）
    val ambient = rememberInfiniteTransition(label = "zootopia-victory-ambient")
    val sunburstAngle by ambient.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(24_000, easing = LinearEasing)),
        label = "sunburst-angle"
    )
    val searchlightSweep by ambient.animateFloat(
        initialValue = -24f,
        targetValue = 24f,
        animationSpec = infiniteRepeatable(tween(3_600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "searchlight-sweep"
    )
    val duoHoverY by ambient.animateFloat(
        initialValue = 0f,
        targetValue = -9f,
        animationSpec = infiniteRepeatable(tween(1_900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "duo-hover-y"
    )
    val propBob by ambient.animateFloat(
        initialValue = -5f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(tween(1_650, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "prop-bob"
    )
    val trainProgress by ambient.animateFloat(
        initialValue = -0.25f,
        targetValue = 1.25f,
        animationSpec = infiniteRepeatable(tween(7_200, easing = LinearEasing)),
        label = "zootopia-express-train"
    )
    val skyFireworkPhase by ambient.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2_800, easing = LinearEasing)),
        label = "sky-firework-phase"
    )

    val mainConfetti = remember(replayEpoch) { buildVictoryConfettiBurst(count = 72, seed = replayEpoch + 11) }
    val bonusConfetti = remember(bonusBurstEpoch) { buildVictoryConfettiBurst(count = 32, seed = bonusBurstEpoch + 97, fromCenter = true) }

    Dialog(
        onDismissRequest = onStayHere,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .testTag("zootopia-victory-overlay")
                .graphicsLayer {
                    alpha = backdropAlpha.value
                    translationX = screenShakeX.value
                }
        ) {
            val scale = gardenLayoutScale(maxWidth.value)
            val isLandscapeWide = maxWidth >= 700.dp && maxWidth > maxHeight

            // 1. 疯狂动物城全景夜景 + 探照灯 + 动物城快轨 + 柔和天空烟花
            Image(
                painter = painterResource(R.drawable.zootopia_city_bg),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xCC091B42),
                                Color(0xB8113470),
                                Color(0xCC0D234A)
                            )
                        )
                    )
            )
            ZootopiaSkyBackdropEffects(
                searchlightSweep = searchlightSweep,
                trainProgress = trainProgress,
                fireworkPhase = skyFireworkPhase,
                modifier = Modifier.matchParentSize()
            )

            // 2. 主舞台内容区
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 22.dp * scale, vertical = 14.dp * scale),
                contentAlignment = Alignment.Center
            ) {
                // 右上角静音与关闭按钮
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0x66FFFFFF),
                        border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.72f))
                    ) {
                        IconButton(
                            onClick = { isMuted = !isMuted },
                            modifier = Modifier
                                .size(42.dp)
                                .testTag("victory-mute-button")
                        ) {
                            Icon(
                                imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (isMuted) "开启音效" else "静音",
                                tint = Color.White
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = Color(0x66FFFFFF),
                        border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.72f))
                    ) {
                        IconButton(
                            onClick = onStayHere,
                            modifier = Modifier
                                .size(42.dp)
                                .testTag("victory-close-button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "关闭庆典", tint = Color.White)
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .widthIn(max = 1140.dp * scale)
                        .fillMaxWidth()
                        .then(if (!isLandscapeWide) Modifier.verticalScroll(rememberScrollState()) else Modifier.fillMaxHeight()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp * scale)
                ) {
                    // Act 0 + Act 1: 顶部 ZPD 荣耀缎带 + 4 组巡逻区连环点亮轨
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 96.dp)
                            .graphicsLayer {
                                alpha = headerAlpha.value
                                translationY = headerSlideY.value
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp * scale)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFFFFE58A),
                            border = BorderStroke(2.dp, Color.White),
                            shadowElevation = 0.dp
                        ) {
                            Text(
                                text = "★ ZPD 动物城警局 · 今日全城巡逻结案大庆典 ★",
                                color = Color(0xFF13387D),
                                fontSize = (if (isLandscapeWide) 14.5.sp else 12.5.sp) * scale,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 5.dp)
                            )
                        }
                        ZootopiaDistrictRelayBar(
                            groups = snapshot.groupSummaries,
                            litCount = litDistrictCount.intValue,
                            scale = scale
                        )
                    }

                    // Act 2 + Act 3 + Act 4: 中央英雄展示台 + 荣耀结案证书卡
                    val currentPraise = if (easterEggTapCount == 0) {
                        "朱迪 & 尼克：太棒啦！全部 ${snapshot.totalGroups} 组汉字一个不落，动物城因你而骄傲！"
                    } else {
                        ZOOTOPIA_EASTER_EGG_PRAISES[(easterEggTapCount - 1) % ZOOTOPIA_EASTER_EGG_PRAISES.size]
                    }

                    if (isLandscapeWide) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(22.dp * scale)
                        ) {
                            // 左侧：朱迪 & 尼克 + 金光射线 + 巨型黄金警徽 + 电影道具互动舞台
                            Box(
                                modifier = Modifier
                                    .weight(0.95f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.Center
                            ) {
                                ZootopiaHeroStage(
                                    sunburstAngle = sunburstAngle,
                                    duoScale = duoScale.value,
                                    duoOffsetY = duoOffsetY.value + duoHoverY,
                                    duoAlpha = duoAlpha.value,
                                    badgeScale = badgeScale.value,
                                    badgeRotate = badgeRotate.value,
                                    badgeAlpha = badgeAlpha.value,
                                    propBob = propBob,
                                    scale = scale,
                                    onTapProp = ::triggerInteractiveEgg
                                )
                            }

                            // 右侧：ZPD 结案勋章证书 + 盖章 + 全员喝彩 + 底部大按钮
                            Box(
                                modifier = Modifier
                                    .weight(1.15f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.Center
                            ) {
                                ZootopiaHonorCertificatePanel(
                                    childName = childName,
                                    snapshot = snapshot,
                                    praiseText = currentPraise,
                                    certificateAlpha = certificateAlpha.value,
                                    certificateSlideX = certificateSlideX.value,
                                    stampScale = stampScale.value,
                                    stampAlpha = stampAlpha.value,
                                    stampImpactRing = stampImpactRing.value,
                                    stampLanded = stampLanded,
                                    actionsAlpha = actionsAlpha.value,
                                    actionsOffsetY = actionsOffsetY.value,
                                    scale = scale,
                                    onGoHome = onGoHome,
                                    onReplay = {
                                        easterEggTapCount = 0
                                        replayEpoch++
                                    },
                                    onTapStamp = ::triggerInteractiveEgg
                                )
                            }
                        }
                    } else {
                        ZootopiaHeroStage(
                            sunburstAngle = sunburstAngle,
                            duoScale = duoScale.value,
                            duoOffsetY = duoOffsetY.value + duoHoverY,
                            duoAlpha = duoAlpha.value,
                            badgeScale = badgeScale.value,
                            badgeRotate = badgeRotate.value,
                            badgeAlpha = badgeAlpha.value,
                            propBob = propBob,
                            scale = scale * 0.85f,
                            onTapProp = ::triggerInteractiveEgg
                        )
                        ZootopiaHonorCertificatePanel(
                            childName = childName,
                            snapshot = snapshot,
                            praiseText = currentPraise,
                            certificateAlpha = certificateAlpha.value,
                            certificateSlideX = certificateSlideX.value,
                            stampScale = stampScale.value,
                            stampAlpha = stampAlpha.value,
                            stampImpactRing = stampImpactRing.value,
                            stampLanded = stampLanded,
                            actionsAlpha = actionsAlpha.value,
                            actionsOffsetY = actionsOffsetY.value,
                            scale = scale * 0.92f,
                            onGoHome = onGoHome,
                            onReplay = {
                                easterEggTapCount = 0
                                replayEpoch++
                            },
                            onTapStamp = ::triggerInteractiveEgg
                        )
                    }
                }
            }

            // 3. 最顶层物理彩带与爪印礼花 Canvas（不拦截触控）
            VictoryConfettiCanvas(
                particles = mainConfetti,
                progress = mainConfettiProgress.value,
                modifier = Modifier.matchParentSize()
            )
            if (bonusBurstEpoch > 0) {
                VictoryConfettiCanvas(
                    particles = bonusConfetti,
                    progress = bonusConfettiProgress.value,
                    modifier = Modifier.matchParentSize()
                )
            }
        }
    }
}

@Composable
private fun ZootopiaSkyBackdropEffects(
    searchlightSweep: Float,
    trainProgress: Float,
    fireworkPhase: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // 底部暖金城市辉光
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x52FFD66B), Color(0x1C2E9DFF), Color.Transparent),
                center = Offset(w * 0.34f, h * 0.62f),
                radius = w * 0.48f
            ),
            radius = w * 0.48f,
            center = Offset(w * 0.34f, h * 0.62f)
        )

        // 左右两束扫过天际线的庆典探照灯
        rotate(degrees = searchlightSweep, pivot = Offset(w * 0.12f, h * 1.05f)) {
            val leftBeam = Path().apply {
                moveTo(w * 0.12f, h * 1.05f)
                lineTo(w * 0.02f, -h * 0.1f)
                lineTo(w * 0.25f, -h * 0.1f)
                close()
            }
            drawPath(
                leftBeam,
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0x00FFE38A), Color(0x28FFE38A), Color(0x40FFD04D))
                )
            )
        }
        rotate(degrees = -searchlightSweep * 0.9f, pivot = Offset(w * 0.88f, h * 1.05f)) {
            val rightBeam = Path().apply {
                moveTo(w * 0.88f, h * 1.05f)
                lineTo(w * 0.75f, -h * 0.1f)
                lineTo(w * 0.98f, -h * 0.1f)
                close()
            }
            drawPath(
                rightBeam,
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0x0052B4FF), Color(0x2452B4FF), Color(0x382E9DFF))
                )
            )
        }

        // 动物城快轨光带（缓缓驶过背景高架）
        val railY = h * 0.76f
        val trainHeadX = w * trainProgress
        val trainLen = w * 0.22f
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, Color(0x70FFE17D), Color(0xB8FFFDF2), Color.Transparent),
                startX = trainHeadX - trainLen,
                endX = trainHeadX + w * 0.04f
            ),
            start = Offset(trainHeadX - trainLen, railY),
            end = Offset(trainHeadX, railY),
            strokeWidth = 4.dp.toPx(),
            cap = StrokeCap.Round
        )

        // 远景天空柔和烟花（两朵交错绽放）
        val bursts = listOf(
            Triple(Offset(w * 0.18f, h * 0.22f), fireworkPhase, Color(0xFFFFD859)),
            Triple(Offset(w * 0.84f, h * 0.20f), (fireworkPhase + 0.5f) % 1f, Color(0xFF66D2FF))
        )
        bursts.forEach { (origin, p, color) ->
            val alpha = ((1f - p) * (p / 0.2f).coerceAtMost(1f)).coerceIn(0f, 1f) * 0.65f
            val maxR = 54.dp.toPx() * p
            for (k in 0 until 10) {
                val a = (2.0 * PI * k) / 10.0
                val end = Offset(
                    origin.x + (cos(a) * maxR).toFloat(),
                    origin.y + (sin(a) * maxR).toFloat()
                )
                drawLine(
                    color = color.copy(alpha = alpha),
                    start = Offset(
                        origin.x + (cos(a) * maxR * 0.45f).toFloat(),
                        origin.y + (sin(a) * maxR * 0.45f).toFloat()
                    ),
                    end = end,
                    strokeWidth = 2.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawCircle(color = Color.White.copy(alpha = alpha), radius = 2.dp.toPx(), center = end)
            }
        }
    }
}

/**
 * 顶部 4 组巡逻区徽章连环点亮进度轨。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZootopiaDistrictRelayBar(
    groups: List<MissionGroupSummary>,
    litCount: Int,
    scale: Float
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp * scale, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp * scale)
    ) {
        groups.forEachIndexed { idx, group ->
            val lit = idx < litCount
            val popScale = remember(idx) { Animatable(0.76f) }
            LaunchedEffect(lit) {
                if (lit) {
                    popScale.snapTo(0.74f)
                    popScale.animateTo(
                        1f,
                        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
                    )
                } else {
                    popScale.snapTo(0.82f)
                }
            }
            Surface(
                modifier = Modifier
                    .testTag("victory-district-$idx")
                    .graphicsLayer {
                        scaleX = popScale.value
                        scaleY = popScale.value
                        alpha = if (lit) 1f else 0.40f
                    },
                shape = RoundedCornerShape(50),
                color = if (lit) group.district.badgeBgColor.copy(alpha = 0.96f) else Color(0x45FFFFFF),
                border = BorderStroke(
                    width = if (lit) 2.2.dp else 1.5.dp,
                    color = if (lit) group.district.accentColor else Color.White.copy(alpha = 0.5f)
                ),
                shadowElevation = 0.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 13.dp * scale, vertical = 6.dp * scale),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(group.district.emoji, fontSize = 15.sp * scale)
                    Text(
                        text = group.district.districtName,
                        color = if (lit) Ink else Color.White,
                        fontSize = 13.sp * scale,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Surface(
                        shape = CircleShape,
                        color = if (lit) group.district.accentColor else Color(0x55000000)
                    ) {
                        Text(
                            text = if (lit) "✓ ${group.completedCount}字" else "${group.totalCount}字",
                            color = Color.White,
                            fontSize = 11.5.sp * scale,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 左侧/中上方：朱迪 & 尼克英雄展示台 + 旋转金光射线 + 巨型 ZPD 黄金警徽 + 可点击互动电影道具。
 */
@Composable
private fun ZootopiaHeroStage(
    sunburstAngle: Float,
    duoScale: Float,
    duoOffsetY: Float,
    duoAlpha: Float,
    badgeScale: Float,
    badgeRotate: Float,
    badgeAlpha: Float,
    propBob: Float,
    scale: Float,
    onTapProp: () -> Unit
) {
    val stageSize = 350.dp * scale
    Box(
        modifier = Modifier
            .size(stageSize)
            .testTag("victory-hero-stage")
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onTapProp
            ),
        contentAlignment = Alignment.Center
    ) {
        // 旋转荣耀光束 + ZPD 雷达光环
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.minDimension * 0.49f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x9CFFE58A), Color(0x36FFD04D), Color.Transparent),
                    center = center,
                    radius = r
                ),
                radius = r,
                center = center
            )
            rotate(degrees = sunburstAngle, pivot = center) {
                val beamCount = 14
                for (i in 0 until beamCount) {
                    val startA = (360.0 / beamCount) * i * PI / 180.0
                    val endA = startA + (11.0 * PI / 180.0)
                    val beam = Path().apply {
                        moveTo(center.x, center.y)
                        lineTo(center.x + (cos(startA) * r).toFloat(), center.y + (sin(startA) * r).toFloat())
                        lineTo(center.x + (cos(endA) * r).toFloat(), center.y + (sin(endA) * r).toFloat())
                        close()
                    }
                    drawPath(beam, color = Color(0x28FFF2B0))
                }
            }
            rotate(degrees = -sunburstAngle * 0.6f, pivot = center) {
                drawCircle(
                    color = Color(0x66FFE27A),
                    radius = size.minDimension * 0.41f,
                    style = Stroke(
                        width = 2.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 12f), 0f)
                    )
                )
            }
        }

        // 朱迪 & 尼克 3D 主视觉
        Image(
            painter = painterResource(R.drawable.zootopia_duo_cutout),
            contentDescription = "朱迪和尼克为你庆祝",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(width = 304.dp * scale, height = 276.dp * scale)
                .graphicsLayer {
                    alpha = duoAlpha
                    scaleX = duoScale
                    scaleY = duoScale
                    translationY = duoOffsetY.dp.toPx()
                }
        )

        // 左上悬浮：朱迪的胡萝卜录音笔
        Surface(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 10.dp * scale, top = 26.dp * scale)
                .graphicsLayer {
                    alpha = badgeAlpha
                    translationY = propBob.dp.toPx()
                    rotationZ = -8f
                },
            shape = CircleShape,
            color = Color(0xEBFFFDF4),
            border = BorderStroke(2.2.dp, Color(0xFFFFD873)),
            shadowElevation = 0.dp
        ) {
            Box(Modifier.padding(9.dp * scale)) {
                CarrotRecorderPenIcon(size = 44.dp * scale)
            }
        }

        // 右上悬浮：尼克的红爪爪冰棍（Pawpsicle）
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 10.dp * scale, top = 20.dp * scale)
                .graphicsLayer {
                    alpha = badgeAlpha
                    translationY = (-propBob).dp.toPx()
                    rotationZ = 10f
                },
            shape = CircleShape,
            color = Color(0xEBFFF4F6),
            border = BorderStroke(2.2.dp, Color(0xFFFFA8B8)),
            shadowElevation = 0.dp
        ) {
            Box(Modifier.padding(8.dp * scale)) {
                PawpsicleIcon(size = 48.dp * scale)
            }
        }

        // 左下悬浮：豹警官草莓甜甜圈
        Surface(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 18.dp * scale, bottom = 36.dp * scale)
                .graphicsLayer {
                    alpha = badgeAlpha
                    translationY = (-propBob * 0.7f).dp.toPx()
                },
            shape = CircleShape,
            color = Color(0xE8FFF7FB),
            border = BorderStroke(2.dp, Color(0xFFFFB7D9)),
            shadowElevation = 0.dp
        ) {
            Box(Modifier.padding(7.dp * scale)) {
                ZootopiaDonutIcon(size = 38.dp * scale)
            }
        }

        // 右下前景：巨型正版 ZPD 黄金警徽
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 6.dp * scale, bottom = 10.dp * scale)
                .graphicsLayer {
                    alpha = badgeAlpha
                    scaleX = badgeScale
                    scaleY = badgeScale
                    rotationZ = badgeRotate
                }
        ) {
            ZpdPoliceBadgeIcon(
                lit = true,
                justLit = badgeAlpha > 0.9f,
                size = 96.dp * scale
            )
        }

        // 底部互动彩蛋轻提示
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .graphicsLayer { alpha = badgeAlpha * 0.92f },
            shape = CircleShape,
            color = Color(0x99081B3E),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f))
        ) {
            Text(
                text = "✨ 点一点朱迪和尼克有惊喜",
                color = Color(0xFFFFF4C2),
                fontSize = 11.5.sp * scale,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}

/**
 * 右侧：ZPD 荣耀结案证书面板（含重磅盖章动画、字数拆解、全员喝彩与儿童友好操作按钮）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZootopiaHonorCertificatePanel(
    childName: String,
    snapshot: DailyMissionCompletionSnapshot,
    praiseText: String,
    certificateAlpha: Float,
    certificateSlideX: Float,
    stampScale: Float,
    stampAlpha: Float,
    stampImpactRing: Float,
    stampLanded: Boolean,
    actionsAlpha: Float,
    actionsOffsetY: Float,
    scale: Float,
    onGoHome: () -> Unit,
    onReplay: () -> Unit,
    onTapStamp: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = certificateAlpha
                translationX = certificateSlideX
            }
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(30.dp),
            color = Color(0xFAFFFDF6),
            border = BorderStroke(3.dp, Color(0xFFFFD86B)),
            shadowElevation = 0.dp
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                ZootopiaPawWatermark(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 10.dp, bottom = 10.dp)
                        .size(110.dp * scale),
                    tint = Color(0xFF1E7BF2).copy(alpha = 0.06f)
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp * scale, vertical = 20.dp * scale),
                    verticalArrangement = Arrangement.spacedBy(12.dp * scale)
                ) {
                    // 1. 证书主标题（留出右上角给「荣耀结案」印章）
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 92.dp * scale),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "太棒啦，${childName}小警官！",
                            color = Ink,
                            fontSize = 27.sp * scale,
                            fontWeight = FontWeight.Black,
                            maxLines = 2,
                            modifier = Modifier.testTag("victory-title")
                        )
                        Text(
                            text = "今日 ${snapshot.totalGroups} 组共 ${snapshot.completedCharacters} 个汉字全部完整认完！",
                            color = Color(0xFF1B5AC4),
                            fontSize = 15.5.sp * scale,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }

                    // 2. 战绩胶囊：新字 + 复习 + 全勤警徽
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp * scale),
                        verticalArrangement = Arrangement.spacedBy(6.dp * scale)
                    ) {
                        if (snapshot.pendingCompletedCount > 0) {
                            VictoryStatChip(
                                emoji = "🌟",
                                label = "新字探索 ${snapshot.pendingCompletedCount} 字",
                                bg = Color(0xFFFFF3D9),
                                border = Color(0xFFFFC252),
                                textColor = Color(0xFFA85400),
                                scale = scale
                            )
                        }
                        if (snapshot.recognizedCompletedCount > 0) {
                            VictoryStatChip(
                                emoji = "📘",
                                label = "复习巩固 ${snapshot.recognizedCompletedCount} 字",
                                bg = Color(0xFFE9F5FF),
                                border = Color(0xFF8BC8FF),
                                textColor = Color(0xFF1158B8),
                                scale = scale
                            )
                        }
                        VictoryStatChip(
                            emoji = "🏆",
                            label = "${snapshot.completedGroups}/${snapshot.totalGroups} 巡逻区全通关",
                            bg = Color(0xFFE8FAED),
                            border = Color(0xFF6DD486),
                            textColor = Color(0xFF157834),
                            scale = scale
                        )
                    }

                    // 3. 朱迪 & 尼克语音风格夸奖气泡（随彩蛋点击切换）
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("victory-praise-bubble"),
                        shape = RoundedCornerShape(18.dp),
                        color = Color(0xFFF3F8FF),
                        border = BorderStroke(1.6.dp, Color(0xFFC8E2FF))
                    ) {
                        AnimatedContent(
                            targetState = praiseText,
                            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                            label = "praise-bubble-text"
                        ) { text ->
                            Text(
                                text = text,
                                color = Color(0xFF183866),
                                fontSize = 14.5.sp * scale,
                                lineHeight = 20.sp * scale,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 14.dp * scale, vertical = 10.dp * scale)
                            )
                        }
                    }

                    // 4. 动物城全员喝彩团（牛局长 / 豹警官 / 闪电）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp * scale)
                    ) {
                        ZOOTOPIA_CHEER_CAMEOS.forEach { cameo ->
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp),
                                color = Color.White,
                                border = BorderStroke(1.4.dp, cameo.accent.copy(alpha = 0.30f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp * scale, vertical = 7.dp * scale),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp * scale)
                                ) {
                                    Image(
                                        painter = painterResource(cameo.avatarRes),
                                        contentDescription = cameo.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(36.dp * scale)
                                            .clip(CircleShape)
                                            .border(2.dp, cameo.accent.copy(alpha = 0.65f), CircleShape)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = cameo.name,
                                            color = cameo.accent,
                                            fontSize = 11.5.sp * scale,
                                            fontWeight = FontWeight.Black,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = cameo.cheerText,
                                            color = Ink,
                                            fontSize = 11.sp * scale,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 5. Act 4: 儿童友好大交互按钮组（统一仅保留凯旋回首页与再看一遍两大按钮）
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                alpha = actionsAlpha
                                translationY = actionsOffsetY
                            },
                        horizontalArrangement = Arrangement.spacedBy(10.dp * scale)
                    ) {
                        // 主按钮：凯旋回首页
                        Box(
                            modifier = Modifier
                                .weight(1.35f)
                                .height(54.dp * scale)
                                .testTag("victory-home-button")
                                .clip(CircleShape)
                                .background(
                                    Brush.verticalGradient(listOf(Color(0xFFFFA53B), Color(0xFFEE6512))),
                                    CircleShape
                                )
                                .border(2.5.dp, Color.White, CircleShape)
                                .clickable(onClick = onGoHome),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "🏠 凯旋回首页",
                                color = Color.White,
                                fontSize = 18.sp * scale,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        // 副按钮：再看一遍
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp * scale)
                                .testTag("victory-replay-button")
                                .clip(CircleShape)
                                .background(
                                    Brush.verticalGradient(listOf(Color(0xFF42AEFF), Color(0xFF1A73E8))),
                                    CircleShape
                                )
                                .border(2.5.dp, Color.White, CircleShape)
                                .clickable(onClick = onReplay),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "✨ 再看一遍",
                                color = Color.White,
                                fontSize = 16.5.sp * scale,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        }

        // Act 3: 证书右上角「荣耀结案」官方盖章 + 冲击光环
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = (-10).dp * scale, y = 8.dp * scale)
                .size(116.dp * scale)
                .testTag("victory-stamp")
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = stampLanded,
                    onClick = onTapStamp
                ),
            contentAlignment = Alignment.Center
        ) {
            if (stampImpactRing > 0f && stampImpactRing < 1f) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val p = stampImpactRing
                    drawCircle(
                        color = Color(0xFFE63946).copy(alpha = (1f - p) * 0.72f),
                        radius = size.minDimension * (0.30f + 0.35f * p),
                        style = Stroke(width = (4.5f * (1f - p * 0.6f)).dp.toPx())
                    )
                    drawCircle(
                        color = Wheat.copy(alpha = (1f - p) * 0.65f),
                        radius = size.minDimension * (0.22f + 0.42f * p),
                        style = Stroke(width = (3f * (1f - p * 0.5f)).dp.toPx())
                    )
                }
            }
            ZpdCaseClosedStamp(
                size = 104.dp * scale,
                modifier = Modifier.graphicsLayer {
                    alpha = stampAlpha
                    scaleX = stampScale
                    scaleY = stampScale
                }
            )
        }
    }
}

@Composable
private fun VictoryStatChip(
    emoji: String,
    label: String,
    bg: Color,
    border: Color,
    textColor: Color,
    scale: Float
) {
    Surface(
        shape = CircleShape,
        color = bg,
        border = BorderStroke(1.5.dp, border),
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp * scale, vertical = 5.dp * scale),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(emoji, fontSize = 13.sp * scale)
            Text(
                text = label,
                color = textColor,
                fontSize = 13.sp * scale,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

/**
 * 双波段物理礼花彩带 Canvas（含彩带条、五角星、动物城爪印与圆点）。
 */
@Composable
private fun VictoryConfettiCanvas(
    particles: List<VictoryConfettiSpec>,
    progress: Float,
    modifier: Modifier = Modifier
) {
    if (progress <= 0f || progress >= 1f) return
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val t = progress
        val fadeAlpha = when {
            t < 0.08f -> t / 0.08f
            t > 0.72f -> ((1f - t) / 0.28f).coerceIn(0f, 1f)
            else -> 1f
        }

        particles.forEach { p ->
            val x = w * p.originXFraction +
                p.velocityX.dp.toPx() * t +
                (sin((t * 10.0 + p.swayPhase).toDouble()) * p.swayAmp.dp.toPx()).toFloat()
            val y = h * p.originYFraction +
                p.velocityY.dp.toPx() * t +
                0.5f * p.gravity.dp.toPx() * t * t
            val col = p.color.copy(alpha = fadeAlpha)
            val s = p.sizeDp.dp.toPx()

            when (p.shape) {
                VictoryParticleShape.RIBBON -> {
                    rotate(degrees = p.spinSpeed * t, pivot = Offset(x, y)) {
                        val flutter = (0.35f + 0.65f * kotlin.math.abs(cos(t * 12f + p.swayPhase)))
                        drawRoundRect(
                            color = col,
                            topLeft = Offset(x - s, y - s * 0.42f * flutter),
                            size = Size(s * 2f, s * 0.84f * flutter),
                            cornerRadius = CornerRadius(s * 0.25f, s * 0.25f)
                        )
                    }
                }
                VictoryParticleShape.STAR -> {
                    rotate(degrees = p.spinSpeed * t, pivot = Offset(x, y)) {
                        val star = Path().apply {
                            for (i in 0 until 10) {
                                val r = if (i % 2 == 0) s else s * 0.44f
                                val a = (-90.0 + i * 36.0) * PI / 180.0
                                val px = x + (r * cos(a)).toFloat()
                                val py = y + (r * sin(a)).toFloat()
                                if (i == 0) moveTo(px, py) else lineTo(px, py)
                            }
                            close()
                        }
                        drawPath(star, color = col)
                    }
                }
                VictoryParticleShape.PAW -> {
                    rotate(degrees = p.spinSpeed * 0.4f * t, pivot = Offset(x, y)) {
                        drawOval(
                            color = col,
                            topLeft = Offset(x - s * 0.52f, y - s * 0.24f),
                            size = Size(s * 1.04f, s * 0.80f)
                        )
                        drawCircle(col, radius = s * 0.22f, center = Offset(x - s * 0.48f, y - s * 0.36f))
                        drawCircle(col, radius = s * 0.24f, center = Offset(x - s * 0.16f, y - s * 0.56f))
                        drawCircle(col, radius = s * 0.24f, center = Offset(x + s * 0.18f, y - s * 0.56f))
                        drawCircle(col, radius = s * 0.22f, center = Offset(x + s * 0.48f, y - s * 0.36f))
                    }
                }
                VictoryParticleShape.CIRCLE -> {
                    drawCircle(color = col, radius = s * 0.52f, center = Offset(x, y))
                }
            }
        }
    }
}

private fun buildVictoryConfettiBurst(
    count: Int,
    seed: Int,
    fromCenter: Boolean = false
): List<VictoryConfettiSpec> {
    val palette = listOf(
        Color(0xFFFFD84D), // ZPD 金
        Color(0xFF33A3FF), // ZPD 蓝
        Color(0xFFFF8C24), // 胡萝卜橙
        Color(0xFFFF5268), // 爪爪冰棍红
        Color(0xFF42D160), // 雨林绿
        Color(0xFFFF9BD2)  // 甜甜圈粉
    )
    val shapes = VictoryParticleShape.entries
    return List(count) { i ->
        val h1 = ((i * 37 + seed * 17) % 100) / 100f
        val h2 = ((i * 53 + seed * 29) % 100) / 100f
        val h3 = ((i * 71 + seed * 43) % 100) / 100f

        val originX: Float
        val originY: Float
        val vx: Float
        val vy: Float
        if (fromCenter) {
            originX = 0.32f + (h1 - 0.5f) * 0.18f
            originY = 0.50f + (h2 - 0.5f) * 0.16f
            val angle = (2.0 * PI * i) / count.toDouble()
            val speed = 150f + h3 * 220f
            vx = (cos(angle) * speed).toFloat()
            vy = (sin(angle) * speed - 180f).toFloat()
        } else {
            when (i % 3) {
                0 -> {
                    // 左侧礼炮斜上喷射
                    originX = 0.04f
                    originY = 0.72f
                    vx = 240f + h1 * 480f
                    vy = -(360f + h2 * 360f)
                }
                1 -> {
                    // 右侧礼炮斜上喷射
                    originX = 0.96f
                    originY = 0.72f
                    vx = -(240f + h1 * 480f)
                    vy = -(360f + h2 * 360f)
                }
                else -> {
                    // 顶部天女散花
                    originX = 0.12f + h1 * 0.76f
                    originY = -0.04f
                    vx = (h2 - 0.5f) * 180f
                    vy = 110f + h3 * 220f
                }
            }
        }
        VictoryConfettiSpec(
            originXFraction = originX,
            originYFraction = originY,
            velocityX = vx,
            velocityY = vy,
            gravity = if (fromCenter) 640f else 720f + h3 * 240f,
            sizeDp = 6.5f + (i % 4) * 2.2f,
            spinSpeed = (if (i % 2 == 0) 1f else -1f) * (220f + h2 * 360f),
            swayAmp = 14f + h1 * 24f,
            swayPhase = h3 * 6.28f,
            color = palette[i % palette.size],
            shape = shapes[i % shapes.size]
        )
    }
}

@Preview(
    name = "Zootopia Victory - Pad Landscape",
    widthDp = 1280,
    heightDp = 800,
    showBackground = true
)
@Composable
private fun ZootopiaVictoryCelebrationLandscapePreview() {
    LemonLiteracyTheme {
        ZootopiaVictoryCelebrationOverlay(
            childName = "乐乐",
            snapshot = sampleZootopiaVictorySnapshot(),
            onGoHome = {},
            onStayHere = {},
            enableSoundByDefault = false
        )
    }
}

@Preview(
    name = "Zootopia Victory - Compact",
    widthDp = 520,
    heightDp = 820,
    showBackground = true
)
@Composable
private fun ZootopiaVictoryCelebrationCompactPreview() {
    LemonLiteracyTheme {
        ZootopiaVictoryCelebrationOverlay(
            childName = "乐乐",
            snapshot = sampleZootopiaVictorySnapshot(),
            onGoHome = {},
            onStayHere = {},
            enableSoundByDefault = false
        )
    }
}
