package com.lemonkids.shared.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteracySettingsRulesTest {
    @Test
    fun groupSizeRangeBoundariesAreStrict() {
        assertFalse(LiteracySettingsRules.isValidGroupSize(-1))
        assertFalse(LiteracySettingsRules.isValidGroupSize(0))
        assertTrue(LiteracySettingsRules.isValidGroupSize(1))
        assertTrue(LiteracySettingsRules.isValidGroupSize(6))
        assertTrue(LiteracySettingsRules.isValidGroupSize(99))
        assertFalse(LiteracySettingsRules.isValidGroupSize(100))
    }

    @Test
    fun parseAcceptsOnlyTwoDigitPositiveValues() {
        assertEquals(1, LiteracySettingsRules.parseGroupSize("1"))
        assertEquals(6, LiteracySettingsRules.parseGroupSize(" 6 "))
        assertEquals(99, LiteracySettingsRules.parseGroupSize("99"))
        assertNull(LiteracySettingsRules.parseGroupSize("0"))
        assertNull(LiteracySettingsRules.parseGroupSize("100"))
        assertNull(LiteracySettingsRules.parseGroupSize("abc"))
        assertNull(LiteracySettingsRules.parseGroupSize(""))
    }

    @Test
    fun sanitizeFallsBackToDefault() {
        assertEquals(6, LiteracySettingsRules.sanitizeGroupSize(null))
        assertEquals(6, LiteracySettingsRules.sanitizeGroupSize(0))
        assertEquals(6, LiteracySettingsRules.sanitizeGroupSize(100))
        assertEquals(8, LiteracySettingsRules.sanitizeGroupSize(8))
    }
}
