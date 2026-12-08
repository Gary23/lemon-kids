package com.lemonkids.kidreward.feature.reward

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StarBankDisplayFormatTest {
    @Test fun positiveAndZeroStarAmountsShowUnitWithoutAlert() {
        val positive = formatStarAmount(18, unavailable = false)
        assertEquals("18", positive.text)
        assertTrue(positive.showStarUnit)
        assertFalse(positive.isNegative)

        val zero = formatStarAmount(0, unavailable = false)
        assertEquals("0", zero.text)
        assertTrue(zero.showStarUnit)
        assertFalse(zero.isNegative)
    }

    @Test fun negativeBalanceAndMonthlyEarnedKeepUnitAndMarkAlert() {
        val negative = formatStarAmount(-5, unavailable = false)
        assertEquals("-5", negative.text)
        assertTrue(negative.showStarUnit)
        assertTrue(negative.isNegative)
    }

    @Test fun nullValuesShowLoadingOrUnavailableWithoutUnit() {
        val loading = formatStarAmount(null, unavailable = false)
        assertEquals("读取中", loading.text)
        assertFalse(loading.showStarUnit)
        assertFalse(loading.isNegative)

        val unavailable = formatStarAmount(null, unavailable = true)
        assertEquals("暂不可用", unavailable.text)
        assertFalse(unavailable.showStarUnit)
        assertFalse(unavailable.isNegative)
    }

    @Test fun bigWishProgressNumeratorClampsBetweenZeroAndCost() {
        assertEquals(0, bigWishProgressNumerator(-5, 20))
        assertEquals(0, bigWishProgressNumerator(0, 20))
        assertEquals(12, bigWishProgressNumerator(12, 20))
        assertEquals(20, bigWishProgressNumerator(35, 20))
        assertEquals(0, bigWishProgressNumerator(10, 0))
    }

    @Test fun balanceTagReflectsNegativeDebtState() {
        assertEquals("当前欠星 · 暂不可兑换", balanceTagLabel(-1))
        assertEquals("真实积分", balanceTagLabel(0))
        assertEquals("真实积分", balanceTagLabel(12))
        assertEquals("真实积分", balanceTagLabel(null))
    }

    @Test fun childDisplayLabelHandlesMissingOrBlankNames() {
        assertEquals("正在读取账号", childDisplayLabel("", hasUser = false))
        assertEquals("当前孩子", childDisplayLabel("   ", hasUser = true))
        assertEquals("乐乐", childDisplayLabel(" 乐乐 ", hasUser = true))
    }
}
