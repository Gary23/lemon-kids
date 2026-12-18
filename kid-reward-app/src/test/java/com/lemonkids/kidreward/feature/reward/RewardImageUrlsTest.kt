package com.lemonkids.kidreward.feature.reward

import com.lemonkids.shared.model.Reward
import com.lemonkids.shared.model.RewardRedemption
import com.lemonkids.shared.model.RewardRedemptionStatus
import com.lemonkids.shared.model.RewardSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RewardImageUrlsTest {
    @Test fun keepsOnlyMatchingUnexpiredImageUrls() {
        val previous = mapOf(
            "same" to RewardImageEntry("family-a", "family-a/same.jpg", "same-url", 1_000),
            "changed" to RewardImageEntry("family-a", "family-a/old.jpg", "old-url", 1_000),
            "removed" to RewardImageEntry("family-a", "family-a/removed.jpg", "removed-url", 1_000),
            "expired" to RewardImageEntry("family-a", "family-a/expired.jpg", "expired-url", -600_000),
            "other" to RewardImageEntry("family-b", "family-b/other.jpg", "other-url", 1_000)
        )
        val snapshot = RewardSnapshot(
            listOf(
                Reward(id = "same", familyId = "family-a", imagePath = "family-a/same.jpg"),
                Reward(id = "changed", familyId = "family-a", imagePath = "family-a/new.jpg"),
                Reward(id = "removed", familyId = "family-a"),
                Reward(id = "expired", familyId = "family-a", imagePath = "family-a/expired.jpg"),
                Reward(id = "other", familyId = "family-a", imagePath = "family-a/other.jpg")
            ),
            emptyList(), emptySet(), emptyList(), 10, 10
        )

        assertEquals(
            mapOf("same" to previous.getValue("same")),
            retainRewardImageEntries("family-a", snapshot, previous, 2_000)
        )
        assertEquals(
            emptyMap<String, RewardImageEntry>(),
            retainRewardImageEntries("family-b", snapshot, previous, 2_000)
        )
        assertEquals(
            emptyMap<String, RewardImageEntry>(),
            retainRewardImageEntries("family-a", snapshot, previous, 601_000)
        )
    }

    @Test fun signsOnlyCurrentFamilyImagesAndIsolatesFailures() = runBlocking {
        val rewards = listOf(
            Reward(id = "featured", familyId = "family-a", imagePath = "family-a/featured.jpg"),
            Reward(id = "broken", familyId = "family-a", imagePath = "family-a/broken.jpg"),
            Reward(id = "thrown", familyId = "family-a", imagePath = "family-a/thrown.jpg"),
            Reward(id = "missing", familyId = "family-a"),
            Reward(id = "other", familyId = "family-b", imagePath = "family-b/other.jpg")
        )
        val snapshot = RewardSnapshot(rewards, emptyList(), emptySet(), emptyList(), 10, 10)
        val signedPaths = mutableListOf<String>()

        val urls = resolveRewardImageUrls("family-a", snapshot) { family, path ->
            assertEquals("family-a", family)
            signedPaths += path
            if (path.endsWith("thrown.jpg")) throw IllegalStateException("unavailable")
            if (path.endsWith("broken.jpg")) Result.failure(IllegalStateException("unavailable"))
            else Result.success("signed:$path")
        }

        assertEquals(mapOf("featured" to "signed:family-a/featured.jpg"), urls)
        assertEquals(setOf("family-a/featured.jpg", "family-a/broken.jpg", "family-a/thrown.jpg"), signedPaths.toSet())
    }

    @Test fun keepsOnlyMatchingUnexpiredRedemptionImageUrls() {
        val previous = mapOf(
            "d-same" to RewardImageEntry("family-a", "family-a/same.jpg", "same-url", 1_000),
            "d-changed" to RewardImageEntry("family-a", "family-a/old.jpg", "old-url", 1_000),
            "d-expired" to RewardImageEntry("family-a", "family-a/expired.jpg", "expired-url", -600_000),
            "d-other" to RewardImageEntry("family-b", "family-b/other.jpg", "other-url", 1_000)
        )
        val snapshot = RewardSnapshot(
            rewards = emptyList(),
            redemptions = listOf(
                redemption("d-same", "r1", "family-a", "family-a/same.jpg"),
                redemption("d-changed", "r2", "family-a", "family-a/new.jpg"),
                redemption("d-expired", "r3", "family-a", "family-a/expired.jpg"),
                redemption("d-other", "r4", "family-a", "family-a/other.jpg")
            ),
            unavailableOneTimeIds = emptySet(),
            legacyRedemptions = emptyList(),
            balance = 10,
            monthlyEarned = 10
        )

        assertEquals(
            mapOf("d-same" to previous.getValue("d-same")),
            retainRedemptionImageEntries("family-a", snapshot, previous, 2_000)
        )
        assertEquals(
            emptyMap<String, RewardImageEntry>(),
            retainRedemptionImageEntries("family-a", snapshot, previous, 601_000)
        )
    }

    @Test fun resolvesDeletedAndReplacedRedemptionSnapshotsWithPathDeduplication() = runBlocking {
        val snapshot = RewardSnapshot(
            rewards = listOf(
                Reward(id = "r-edited", familyId = "family-a", imagePath = "family-a/new.jpg")
            ),
            redemptions = listOf(
                redemption("d-deleted", "r-deleted", "family-a", "family-a/deleted.jpg"),
                redemption("d-old-version", "r-edited", "family-a", "family-a/old.jpg"),
                redemption("d-fallback", "r-edited", "family-a", null),
                redemption("d-dup", "r-deleted", "family-a", "family-a/deleted.jpg"),
                redemption("d-broken", "r-broken", "family-a", "family-a/broken.jpg"),
                redemption("d-other-family", "r-other", "family-b", "family-b/other.jpg")
            ),
            unavailableOneTimeIds = emptySet(),
            legacyRedemptions = emptyList(),
            balance = 50,
            monthlyEarned = 50
        )
        val signedCalls = mutableListOf<String>()

        val urls = resolveRedemptionImageUrls("family-a", snapshot) { family, path ->
            assertEquals("family-a", family)
            signedCalls += path
            if (path.endsWith("broken.jpg")) Result.failure(IllegalStateException("unavailable"))
            else Result.success("signed:$path")
        }

        assertEquals(
            mapOf(
                "d-deleted" to "signed:family-a/deleted.jpg",
                "d-old-version" to "signed:family-a/old.jpg",
                "d-fallback" to "signed:family-a/new.jpg",
                "d-dup" to "signed:family-a/deleted.jpg"
            ),
            urls
        )
        assertEquals(
            listOf("family-a/deleted.jpg", "family-a/old.jpg", "family-a/new.jpg", "family-a/broken.jpg").sorted(),
            signedCalls.sorted()
        )
    }

    private fun redemption(id: String, rewardId: String, familyId: String, imagePath: String?) = RewardRedemption(
        id = id,
        familyId = familyId,
        childId = "child-1",
        rewardId = rewardId,
        title = id,
        cost = 10,
        repeatable = true,
        status = RewardRedemptionStatus.HELD,
        redeemedAt = "2026-12-18T08:00:00Z",
        imagePath = imagePath
    )
}
