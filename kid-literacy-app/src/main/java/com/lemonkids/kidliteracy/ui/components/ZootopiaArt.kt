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
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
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
 * 高精还原正版 ZPD 黄金警徽：双峰盾牌外框 + 点阵凹纹底盘 + 顶部 OFFICER 卷带 + TRUST / INTEGRITY · BRAVERY 铭文环 + 皇家蓝 10 棱面立体金星 + 底部 POLICE 卷带。
 * 点亮时触发旋转弹跳放大与金色扩散光环动画，未点亮时呈现银灰低饱和金属态。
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
                popScale.snapTo(0.42f)
                popScale.animateTo(1.42f, tween(210, easing = FastOutSlowInEasing))
                popScale.animateTo(1.04f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
            }
            launch {
                popRotate.snapTo(-28f)
                popRotate.animateTo(10f, tween(210, easing = FastOutSlowInEasing))
                popRotate.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium))
            }
            launch {
                ringProgress.snapTo(0f)
                ringProgress.animateTo(1f, tween(680, easing = FastOutSlowInEasing))
            }
        } else {
            popScale.snapTo(if (lit) 1.02f else 0.95f)
            popRotate.snapTo(0f)
            ringProgress.snapTo(0f)
        }
    }

    val badgeHeight = size * 1.075f
    Box(
        modifier = modifier.size(width = size, height = badgeHeight),
        contentAlignment = Alignment.Center
    ) {
        if (ringProgress.value > 0f && ringProgress.value < 1f) {
            Canvas(modifier = Modifier.size(size * 1.56f)) {
                val p = ringProgress.value
                drawCircle(
                    color = Color(0xFFFFBD1B).copy(alpha = (1f - p) * 0.88f),
                    radius = (this.size.minDimension * 0.25f) + (this.size.minDimension * 0.25f * p),
                    style = Stroke(width = 3.2.dp.toPx() * (1f - p * 0.5f))
                )
            }
        }
        Canvas(
            modifier = Modifier
                .size(width = size, height = badgeHeight)
                .graphicsLayer {
                    scaleX = popScale.value
                    scaleY = popScale.value
                    rotationZ = popRotate.value
                    alpha = if (lit) 1f else 0.44f
                }
        ) {
            val w = this.size.width
            val h = this.size.height
            fun x(v: Float) = w * (v / 400f)
            fun y(v: Float) = h * (v / 430f)

            val rimStrokeDark = if (lit) Color(0xFF6C3E00) else Color(0xFF707E91)
            val bevelHighlight = if (lit) Color(0xFFFFF8CA) else Color(0xFFF6F9FC)
            val engravingColor = if (lit) Color(0xFF261B06) else Color(0xFF566374)

            val outerPath = Path().apply {
                moveTo(x(200f), y(44f))
                cubicTo(x(232f), y(45f), x(262f), y(27f), x(288f), y(26f))
                cubicTo(x(312f), y(26f), x(336f), y(58f), x(358f), y(94f))
                cubicTo(x(338f), y(118f), x(326f), y(142f), x(332f), y(174f))
                cubicTo(x(344f), y(218f), x(368f), y(258f), x(364f), y(300f))
                cubicTo(x(358f), y(356f), x(286f), y(382f), x(200f), y(408f))
                cubicTo(x(114f), y(382f), x(42f), y(356f), x(36f), y(300f))
                cubicTo(x(32f), y(258f), x(56f), y(218f), x(68f), y(174f))
                cubicTo(x(74f), y(142f), x(62f), y(118f), x(42f), y(94f))
                cubicTo(x(64f), y(58f), x(88f), y(26f), x(112f), y(26f))
                cubicTo(x(138f), y(27f), x(168f), y(45f), x(200f), y(44f))
                close()
            }

            val innerPath = Path().apply {
                moveTo(x(200f), y(66f))
                cubicTo(x(228f), y(67f), x(254f), y(51f), x(280f), y(50f))
                cubicTo(x(299f), y(50f), x(315f), y(71f), x(332f), y(97f))
                cubicTo(x(314f), y(120f), x(304f), y(144f), x(310f), y(178f))
                cubicTo(x(322f), y(218f), x(343f), y(256f), x(339f), y(294f))
                cubicTo(x(334f), y(340f), x(272f), y(361f), x(200f), y(385f))
                cubicTo(x(128f), y(361f), x(66f), y(340f), x(61f), y(294f))
                cubicTo(x(57f), y(256f), x(78f), y(218f), x(90f), y(178f))
                cubicTo(x(96f), y(144f), x(86f), y(120f), x(68f), y(97f))
                cubicTo(x(85f), y(71f), x(101f), y(50f), x(120f), y(50f))
                cubicTo(x(146f), y(51f), x(172f), y(67f), x(200f), y(66f))
                close()
            }

            val rimBrush = if (lit) {
                Brush.linearGradient(
                    colors = listOf(Color(0xFFFFF5B0), Color(0xFFF6C846), Color(0xFFC88710), Color(0xFFFCE072), Color(0xFF8A5202)),
                    start = Offset(x(56f), y(26f)),
                    end = Offset(x(344f), y(404f))
                )
            } else {
                Brush.linearGradient(listOf(Color(0xFFE7EDF4), Color(0xFFC7D2DF), Color(0xFF9AA8BA)))
            }
            drawPath(outerPath, brush = rimBrush)
            drawPath(outerPath, color = rimStrokeDark, style = Stroke(width = x(5.5f), join = StrokeJoin.Round))

            val fieldBrush = if (lit) {
                Brush.radialGradient(
                    colors = listOf(Color(0xFFF9D562), Color(0xFFD49A24), Color(0xFF9A6408)),
                    center = Offset(x(176f), y(164f)),
                    radius = x(235f)
                )
            } else {
                Brush.radialGradient(
                    colors = listOf(Color(0xFFDEE5EE), Color(0xFFBCC7D6), Color(0xFF9CA8B8)),
                    center = Offset(x(176f), y(164f)),
                    radius = x(235f)
                )
            }
            drawPath(innerPath, brush = fieldBrush)

            // 内部点阵金属凸纹（跳过中心圆章遮盖区以保持轻快渲染）
            clipPath(innerPath) {
                val dotHighlight = if (lit) Color(0xFFFFEC9E).copy(alpha = 0.84f) else Color.White.copy(alpha = 0.72f)
                val dotShadow = if (lit) Color(0xFF7D4C03).copy(alpha = 0.52f) else Color(0xFF788699).copy(alpha = 0.45f)
                val dotR = x(2.4f)
                var rowIdx = 0
                var gy = 54f
                while (gy <= 378f) {
                    var gx = if (rowIdx % 2 == 0) 62f else 71f
                    while (gx <= 338f) {
                        val dxCenter = gx - 200f
                        val dyCenter = gy - 216f
                        if (dxCenter * dxCenter + dyCenter * dyCenter > 108f * 108f) {
                            drawCircle(dotShadow, radius = dotR * 1.15f, center = Offset(x(gx + 1.1f), y(gy + 1.1f)))
                            drawCircle(dotHighlight, radius = dotR, center = Offset(x(gx), y(gy)))
                        }
                        gx += 18f
                    }
                    rowIdx++
                    gy += 15f
                }
            }
            drawPath(innerPath, color = rimStrokeDark, style = Stroke(width = x(3.2f), join = StrokeJoin.Round))

            // 3. 中央同心圆徽章环
            val sealCenter = Offset(x(200f), y(216f))
            val ringOuterR = x(113f)
            drawCircle(
                brush = if (lit) {
                    Brush.linearGradient(
                        colors = listOf(Color(0xFFFFF3A8), Color(0xFFE7B336), Color(0xFFB0740D)),
                        start = Offset(x(120f), y(120f)),
                        end = Offset(x(280f), y(312f))
                    )
                } else {
                    Brush.linearGradient(listOf(Color(0xFFEDF2F7), Color(0xFFC4CFDC)))
                },
                radius = ringOuterR,
                center = sealCenter
            )
            drawCircle(color = rimStrokeDark, radius = ringOuterR, center = sealCenter, style = Stroke(width = x(3.4f)))
            drawCircle(color = bevelHighlight.copy(alpha = 0.65f), radius = x(108.5f), center = sealCenter, style = Stroke(width = x(1.8f)))
            drawCircle(color = rimStrokeDark, radius = x(71f), center = sealCenter, style = Stroke(width = x(2.8f)))

            // 底部中央分隔铆钉圆点
            drawCircle(
                color = if (lit) Color(0xFFE3AB2C) else Color(0xFFC7D2DF),
                radius = x(4.6f),
                center = Offset(x(200f), y(306f))
            )
            drawCircle(
                color = rimStrokeDark,
                radius = x(4.6f),
                center = Offset(x(200f), y(306f)),
                style = Stroke(width = x(1.5f))
            )

            // 4. 中心深皇家蓝圆形珐琅底盘 + 10 棱面立体金星
            drawCircle(brush = rimBrush, radius = x(66f), center = sealCenter)
            drawCircle(
                brush = if (lit) {
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF295ED8), Color(0xFF133DA6), Color(0xFF071B54)),
                        center = Offset(x(184f), y(198f)),
                        radius = x(74f)
                    )
                } else {
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF93A3B7), Color(0xFF6F8096)),
                        center = Offset(x(184f), y(198f)),
                        radius = x(74f)
                    )
                },
                radius = x(61f),
                center = sealCenter
            )
            drawArc(
                color = Color.White.copy(alpha = 0.28f),
                startAngle = 215f,
                sweepAngle = 105f,
                useCenter = false,
                topLeft = Offset(x(146f), y(162f)),
                size = Size(x(108f), y(108f)),
                style = Stroke(width = x(3.6f), cap = StrokeCap.Round)
            )

            val starVertices = Array(10) { i ->
                val r = if (i % 2 == 0) x(54f) else x(21.5f)
                val angle = (-90.0 + i * 36.0) * PI / 180.0
                Offset(
                    sealCenter.x + (r * cos(angle)).toFloat(),
                    sealCenter.y + (r * sin(angle)).toFloat()
                )
            }
            val facetLightBrush = if (lit) {
                Brush.linearGradient(listOf(Color(0xFFFFFBE0), Color(0xFFF4C438)))
            } else {
                Brush.linearGradient(listOf(Color(0xFFF7FAFC), Color(0xFFDCE4EE)))
            }
            val facetDarkBrush = if (lit) {
                Brush.linearGradient(listOf(Color(0xFFCA8C15), Color(0xFF865103)))
            } else {
                Brush.linearGradient(listOf(Color(0xFFB7C3D2), Color(0xFF8D9CB0)))
            }
            for (i in 0 until 10) {
                val facet = Path().apply {
                    moveTo(sealCenter.x, sealCenter.y)
                    lineTo(starVertices[i].x, starVertices[i].y)
                    lineTo(starVertices[(i + 1) % 10].x, starVertices[(i + 1) % 10].y)
                    close()
                }
                drawPath(facet, brush = if (i % 2 == 0) facetLightBrush else facetDarkBrush)
            }
            val starOutline = Path().apply {
                starVertices.forEachIndexed { idx, pt ->
                    if (idx == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
                }
                close()
            }
            drawPath(starOutline, color = rimStrokeDark, style = Stroke(width = x(1.8f), join = StrokeJoin.Round))

            // 5. 顶部 OFFICER 弧形金带
            val officerFoldColor = if (lit) Color(0xFF8B5505) else Color(0xFF7B899C)
            val officerLeftFold = Path().apply {
                moveTo(x(103f), y(86f))
                lineTo(x(116f), y(122f))
                lineTo(x(94f), y(110f))
                close()
            }
            val officerRightFold = Path().apply {
                moveTo(x(297f), y(86f))
                lineTo(x(284f), y(122f))
                lineTo(x(306f), y(110f))
                close()
            }
            drawPath(officerLeftFold, color = officerFoldColor)
            drawPath(officerRightFold, color = officerFoldColor)
            val officerRibbon = Path().apply {
                moveTo(x(102f), y(86f))
                quadraticBezierTo(x(200f), y(48f), x(298f), y(86f))
                lineTo(x(282f), y(122f))
                quadraticBezierTo(x(200f), y(88f), x(118f), y(122f))
                close()
            }
            val ribbonBrush = if (lit) {
                Brush.linearGradient(
                    colors = listOf(Color(0xFFD79B21), Color(0xFFFFF19F), Color(0xFFF4C744), Color(0xFFA16707)),
                    start = Offset(x(80f), y(80f)),
                    end = Offset(x(320f), y(140f))
                )
            } else {
                Brush.linearGradient(listOf(Color(0xFFD6E0EB), Color(0xFFF3F7FB), Color(0xFFB5C2D1)))
            }
            drawPath(officerRibbon, brush = ribbonBrush)
            drawPath(officerRibbon, color = rimStrokeDark, style = Stroke(width = x(2.8f), join = StrokeJoin.Round))

            // 6. 底部 POLICE 弧形卷带
            val policeLeftFold = Path().apply {
                moveTo(x(76f), y(312f))
                lineTo(x(96f), y(300f))
                lineTo(x(106f), y(322f))
                close()
            }
            val policeRightFold = Path().apply {
                moveTo(x(324f), y(312f))
                lineTo(x(304f), y(300f))
                lineTo(x(294f), y(322f))
                close()
            }
            drawPath(policeLeftFold, color = officerFoldColor)
            drawPath(policeRightFold, color = officerFoldColor)
            val policeRibbon = Path().apply {
                moveTo(x(76f), y(312f))
                quadraticBezierTo(x(200f), y(350f), x(324f), y(312f))
                lineTo(x(304f), y(366f))
                quadraticBezierTo(x(200f), y(403f), x(96f), y(366f))
                close()
            }
            drawPath(policeRibbon, brush = ribbonBrush)
            drawPath(policeRibbon, color = rimStrokeDark, style = Stroke(width = x(3f), join = StrokeJoin.Round))

            // 7. 沿弧形路径绘制高精铭文：OFFICER / TRUST / INTEGRITY / BRAVERY / POLICE
            drawIntoCanvas { canvas ->
                val nativeCanvas = canvas.nativeCanvas
                val textPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    textAlign = AndroidPaint.Align.CENTER
                    color = engravingColor.toArgb()
                }

                // TRUST（顶部内弧）
                val trustPath = AndroidPath().apply {
                    addArc(RectF(x(117f), y(133f), x(283f), y(299f)), 216f, 108f)
                }
                textPaint.textSize = x(20f)
                textPaint.letterSpacing = 0.14f
                nativeCanvas.drawTextOnPath("TRUST", trustPath, 0f, -textPaint.textSize * 0.08f, textPaint)

                // INTEGRITY & BRAVERY（下半环对称绕排）
                val ringRect = RectF(x(102f), y(118f), x(298f), y(314f))
                textPaint.textSize = x(17.5f)
                textPaint.letterSpacing = 0.10f
                val integrityPath = AndroidPath().apply { addArc(ringRect, 174f, -72f) }
                nativeCanvas.drawTextOnPath("INTEGRITY", integrityPath, 0f, -textPaint.textSize * 0.04f, textPaint)

                val braveryPath = AndroidPath().apply { addArc(ringRect, 78f, -72f) }
                nativeCanvas.drawTextOnPath("BRAVERY", braveryPath, 0f, -textPaint.textSize * 0.04f, textPaint)

                // OFFICER（顶部金色卷带）
                val officerArc = AndroidPath().apply {
                    moveTo(x(114f), y(104f))
                    quadTo(x(200f), y(68f), x(286f), y(104f))
                }
                textPaint.textSize = x(21.5f)
                textPaint.letterSpacing = 0.16f
                nativeCanvas.drawTextOnPath("OFFICER", officerArc, 0f, textPaint.textSize * 0.34f, textPaint)

                // POLICE（底部蓝色珐琅字）
                val policeArc = AndroidPath().apply {
                    moveTo(x(96f), y(338f))
                    quadTo(x(200f), y(375f), x(304f), y(338f))
                }
                textPaint.color = if (lit) Color(0xFF0F3188).toArgb() else Color(0xFF566374).toArgb()
                textPaint.textSize = x(35f)
                textPaint.letterSpacing = 0.22f
                nativeCanvas.drawTextOnPath("POLICE", policeArc, 0f, textPaint.textSize * 0.34f, textPaint)
            }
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
    modifier: Modifier = Modifier,
    badgeSize: Dp = 46.dp
) {
    val count = requiredReadings.coerceAtLeast(1)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = Color.White.copy(alpha = 0.90f),
        border = BorderStroke(2.2.dp, Color(0xFFFFD45A)),
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(count) { idx ->
                ZpdPoliceBadgeIcon(
                    lit = idx < correctReadings,
                    justLit = idx == animatedBadgeIndex,
                    size = badgeSize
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
