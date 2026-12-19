package com.lemonkids.kidtask.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

internal enum class ParticleShape { STAR, RECT, CIRCLE }

internal class FxParticle(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    val gravity: Float,
    val drag: Float,
    val size: Float,
    var rot: Float,
    val vRot: Float,
    val color: Color,
    val shape: ParticleShape,
    var life: Float,
    val decay: Float
)

internal class FxFlyStar(
    val sx: Float,
    val sy: Float,
    val cx: Float,
    val cy: Float,
    val ex: Float,
    val ey: Float,
    val isReverse: Boolean,
    val onArrive: (() -> Unit)?
) {
    var t: Float = 0f
    val speed: Float = 0.038f
    val trail = ArrayDeque<Offset>(10)
}

@Stable
class HomeFxController {
    internal val particles = mutableStateListOf<FxParticle>()
    internal val flyStars = mutableStateListOf<FxFlyStar>()
    var rootOriginInWindow: Offset = Offset.Zero
    var pointsPillCenterInRoot: Offset = Offset.Zero

    fun spawnConfettiBurst(centerInRoot: Offset, count: Int = 18) {
        val colors = listOf(
            Color(0xFFFACC15),
            Color(0xFF22C55E),
            Color(0xFF38BDF8),
            Color(0xFFFB7185),
            Color(0xFFA78BFA),
            Color(0xFFFB923C)
        )
        for (i in 0 until count) {
            val angle = (2.0 * PI * i / count) + (Random.nextFloat() - 0.5f) * 0.45
            val speed = 4.5f + Random.nextFloat() * 7.5f
            particles.add(
                FxParticle(
                    x = centerInRoot.x,
                    y = centerInRoot.y,
                    vx = (cos(angle) * speed).toFloat(),
                    vy = (sin(angle) * speed).toFloat() - 3.8f,
                    gravity = 0.28f,
                    drag = 0.96f,
                    size = 7f + Random.nextFloat() * 6f,
                    rot = Random.nextFloat() * 360f,
                    vRot = (Random.nextFloat() - 0.5f) * 16f,
                    color = colors[i % colors.size],
                    shape = when (i % 3) {
                        0 -> ParticleShape.STAR
                        1 -> ParticleShape.RECT
                        else -> ParticleShape.CIRCLE
                    },
                    life = 1f,
                    decay = 0.018f + Random.nextFloat() * 0.014f
                )
            )
        }
    }

    fun spawnUndoSparkles(centerInRoot: Offset) {
        for (i in 0 until 10) {
            val angle = 2.0 * PI * i / 10
            val speed = 3.0f + Random.nextFloat() * 3.2f
            particles.add(
                FxParticle(
                    x = centerInRoot.x,
                    y = centerInRoot.y,
                    vx = (cos(angle) * speed).toFloat(),
                    vy = (sin(angle) * speed).toFloat(),
                    gravity = 0.04f,
                    drag = 0.92f,
                    size = 6f + Random.nextFloat() * 4f,
                    rot = 0f,
                    vRot = 6f,
                    color = if (i % 2 == 0) Color(0xFF94A3B8) else Color(0xFFFACC15),
                    shape = ParticleShape.CIRCLE,
                    life = 0.9f,
                    decay = 0.032f
                )
            )
        }
    }

    fun spawnFlyStar(startInRoot: Offset, endInRoot: Offset, isReverse: Boolean, onArrive: (() -> Unit)? = null) {
        val ctrlX = (startInRoot.x + endInRoot.x) / 2f + if (isReverse) -90f else 75f
        val ctrlY = minOf(startInRoot.y, endInRoot.y) - 120f
        flyStars.add(
            FxFlyStar(
                sx = startInRoot.x,
                sy = startInRoot.y,
                cx = ctrlX,
                cy = ctrlY,
                ex = endInRoot.x,
                ey = endInRoot.y,
                isReverse = isReverse,
                onArrive = onArrive
            )
        )
    }

    val hasActiveFx: Boolean get() = particles.isNotEmpty() || flyStars.isNotEmpty()
}

@Composable
fun rememberHomeFxController(): HomeFxController = remember { HomeFxController() }

@Composable
fun HomeFxOverlay(
    controller: HomeFxController,
    modifier: Modifier = Modifier
) {
    var frameTick by remember { mutableLongStateOf(0L) }
    val active = controller.hasActiveFx

    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (controller.hasActiveFx) {
            withFrameNanos { nanos ->
                frameTick = nanos
                val pIter = controller.particles.listIterator()
                while (pIter.hasNext()) {
                    val p = pIter.next()
                    p.vx *= p.drag
                    p.vy = p.vy * p.drag + p.gravity
                    p.x += p.vx
                    p.y += p.vy
                    p.rot += p.vRot
                    p.life -= p.decay
                    if (p.life <= 0f) {
                        pIter.remove()
                    }
                }

                val sIter = controller.flyStars.listIterator()
                while (sIter.hasNext()) {
                    val s = sIter.next()
                    s.t += s.speed
                    val u = s.t.coerceIn(0f, 1f)
                    val ease = if (u < 0.5f) 2f * u * u else 1f - (-2f * u + 2f).pow(2) / 2f
                    val inv = 1f - ease
                    val x = inv * inv * s.sx + 2f * inv * ease * s.cx + ease * ease * s.ex
                    val y = inv * inv * s.sy + 2f * inv * ease * s.cy + ease * ease * s.ey
                    if (s.trail.size >= 10) s.trail.removeFirst()
                    s.trail.addLast(Offset(x, y))
                    if (s.t >= 1f) {
                        s.onArrive?.invoke()
                        sIter.remove()
                    }
                }
            }
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                controller.rootOriginInWindow = coords.positionInRoot()
            }
    ) {
        // Read frameTick so Canvas invalidates every animation frame.
        @Suppress("UNUSED_EXPRESSION")
        frameTick

        controller.particles.forEach { p ->
            val alpha = p.life.coerceIn(0f, 1f)
            when (p.shape) {
                ParticleShape.STAR -> drawStar(
                    center = Offset(p.x, p.y),
                    outerR = p.size * 1.25f,
                    innerR = p.size * 0.55f,
                    rotationDeg = p.rot,
                    color = p.color.copy(alpha = alpha)
                )
                ParticleShape.RECT -> rotate(p.rot, pivot = Offset(p.x, p.y)) {
                    drawRect(
                        color = p.color.copy(alpha = alpha),
                        topLeft = Offset(p.x - p.size / 2f, p.y - p.size * 0.3f),
                        size = Size(p.size, p.size * 0.6f)
                    )
                }
                ParticleShape.CIRCLE -> drawCircle(
                    color = p.color.copy(alpha = alpha),
                    radius = p.size * 0.55f,
                    center = Offset(p.x, p.y)
                )
            }
        }

        controller.flyStars.forEach { s ->
            val u = s.t.coerceIn(0f, 1f)
            val ease = if (u < 0.5f) 2f * u * u else 1f - (-2f * u + 2f).pow(2) / 2f
            val trailColor = if (s.isReverse) Color(0xFF94A3B8) else Color(0xFFFACC15)
            s.trail.forEachIndexed { idx, pt ->
                val ratio = (idx + 1f) / s.trail.size
                drawCircle(
                    color = trailColor.copy(alpha = ratio * 0.45f),
                    radius = ratio * 8f,
                    center = pt
                )
            }
            s.trail.lastOrNull()?.let { head ->
                drawStar(
                    center = head,
                    outerR = if (s.isReverse) 12f else 17f,
                    innerR = if (s.isReverse) 6f else 8.5f,
                    rotationDeg = ease * 340f,
                    color = trailColor
                )
            }
        }
    }
}

private fun DrawScope.drawStar(
    center: Offset,
    outerR: Float,
    innerR: Float,
    rotationDeg: Float,
    color: Color
) {
    val path = Path()
    val spikes = 5
    for (i in 0 until spikes * 2) {
        val r = if (i % 2 == 0) outerR else innerR
        val angle = (i * PI / spikes) - PI / 2.0
        val px = center.x + (cos(angle) * r).toFloat()
        val py = center.y + (sin(angle) * r).toFloat()
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    path.close()
    rotate(rotationDeg, pivot = center) {
        drawPath(path = path, color = color)
    }
}
