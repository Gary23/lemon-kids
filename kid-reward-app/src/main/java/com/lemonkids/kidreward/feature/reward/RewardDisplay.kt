package com.lemonkids.kidreward.feature.reward

import com.lemonkids.shared.model.Reward
import com.lemonkids.shared.model.RewardRedemptionStatus
import com.lemonkids.shared.model.RewardSnapshot

/** 兑换区的展示结果：大心愿至多一个，小心愿按“手工普通奖励前置、商品链接奖励后置”及目录顺序展示。 */
internal data class RewardDisplay(
    val featured: Reward?,
    val smallWishes: List<Reward>
)

/** 当前孩子对该奖励是否存在待使用或已使用的有效兑换；已取消不计入。 */
internal fun RewardSnapshot.hasEffectiveClaim(rewardId: String): Boolean =
    redemptions.any { it.rewardId == rewardId && it.status != RewardRedemptionStatus.CANCELLED }

/**
 * 大心愿是否仍需在兑换区展示。
 *
 * 本人已有有效兑换时隐藏；配置为一次性的奖励在家庭名额被占用时隐藏。
 */
internal fun RewardSnapshot.isVisibleForRedemption(reward: Reward): Boolean {
    if (!reward.isFeatured) return true
    if (hasEffectiveClaim(reward.id)) return false
    return reward.repeatable || reward.id !in unavailableOneTimeIds
}

/**
 * 计算兑换区展示内容。
 *
 * 已被隐藏的大心愿不会降级进入小心愿区；小心愿列表只包含非 isFeatured 奖励，
 * 且无商品链接的手工普通奖励排在商品链接奖励之前，各自保持原有顺序。
 */
internal fun RewardSnapshot.rewardDisplay(): RewardDisplay {
    val featured = rewards.firstOrNull { it.isFeatured && isVisibleForRedemption(it) }
    val smallWishes = rewards
        .filter { !it.isFeatured }
        .sortedBy { it.isLinkReward }
    return RewardDisplay(featured, smallWishes)
}
