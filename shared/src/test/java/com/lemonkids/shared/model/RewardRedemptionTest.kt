package com.lemonkids.shared.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RewardRedemptionTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun legacyRedemptionWithoutImageSnapshotDecodesCleanly() {
        val raw = """
            {
              "id": "d-1",
              "family_id": "f-1",
              "child_id": "c-1",
              "reward_id": "r-1",
              "title_snapshot": "周末游乐场",
              "cost_snapshot": 30,
              "repeatable_snapshot": true,
              "status": "held",
              "redeemed_at": "2026-12-18T08:00:00Z"
            }
        """.trimIndent()
        val decoded = json.decodeFromString<RewardRedemption>(raw)
        assertNull(decoded.imagePath)
        assertEquals(RewardRedemptionStatus.HELD, decoded.status)
    }

    @Test
    fun redemptionWithImageSnapshotDecodesImagePath() {
        val raw = """
            {
              "id": "d-2",
              "family_id": "f-1",
              "child_id": "c-1",
              "reward_id": "r-2",
              "title_snapshot": "乐高积木",
              "cost_snapshot": 80,
              "repeatable_snapshot": false,
              "status": "used",
              "redeemed_at": "2026-12-18T08:00:00Z",
              "used_at": "2026-12-18T09:00:00Z",
              "image_path_snapshot": "f-1/11111111-1111-1111-1111-111111111111.jpg"
            }
        """.trimIndent()
        val decoded = json.decodeFromString<RewardRedemption>(raw)
        assertEquals("f-1/11111111-1111-1111-1111-111111111111.jpg", decoded.imagePath)
        assertEquals(RewardRedemptionStatus.USED, decoded.status)
    }
}
