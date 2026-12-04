package com.lemonkids.shared.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ChildLiteracySettings(
    @SerialName("child_id") val childId: String = "",
    @SerialName("family_id") val familyId: String = "",
    @SerialName("effective_group_size") val effectiveGroupSize: Int = LiteracySettingsRules.DEFAULT_GROUP_SIZE,
    @SerialName("pending_group_size") val pendingGroupSize: Int? = null,
    @SerialName("pending_effective_date") val pendingEffectiveDate: String? = null,
    @SerialName("server_china_date") val serverChinaDate: String? = null,
    @SerialName("has_custom_setting") val hasCustomSetting: Boolean = false,
    @SerialName("updated_at") val updatedAt: String? = null
)

object LiteracySettingsRules {
    const val DEFAULT_GROUP_SIZE = 6
    const val MIN_GROUP_SIZE = 1
    const val MAX_GROUP_SIZE = 99

    fun isValidGroupSize(value: Int): Boolean = value in MIN_GROUP_SIZE..MAX_GROUP_SIZE

    fun parseGroupSize(raw: String): Int? = raw.trim().toIntOrNull()?.takeIf(::isValidGroupSize)

    fun sanitizeGroupSize(value: Int?): Int = value?.takeIf(::isValidGroupSize) ?: DEFAULT_GROUP_SIZE
}
