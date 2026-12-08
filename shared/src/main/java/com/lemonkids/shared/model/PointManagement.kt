package com.lemonkids.shared.model

import kotlin.math.abs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class ChildPointsSummary(
    val childId: String,
    val balance: Int,
    val monthlyPoints: Int,
    val records: List<PointRecord>
)

@Serializable
data class PointAdjustmentResult(
    @SerialName("balance") val balance: Int,
    @SerialName("monthly_points") val monthlyPoints: Int,
    @SerialName("record_id") val recordId: String
)

object PointAdjustmentRules {
    const val MIN_AMOUNT = 1
    const val MAX_AMOUNT = 99
    const val MAX_REASON_LENGTH = 100

    fun parsePositiveAmount(raw: String): Int? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.all(Char::isDigit)) return null
        return trimmed.toIntOrNull()?.takeIf { it in MIN_AMOUNT..MAX_AMOUNT }
    }

    fun isValidSignedAmount(amount: Int): Boolean =
        amount != 0 && abs(amount) in MIN_AMOUNT..MAX_AMOUNT

    fun signedAmount(amount: Int, isAddition: Boolean): Int? {
        if (amount !in MIN_AMOUNT..MAX_AMOUNT) return null
        return if (isAddition) amount else -amount
    }

    fun normalizeReason(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() }

    fun isValidReason(raw: String?): Boolean =
        (normalizeReason(raw)?.length ?: 0) <= MAX_REASON_LENGTH

    fun defaultReason(isAddition: Boolean): String =
        if (isAddition) "家长加星" else "家长扣星"

    fun projectedBalance(currentBalance: Int, amount: Int, isAddition: Boolean): Int? =
        signedAmount(amount, isAddition)?.let { currentBalance + it }
}
