package com.lemonkids.kidtask.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KidTaskTabsTest {
    @Test
    fun `sidebar keeps exactly two entries without growth or reward`() {
        assertEquals(listOf("home", "calendar"), kidTaskTabs.map { it.route })
        assertEquals(listOf("今日任务", "任务日历"), kidTaskTabs.map { it.label })
        assertFalse(kidTaskTabs.any { it.route == "profile" })
        assertFalse(kidTaskTabs.any { it.route == "reward" })
        assertTrue(kidTaskTabs.none { it.label == "我的成长" })
        assertTrue(kidTaskTabs.none { it.label == "奖励兑换" })
    }
}
