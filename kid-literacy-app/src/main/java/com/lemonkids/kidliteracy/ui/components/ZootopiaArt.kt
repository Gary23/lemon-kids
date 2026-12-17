package com.lemonkids.kidliteracy.ui.components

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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lemonkids.kidliteracy.R
import com.lemonkids.kidliteracy.ui.theme.Ink
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 电影还原 ZPD 黄金警徽：三尖扇贝顶 + 上腰内收 + 下腹圆鼓 + 全金浮雕质感 + 中央深蓝圆章立体五角金星。
 * 点亮时触发旋转弹跳放大与金色扩散光环动画。
 */
@Composable
internal fun ZpdPoliceBadgeIcon(
    lit: Boolean,
    justLit: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp
) {
    val popScale = remember { Animatable(1f) }
    val popRotate = remember { Animatable(0f) }
    val ringProgress = remember { Animatable(0f) }

    LaunchedEffect(justLit, lit) {
        if (justLit && lit) {
            launch {
                popScale.snapTo(0.38f)
                popScale.animateTo(1.52f, tween(210, easing = FastOutSlowInEasing))
                popScale.animateTo(1.06f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
            }
            launch {
                popRotate.snapTo(-34f)
                popRotate.animateTo(12f, tween(210, easing = FastOutSlowInEasing))
                popRotate.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
            }
            launch {
                ringProgress.snapTo(0f)
                ringProgress.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
            }
        } else {
            popScale.snapTo(if (lit) 1.04f else 0.96f)
            popRotate.snapTo(0f)
            ringProgress.snapTo(0f)
        }
    }

    Box(
        modifier = modifier.size(width = size, height = size * 1.125f),
        contentAlignment = Alignment.Center
    ) {
        if (ringProgress.value > 0f && ringProgress.value < 1f) {
            Canvas(modifier = Modifier.size(size * 1.6f)) {
                val p = ringProgress.value
                drawCircle(
                    color = Color(0xFFFFBD1B).copy(alpha = (1f - p) * 0.85f),
                    radius = (this.size.minDimension * 0.25f) + (this.size.minDimension * 0.25f * p),
                    style = Stroke(width = 3.dp.toPx() * (1f - p * 0.5f))
                )
            }
        }
        Canvas(
            modifier = Modifier
                .size(width = size, height = size * 1.125f)
                .graphicsLayer {
                    scaleX = popScale.value
                    scaleY = popScale.value
                    rotationZ = popRotate.value
                    alpha = if (lit) 1f else 0.36f
                }
        ) {
            val w = this.size.width
            val h = this.size.height
            fun x(v: Float) = w * (v / 64f)
            fun y(v: Float) = h * (v / 72f)

            val outerPath = Path().apply {
                moveTo(x(32f), y(3f))
                cubicTo(x(37f), y(9f), x(45f), y(10f), x(53f), y(7f))
                cubicTo(x(51f), y(15f), x(49f), y(21f), x(51f), y(27f))
                cubicTo(x(55f), y(37f), x(56f), y(48f), x(48f), y(58f))
                cubicTo(x(43f), y(64f), x(36f), y(66f), x(32f), y(69f))
                cubicTo(x(28f), y(66f), x(21f), y(64f), x(16f), y(58f))
                cubicTo(x(8f), y(48f), x(9f), y(37f), x(13f), y(27f))
                cubicTo(x(15f), y(21f), x(13f), y(15f), x(11f), y(7f))
                cubicTo(x(19f), y(10f), x(27f), y(9f), x(32f), y(3f))
                close()
            }
            val outerBrush = if (lit) {
                Brush.linearGradient(
                    colors = listOf(Color(0xFFFFF7BE), Color(0xFFFFD447), Color(0xFFE59A12), Color(0xFFA86200)),
                    start = Offset(x(8f), y(4f)),
                    end = Offset(x(56f), y(68f))
                )
            } else {
                Brush.linearGradient(listOf(Color(0xFFE1E8F0), Color(0xFFB5C4D6)))
            }
            drawPath(outerPath, brush = outerBrush)
            drawPath(
                outerPath,
                color = if (lit) Color(0xFF7A4400) else Color(0xFF7C8FA6),
                style = Stroke(width = w * 0.032f, join = StrokeJoin.Round)
            )

            val innerPath = Path().apply {
                moveTo(x(32f), y(7.5f))
                cubicTo(x(36.5f), y(12.2f), x(43.2f), y(13f), x(49f), y(11f))
                cubicTo(x(47.3f), y(17.5f), x(46f), y(22.5f), x(47.6f), y(28f))
                cubicTo(x(51f), y(36.5f), x(51.8f), y(46.2f), x(45.2f), y(54.8f))
                cubicTo(x(41f), y(60f), x(35.5f), y(62f), x(32f), y(64.5f))
                cubicTo(x(28.5f), y(62f), x(23f), y(60f), x(18.8f), y(54.8f))
                cubicTo(x(12.2f), y(46.2f), x(13f), y(36.5f), x(16.4f), y(28f))
                cubicTo(x(18f), y(22.5f), x(16.7f), y(17.5f), x(15f), y(11f))
                cubicTo(x(20.8f), y(13f), x(27.5f), y(12.2f), x(32f), y(7.5f))
                close()
            }
            val innerBrush = if (lit) {
                Brush.linearGradient(listOf(Color(0xFFFFF2A6), Color(0xFFF6B926), Color(0xFFC67B08)))
            } else {
                Brush.linearGradient(listOf(Color(0xFFEEF3F8), Color(0xFFC9D5E4)))
            }
            drawPath(innerPath, brush = innerBrush)
            drawPath(
                innerPath,
                color = if (lit) Color(0xFFFFF6C2) else Color.White,
                style = Stroke(width = w * 0.018f)
            )

            // 上方弧形饰条
            val topRibbon = Path().apply {
                moveTo(x(20f), y(20.5f))
                quadraticBezierTo(x(32f), y(16.2f), x(44f), y(20.5f))
            }
            drawPath(
                topRibbon,
                color = if (lit) Color(0xFF8C4E00) else Color(0xFF8A9BB0),
                style = Stroke(width = w * 0.036f, cap = StrokeCap.Round)
            )

            // 中央深蓝圆形徽章底盘
            val sealCenter = Offset(x(32f), y(39f))
            val sealRadius = x(14.5f)
            drawCircle(
                brush = if (lit) {
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF2B5292), Color(0xFF0E1E3C)),
                        center = Offset(x(29f), y(36f)),
                        radius = sealRadius * 1.2f
                    )
                } else {
                    Brush.radialGradient(listOf(Color(0xFF98A9BE), Color(0xFF75879E)))
                },
                radius = sealRadius,
                center = sealCenter
            )
            drawCircle(
                color = if (lit) Color(0xFFFFF3B0) else Color(0xFFE5ECF4),
                radius = sealRadius,
                center = sealCenter,
                style = Stroke(width = w * 0.03f)
            )

            // 中央立体五角金星
            val starPath = Path()
            val outerR = x(11.4f)
            val innerR = x(5.0f)
            for (i in 0 until 10) {
                val r = if (i % 2 == 0) outerR else innerR
                val angle = (-90.0 + i * 36.0) * PI / 180.0
                val sx = sealCenter.x + (r * cos(angle)).toFloat()
                val sy = sealCenter.y + (r * sin(angle)).toFloat()
                if (i == 0) starPath.moveTo(sx, sy) else starPath.lineTo(sx, sy)
            }
            starPath.close()
            drawPath(
                starPath,
                brush = if (lit) {
                    Brush.linearGradient(listOf(Color(0xFFFFFBE0), Color(0xFFFFD84D), Color(0xFFC77B06)))
                } else {
                    Brush.linearGradient(listOf(Color(0xFFF3F6FA), Color(0xFFD5DFEC)))
                }
            )
            drawPath(
                starPath,
                color = if (lit) Color(0xFF8A4D00) else Color(0xFF8D9EB3),
                style = Stroke(width = w * 0.014f, join = StrokeJoin.Round)
            )

            // 下方荣誉飘带弧线
            val bottomRibbon = Path().apply {
                moveTo(x(19f), y(54.5f))
                quadraticBezierTo(x(32f), y(61.5f), x(45f), y(54.5f))
            }
            drawPath(
                bottomRibbon,
                color = if (lit) Color(0xFF8C4E00) else Color(0xFF8A9BB0),
                style = Stroke(width = w * 0.036f, cap = StrokeCap.Round)
            )
        }
    }
}

/**
 * 右上角 ZPD 黄金警徽胶囊条（单行不换行）。
 */
@Composable
internal fun ZpdBadgeRail(
    correctReadings: Int,
    requiredReadings: Int,
    animatedBadgeIndex: Int,
    modifier: Modifier = Modifier
) {
    val count = requiredReadings.coerceAtLeast(1)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = Color.White.copy(alpha = 0.86f),
        border = BorderStroke(1.8.dp, Color(0xFFFFE08A)),
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(count) { idx ->
                ZpdPoliceBadgeIcon(
                    lit = idx < correctReadings,
                    justLit = idx == animatedBadgeIndex,
                    size = 28.dp
                )
            }
        }
    }
}

/**
 * 电影还原：朱迪的胡萝卜录音笔（绿叶笔帽 + 橘红纹理笔身 + 红/绿录放双键 + 收音孔 + 银色金属笔尖）。
 */
@Composable
internal fun CarrotRecorderPenIcon(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    lightBody: Boolean = false
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        fun x(v: Float) = w * (v / 64f)
        fun y(v: Float) = h * (v / 64f)

        rotate(degrees = 34f, pivot = Offset(w / 2f, h / 2f)) {
            val leafBrush = Brush.linearGradient(listOf(Color(0xFF6FE364), Color(0xFF1E9B3B)))
            val leafStroke = Color(0xFF16702B)

            // 三片饱满绿叶
            val leaf1 = Path().apply {
                moveTo(x(32f), y(15f))
                cubicTo(x(25f), y(11f), x(22f), y(4f), x(27f), y(3f))
                cubicTo(x(30f), y(2.5f), x(32f), y(7f), x(32f), y(12f))
                close()
            }
            val leaf2 = Path().apply {
                moveTo(x(32f), y(15f))
                cubicTo(x(30f), y(8f), x(33f), y(1f), x(37f), y(2f))
                cubicTo(x(41f), y(3f), x(38f), y(10f), x(33f), y(15f))
                close()
            }
            val leaf3 = Path().apply {
                moveTo(x(33f), y(16f))
                cubicTo(x(38f), y(11f), x(44f), y(10f), x(44f), y(14f))
                cubicTo(x(44f), y(17f), x(38f), y(18f), x(33f), y(17f))
                close()
            }
            listOf(leaf1, leaf2, leaf3).forEach { leaf ->
                drawPath(leaf, brush = leafBrush)
                drawPath(leaf, color = leafStroke, style = Stroke(width = w * 0.02f))
            }

            // 绿叶托底座
            drawOval(
                color = Color(0xFF2BB84B),
                topLeft = Offset(x(23.5f), y(13.6f)),
                size = Size(x(17f), y(6.8f))
            )

            // 饱满锥形橘红胡萝卜笔身
            val bodyPath = Path().apply {
                moveTo(x(22.5f), y(18.5f))
                cubicTo(x(21.5f), y(29f), x(24.5f), y(43f), x(29.2f), y(53.5f))
                cubicTo(x(30.4f), y(55.6f), x(33.6f), y(55.6f), x(34.8f), y(53.5f))
                cubicTo(x(39.5f), y(43f), x(42.5f), y(29f), x(41.5f), y(18.5f))
                cubicTo(x(38f), y(16.8f), x(26f), y(16.8f), x(22.5f), y(18.5f))
                close()
            }
            val bodyBrush = if (lightBody) {
                Brush.linearGradient(listOf(Color(0xFFFFF4CC), Color(0xFFFFD37A)))
            } else {
                Brush.linearGradient(listOf(Color(0xFFFFB347), Color(0xFFFF781F), Color(0xFFD94E07)))
            }
            drawPath(bodyPath, brush = bodyBrush)
            drawPath(
                bodyPath,
                color = Color(0xFF9C3604),
                style = Stroke(width = w * 0.024f, join = StrokeJoin.Round)
            )

            // 左侧高光与纹理
            val hi = Path().apply {
                moveTo(x(26f), y(21f))
                cubicTo(x(25.8f), y(30f), x(27.6f), y(40f), x(30.2f), y(49f))
            }
            drawPath(hi, color = Color(0x85FFF4D6), style = Stroke(width = w * 0.032f, cap = StrokeCap.Round))

            // 红色录音键 + 绿色播放键
            drawRoundRect(
                color = Color(0xFFEF233C),
                topLeft = Offset(x(33.5f), y(21.5f)),
                size = Size(x(4.8f), y(6.8f)),
                cornerRadius = CornerRadius(x(2.4f), y(2.4f))
            )
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(x(33.5f), y(21.5f)),
                size = Size(x(4.8f), y(6.8f)),
                cornerRadius = CornerRadius(x(2.4f), y(2.4f)),
                style = Stroke(width = w * 0.015f)
            )
            drawRoundRect(
                color = Color(0xFF2EC44D),
                topLeft = Offset(x(33.2f), y(30f)),
                size = Size(x(4.4f), y(5.6f)),
                cornerRadius = CornerRadius(x(2.2f), y(2.2f))
            )
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(x(33.2f), y(30f)),
                size = Size(x(4.4f), y(5.6f)),
                cornerRadius = CornerRadius(x(2.2f), y(2.2f)),
                style = Stroke(width = w * 0.015f)
            )

            // 收音孔
            drawCircle(Color(0xFF7A2600), radius = x(1.05f), center = Offset(x(29.5f), y(31f)))
            drawCircle(Color(0xFF7A2600), radius = x(1.05f), center = Offset(x(29.5f), y(34f)))
            drawCircle(Color(0xFF7A2600), radius = x(1.05f), center = Offset(x(31.8f), y(32.5f)))

            // 银色金属圆珠笔尖
            val tip = Path().apply {
                moveTo(x(29.4f), y(53.8f))
                lineTo(x(32f), y(61f))
                lineTo(x(34.6f), y(53.8f))
                close()
            }
            drawPath(tip, color = Color(0xFFDCE4EE))
            drawPath(tip, color = Color(0xFF64748B), style = Stroke(width = w * 0.018f, join = StrokeJoin.Round))
            drawCircle(Color(0xFF1E293B), radius = x(1.1f), center = Offset(x(32f), y(60.4f)))
        }
    }
}

/**
 * 极淡动物城爪印背景装饰。
 */
@Composable
internal fun ZootopiaPawWatermark(
    modifier: Modifier = Modifier,
    tint: Color = Color(0xFF1E7BF2).copy(alpha = 0.06f)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        drawOval(tint, topLeft = Offset(w * 0.27f, h * 0.45f), size = Size(w * 0.46f, h * 0.37f))
        drawCircle(tint, radius = w * 0.095f, center = Offset(w * 0.25f, h * 0.38f))
        drawCircle(tint, radius = w * 0.095f, center = Offset(w * 0.42f, h * 0.26f))
        drawCircle(tint, radius = w * 0.095f, center = Offset(w * 0.60f, h * 0.26f))
        drawCircle(tint, radius = w * 0.095f, center = Offset(w * 0.75f, h * 0.40f))
    }
}

/**
 * 疯狂动物城主题流动活力能量条：蓝 → 金 → 橙平滑往复滑过轨道，替代原生系统转圈。
 */
@Composable
internal fun ZootopiaEnergyProgressBar(
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "zootopia-energy-bar")
    val progress by transition.animateFloat(
        initialValue = -0.44f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1550, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "energy-slide"
    )
    Canvas(
        modifier = modifier
            .height(9.dp)
            .clip(CircleShape)
    ) {
        val trackRadius = size.height / 2f
        drawRoundRect(
            color = Color(0x282E9DFF),
            cornerRadius = CornerRadius(trackRadius, trackRadius)
        )
        drawRoundRect(
            color = Color(0x382E9DFF),
            cornerRadius = CornerRadius(trackRadius, trackRadius),
            style = Stroke(width = 1.dp.toPx())
        )
        val barWidth = size.width * 0.44f
        val left = size.width * progress
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color(0xFF2E9DFF), Color(0xFFFFD447), Color(0xFFFF8A1F)),
                startX = left,
                endX = left + barWidth
            ),
            topLeft = Offset(left, 0f),
            size = Size(barWidth, size.height),
            cornerRadius = CornerRadius(trackRadius, trackRadius)
        )
    }
}

@Composable
private fun ZootopiaDuoFloatingAvatar(
    stageSize: Dp,
    imageHeight: Dp
) {
    val transition = rememberInfiniteTransition(label = "zootopia-loading-duo")
    val floatY by transition.animateFloat(
        initialValue = 0f,
        targetValue = -7f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "duo-float-y"
    )
    val haloScale by transition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "halo-pulse"
    )
    val ringAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 14000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring-spin"
    )

    Box(
        modifier = Modifier.size(stageSize),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(stageSize)) {
            val haloRadius = (size.minDimension * 0.46f) * haloScale
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0x84FFE08A),
                        Color(0x2E2E9DFF),
                        Color.Transparent
                    ),
                    center = center,
                    radius = haloRadius
                ),
                radius = haloRadius,
                center = center
            )
            rotate(degrees = ringAngle, pivot = center) {
                drawCircle(
                    color = Color(0x522E9DFF),
                    radius = size.minDimension * 0.42f,
                    style = Stroke(
                        width = 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
                    )
                )
            }
        }
        Image(
            painter = painterResource(R.drawable.zootopia_duo_cutout),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .height(imageHeight)
                .graphicsLayer { translationY = floatY.dp.toPx() }
        )
    }
}

@Composable
private fun ZpdStatusTag(text: String, scale: Float) {
    Surface(
        shape = CircleShape,
        color = Color(0xFFFFE58A),
        border = BorderStroke(1.2.dp, Color(0xFFEEB626)),
        shadowElevation = 0.dp
    ) {
        Text(
            text = text,
            color = Color(0xFF15408C),
            fontSize = (12.sp * scale),
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 12.dp * scale, vertical = 4.dp * scale)
        )
    }
}

/**
 * 全屏遮罩与启动准备页使用的疯狂动物城居中加载卡（半透明 Surface 显式关闭硬件阴影避免脏边）。
 */
@Composable
internal fun ZootopiaLoadingCard(
    badgeText: String = "★ ZPD 汉字特快派送中",
    title: String = "朱迪和尼克正在送来新汉字…",
    subtitle: String = "小警官请稍等，马上就能出发认字啦 ✨",
    modifier: Modifier = Modifier
) {
    val scale = LocalGardenLayoutScale.current
    Surface(
        modifier = modifier
            .widthIn(max = 440.dp * scale)
            .fillMaxWidth(0.90f),
        shape = RoundedCornerShape(28.dp),
        color = Color(0xEBFFFEF8),
        border = BorderStroke(2.5.dp, Color(0xFFFFE08A)),
        shadowElevation = 0.dp
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            ZootopiaPawWatermark(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 6.dp)
                    .size(88.dp * scale),
                tint = Color(0xFF1E7BF2).copy(alpha = 0.08f)
            )
            ZootopiaPawWatermark(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(bottom = 6.dp, start = 6.dp)
                    .size(76.dp * scale)
                    .graphicsLayer { rotationZ = -22f },
                tint = Color(0xFFFFB81C).copy(alpha = 0.08f)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 26.dp * scale, vertical = 22.dp * scale),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ZpdStatusTag(badgeText, scale)
                Spacer(Modifier.height(10.dp * scale))
                ZootopiaDuoFloatingAvatar(
                    stageSize = 128.dp * scale,
                    imageHeight = 116.dp * scale
                )
                Spacer(Modifier.height(8.dp * scale))
                Text(
                    text = title,
                    color = Ink,
                    fontSize = 21.sp * scale,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp * scale))
                Text(
                    text = subtitle,
                    color = Color(0xFF4A638A),
                    fontSize = 13.5.sp * scale,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp * scale))
                ZootopiaEnergyProgressBar(
                    modifier = Modifier.width(236.dp * scale)
                )
            }
        }
    }
}

/**
 * 子页列表/网格内嵌加载卡：宽屏横向布局，窄窗自动切为竖向居中布局。
 */
@Composable
internal fun ZootopiaInlineLoadingCard(
    badgeText: String = "★ ZPD 档案读取中",
    title: String = "朱迪和尼克正在送来新汉字…",
    subtitle: String = "正在同步最新汉字列表，请稍等一下哦",
    modifier: Modifier = Modifier
) {
    val scale = LocalGardenLayoutScale.current
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp * scale),
        contentAlignment = Alignment.Center
    ) {
        val compact = maxWidth < 440.dp
        Surface(
            modifier = Modifier
                .widthIn(max = 500.dp * scale)
                .fillMaxWidth(if (compact) 0.94f else 0.88f),
            shape = RoundedCornerShape(24.dp),
            color = Color(0xC8FFFFFF),
            border = BorderStroke(2.dp, Color.White.copy(alpha = 0.94f)),
            shadowElevation = 0.dp
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                ZootopiaPawWatermark(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 8.dp)
                        .size(72.dp * scale),
                    tint = Color(0xFF1E7BF2).copy(alpha = 0.07f)
                )
                if (compact) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp * scale, vertical = 20.dp * scale),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        ZpdStatusTag(badgeText, scale)
                        Spacer(Modifier.height(8.dp * scale))
                        ZootopiaDuoFloatingAvatar(stageSize = 104.dp * scale, imageHeight = 94.dp * scale)
                        Spacer(Modifier.height(8.dp * scale))
                        Text(title, color = Ink, fontSize = 18.sp * scale, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(4.dp * scale))
                        Text(subtitle, color = Color(0xFF4A638A), fontSize = 13.sp * scale, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(12.dp * scale))
                        ZootopiaEnergyProgressBar(modifier = Modifier.width(200.dp * scale))
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp * scale, vertical = 18.dp * scale),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp * scale)
                    ) {
                        ZootopiaDuoFloatingAvatar(stageSize = 104.dp * scale, imageHeight = 94.dp * scale)
                        Column(modifier = Modifier.weight(1f)) {
                            ZpdStatusTag(badgeText, scale)
                            Spacer(Modifier.height(6.dp * scale))
                            Text(title, color = Ink, fontSize = 19.sp * scale, fontWeight = FontWeight.ExtraBold)
                            Spacer(Modifier.height(4.dp * scale))
                            Text(subtitle, color = Color(0xFF4A638A), fontSize = 13.sp * scale, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(12.dp * scale))
                            ZootopiaEnergyProgressBar(modifier = Modifier.fillMaxWidth(0.92f))
                        }
                    }
                }
            }
        }
    }
}
