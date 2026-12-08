package com.lemonkids.kidreward.feature.reward

internal data class StarAmountDisplay(
    val text: String,
    val showStarUnit: Boolean,
    val isNegative: Boolean
)

internal fun formatStarAmount(value: Int?, unavailable: Boolean): StarAmountDisplay = when {
    value != null -> StarAmountDisplay(
        text = value.toString(),
        showStarUnit = true,
        isNegative = value < 0
    )
    unavailable -> StarAmountDisplay(
        text = "暂不可用",
        showStarUnit = false,
        isNegative = false
    )
    else -> StarAmountDisplay(
        text = "读取中",
        showStarUnit = false,
        isNegative = false
    )
}

internal fun bigWishProgressNumerator(balance: Int, cost: Int): Int =
    balance.coerceIn(0, cost.coerceAtLeast(0))

internal fun balanceTagLabel(balance: Int?): String =
    if (balance != null && balance < 0) "当前欠星 · 暂不可兑换" else "真实积分"

internal fun childDisplayLabel(name: String, hasUser: Boolean): String = when {
    !hasUser -> "正在读取账号"
    name.isBlank() -> "当前孩子"
    else -> name.trim()
}
