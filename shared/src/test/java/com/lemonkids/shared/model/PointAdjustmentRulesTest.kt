package com.lemonkids.shared.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PointAdjustmentRulesTest {
    @Test
    fun parsePositiveAmountAcceptsOnlyOneToNinetyNine() {
        assertEquals(1, PointAdjustmentRules.parsePositiveAmount("1"))
        assertEquals(10, PointAdjustmentRules.parsePositiveAmount(" 10 "))
        assertEquals(99, PointAdjustmentRules.parsePositiveAmount("99"))

        assertNull(PointAdjustmentRules.parsePositiveAmount(""))
        assertNull(PointAdjustmentRules.parsePositiveAmount("   "))
        assertNull(PointAdjustmentRules.parsePositiveAmount("0"))
        assertNull(PointAdjustmentRules.parsePositiveAmount("-5"))
        assertNull(PointAdjustmentRules.parsePositiveAmount("100"))
        assertNull(PointAdjustmentRules.parsePositiveAmount("abc"))
        assertNull(PointAdjustmentRules.parsePositiveAmount("1.5"))
    }

    @Test
    fun signedAmountAndProjectedBalanceSupportNegativeBalance() {
        assertEquals(5, PointAdjustmentRules.signedAmount(5, isAddition = true))
        assertEquals(-5, PointAdjustmentRules.signedAmount(5, isAddition = false))
        assertNull(PointAdjustmentRules.signedAmount(0, isAddition = true))
        assertNull(PointAdjustmentRules.signedAmount(100, isAddition = false))

        assertEquals(8, PointAdjustmentRules.projectedBalance(3, 5, isAddition = true))
        assertEquals(-2, PointAdjustmentRules.projectedBalance(3, 5, isAddition = false))
        assertEquals(-12, PointAdjustmentRules.projectedBalance(-2, 10, isAddition = false))
    }

    @Test
    fun reasonNormalizationAndLengthLimitsWorkAsExpected() {
        assertNull(PointAdjustmentRules.normalizeReason(null))
        assertNull(PointAdjustmentRules.normalizeReason("   "))
        assertEquals("整理玩具", PointAdjustmentRules.normalizeReason("  整理玩具  "))

        assertTrue(PointAdjustmentRules.isValidReason(null))
        assertTrue(PointAdjustmentRules.isValidReason("a".repeat(100)))
        assertFalse(PointAdjustmentRules.isValidReason("a".repeat(101)))
        assertTrue(PointAdjustmentRules.isValidReason("  ${"a".repeat(100)}  "))

        assertEquals("家长加星", PointAdjustmentRules.defaultReason(isAddition = true))
        assertEquals("家长扣星", PointAdjustmentRules.defaultReason(isAddition = false))
    }
}
