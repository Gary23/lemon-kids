package com.lemonkids.shared.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 商品来源平台标识及链接规范化规则。 */
object RewardSourcePlatforms {
    const val TAOBAO = "taobao"
    const val PINDUODUO = "pinduoduo"
    const val DOUYIN = "douyin"
    const val OTHER = "other"

    val VALID: Set<String> = setOf(TAOBAO, PINDUODUO, DOUYIN, OTHER)
    const val MAX_URL_LENGTH = 2048

    fun normalizeUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val normalized = when {
            trimmed.startsWith("https://", ignoreCase = true) -> "https://" + trimmed.substring(8)
            trimmed.startsWith("http://", ignoreCase = true) -> "http://" + trimmed.substring(7)
            else -> throw IllegalArgumentException("商品链接必须以 http:// 或 https:// 开头")
        }
        require(normalized.length > "https://".length &&
            !normalized.equals("http://", ignoreCase = true) &&
            normalized.none { it.isWhitespace() } &&
            normalized.length <= MAX_URL_LENGTH
        ) {
            "商品链接格式无效或超过 2048 个字符"
        }
        return normalized
    }

    fun normalizePlatform(url: String?, platform: String?): String? {
        if (url == null) return null
        val cleaned = platform?.trim()?.lowercase()?.takeIf { it in VALID }
        return cleaned ?: OTHER
    }
}

@Serializable
data class Reward(
    @SerialName("id") val id: String = "",
    @SerialName("family_id") val familyId: String = "",
    @SerialName("title") val title: String = "",
    @SerialName("cost") val cost: Int = 0,
    @SerialName("repeatable") val repeatable: Boolean = true,
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("description") val description: String? = null,
    @SerialName("cover_key") val coverKey: String = "gift",
    @SerialName("image_path") val imagePath: String? = null,
    @SerialName("is_featured") val isFeatured: Boolean = false,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("product_url") val productUrl: String? = null,
    @SerialName("source_platform") val sourcePlatform: String? = null
) {
    val isLinkReward: Boolean get() = !productUrl.isNullOrBlank()
}
