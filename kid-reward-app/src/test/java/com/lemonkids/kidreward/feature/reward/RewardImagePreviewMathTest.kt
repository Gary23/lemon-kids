package com.lemonkids.kidreward.feature.reward

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class RewardImagePreviewMathTest {
    @Test
    fun doubleTapTogglesBetweenOneAndTwoScale() {
        assertEquals(2f, nextDoubleTapScale(1f), 0.001f)
        assertEquals(2f, nextDoubleTapScale(1.04f), 0.001f)
        assertEquals(1f, nextDoubleTapScale(1.5f), 0.001f)
        assertEquals(1f, nextDoubleTapScale(2f), 0.001f)
    }

    @Test
    fun clampPreviewOffsetResetsAtUnitScaleAndBoundsZoomedPan() {
        val container = IntSize(width = 800, height = 600)
        assertEquals(Offset.Zero, clampPreviewOffset(Offset(120f, -80f), 1f, container))
        assertEquals(Offset.Zero, clampPreviewOffset(Offset(50f, 50f), 2f, IntSize.Zero))

        // At scale 2f, maxX = 800 * (2 - 1) / 2 = 400, maxY = 600 * (2 - 1) / 2 = 300
        assertEquals(
            Offset(400f, -300f),
            clampPreviewOffset(Offset(600f, -500f), 2f, container)
        )
        assertEquals(
            Offset(120f, -90f),
            clampPreviewOffset(Offset(120f, -90f), 2f, container)
        )
    }
}
