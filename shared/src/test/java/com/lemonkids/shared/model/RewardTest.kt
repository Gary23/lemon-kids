package com.lemonkids.shared.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RewardTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun legacyPayloadWithoutProductLinkDecodesCleanly() {
        val raw = """
            {
              "id": "r-1",
              "family_id": "f-1",
              "title": "周末游乐场",
              "cost": 30,
              "repeatable": true,
              "is_active": true,
              "cover_key": "gift",
              "is_featured": false,
              "created_at": "2026-12-18T00:00:00Z"
            }
        """.trimIndent()
        val decoded = json.decodeFromString<Reward>(raw)
        assertNull(decoded.productUrl)
        assertNull(decoded.sourcePlatform)
        assertFalse(decoded.isLinkReward)
    }

    @Test
    fun linkPayloadDecodesAsLinkReward() {
        val raw = """
            {
              "id": "r-2",
              "family_id": "f-1",
              "title": "乐高积木",
              "cost": 80,
              "repeatable": false,
              "is_active": true,
              "cover_key": "gift",
              "is_featured": true,
              "created_at": "2026-12-18T00:00:00Z",
              "product_url": "https://item.taobao.com/item.htm?id=123",
              "source_platform": "taobao"
            }
        """.trimIndent()
        val decoded = json.decodeFromString<Reward>(raw)
        assertEquals("https://item.taobao.com/item.htm?id=123", decoded.productUrl)
        assertEquals("taobao", decoded.sourcePlatform)
        assertTrue(decoded.isLinkReward)
    }

    @Test
    fun urlAndPlatformNormalizationHandlesValidAndInvalidInputs() {
        assertNull(RewardSourcePlatforms.normalizeUrl(null))
        assertNull(RewardSourcePlatforms.normalizeUrl("   "))
        assertEquals(
            "https://v.douyin.com/abc123/",
            RewardSourcePlatforms.normalizeUrl("  HTTPS://v.douyin.com/abc123/ ")
        )
        assertEquals("taobao", RewardSourcePlatforms.normalizePlatform("https://m.tb.cn/x", "TAOBAO"))
        assertEquals("other", RewardSourcePlatforms.normalizePlatform("https://example.com", "unknown"))
        assertNull(RewardSourcePlatforms.normalizePlatform(null, "taobao"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonHttpScheme() {
        RewardSourcePlatforms.normalizeUrl("taobao://item.taobao.com/item.htm?id=1")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWhitespaceInsideUrl() {
        RewardSourcePlatforms.normalizeUrl("https://item.taobao.com/item.htm?id=1 extra")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOverlongUrl() {
        RewardSourcePlatforms.normalizeUrl("https://example.com/" + "a".repeat(2040))
    }
}
