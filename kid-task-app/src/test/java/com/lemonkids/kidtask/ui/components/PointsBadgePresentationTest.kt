package com.lemonkids.kidtask.ui.components

import com.lemonkids.kidtask.feature.profile.growthPointsTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PointsBadgePresentationTest {
    @Test
    fun `loading points keep warm style with loading label`() {
        val presentation = pointsBadgePresentation(points = null, pointsUnavailable = false)
        assertEquals("积分读取中", presentation.label)
        assertFalse(presentation.isNegative)
    }

    @Test
    fun `unavailable points show unavailable label without warning style`() {
        val presentation = pointsBadgePresentation(points = null, pointsUnavailable = true)
        assertEquals("积分暂不可用", presentation.label)
        assertFalse(presentation.isNegative)
    }

    @Test
    fun `zero and positive points are not negative`() {
        assertEquals("0 积分", pointsBadgePresentation(points = 0, pointsUnavailable = false).label)
        assertFalse(pointsBadgePresentation(points = 0, pointsUnavailable = false).isNegative)
        assertEquals("12 积分", pointsBadgePresentation(points = 12, pointsUnavailable = false).label)
        assertFalse(pointsBadgePresentation(points = 12, pointsUnavailable = false).isNegative)
    }

    @Test
    fun `negative points keep value and switch to warning style`() {
        val presentation = pointsBadgePresentation(points = -5, pointsUnavailable = false)
        assertEquals("-5 积分", presentation.label)
        assertTrue(presentation.isNegative)
    }

    @Test
    fun `growth points title reflects negative balance`() {
        assertEquals("点亮星星", growthPointsTitle(realPoints = null))
        assertEquals("点亮星星", growthPointsTitle(realPoints = 0))
        assertEquals("点亮星星", growthPointsTitle(realPoints = 8))
        assertEquals("当前欠星", growthPointsTitle(realPoints = -1))
    }
}
