package com.lemonkids.shared.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RewardSessionGuardTest {
    @Test fun guardAppliesOnlyToRewardApplicationIds() {
        assertTrue(RewardSessionGuard.isRewardSessionGuardEnabled("com.lemonkids.kidreward"))
        assertTrue(RewardSessionGuard.isRewardSessionGuardEnabled("com.lemonkids.kidreward.local"))
        listOf(
            "com.lemonkids.kidtask",
            "com.lemonkids.kidtask.local",
            "com.lemonkids.parent",
            "com.lemonkids.parent.local",
            "com.lemonkids.kidmonitor",
            "com.lemonkids.kidliteracy",
            "com.lemonkids.familyvideo",
            "com.lemonkids.kidreward:local_restart",
            ""
        ).forEach { packageName ->
            assertFalse(packageName, RewardSessionGuard.isRewardSessionGuardEnabled(packageName))
        }
    }
}
