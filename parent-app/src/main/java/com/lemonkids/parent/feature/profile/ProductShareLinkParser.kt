package com.lemonkids.parent.feature.profile

import com.lemonkids.shared.model.RewardSourcePlatforms
import java.net.URI

sealed interface ProductShareParseResult {
    data class Success(val url: String, val platform: String) : ProductShareParseResult
    data class Error(val message: String) : ProductShareParseResult
}

private val HTTP_URL_REGEX = Regex("""https?://[^\s\u3000<>"'`]+""", RegexOption.IGNORE_CASE)
private val NON_HTTP_SCHEME_REGEX = Regex("""(?<![a-zA-Z0-9+.-])([a-zA-Z][a-zA-Z0-9+.-]*://\S+)""")
private val SHARE_TOKEN_HINT_REGEX = Regex("""[￥$₤€¢฿]\s*[A-Za-z0-9]{4,}\s*[￥$₤€¢฿]?""")

private val TRAILING_URL_PUNCTUATION = charArrayOf(
    '.', ',', ';', ':', '!', '?', ')', ']', '}', '>',
    '。', '，', '；', '：', '！', '？', '）', '】', '」', '』', '》', '”', '’', '"', '\''
)

/**
 * 从淘宝、拼多多、抖音分享文本或纯网址中提取第一条合法的 http(s) 商品链接并识别来源平台。
 */
internal fun parseProductShareInput(rawInput: String): ProductShareParseResult {
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty()) {
        return ProductShareParseResult.Error("请先粘贴拼多多、抖音或淘宝商品链接")
    }

    val rawMatch = HTTP_URL_REGEX.find(trimmed)?.value
    if (rawMatch == null) {
        if (NON_HTTP_SCHEME_REGEX.containsMatchIn(trimmed)) {
            return ProductShareParseResult.Error("仅支持 http 或 https 开头的商品链接")
        }
        if (SHARE_TOKEN_HINT_REGEX.containsMatchIn(trimmed)) {
            return ProductShareParseResult.Error("暂不支持无网址的纯文字口令，请在拼多多/抖音/淘宝分享时选择“复制链接”或保留其中的 https 链接")
        }
        return ProductShareParseResult.Error("未识别到商品链接，请粘贴包含 https:// 的商品分享内容")
    }

    val cleanedUrl = rawMatch.trimEnd(*TRAILING_URL_PUNCTUATION)
    val normalized = runCatching { RewardSourcePlatforms.normalizeUrl(cleanedUrl) }.getOrElse {
        return ProductShareParseResult.Error(it.message ?: "商品链接格式无效")
    } ?: return ProductShareParseResult.Error("未识别到商品链接")

    val host = runCatching { URI(normalized).host?.lowercase() }.getOrNull().orEmpty()
    if (host.isBlank()) {
        return ProductShareParseResult.Error("商品链接缺少有效域名，请检查后重试")
    }
    return ProductShareParseResult.Success(
        url = normalized,
        platform = detectSourcePlatform(host)
    )
}

internal fun detectSourcePlatform(host: String): String {
    val normalizedHost = host.lowercase()
    return when {
        matchesAnyDomain(normalizedHost, "taobao.com", "tmall.com", "tmall.hk", "tb.cn", "taobaocdn.com") ->
            RewardSourcePlatforms.TAOBAO
        matchesAnyDomain(normalizedHost, "yangkeduo.com", "pinduoduo.com") ->
            RewardSourcePlatforms.PINDUODUO
        matchesAnyDomain(normalizedHost, "douyin.com", "jinritemai.com", "iesdouyin.com", "douyinvod.com") ->
            RewardSourcePlatforms.DOUYIN
        else -> RewardSourcePlatforms.OTHER
    }
}

internal fun platformDisplayLabel(platform: String?): String = when (platform) {
    RewardSourcePlatforms.TAOBAO -> "淘宝"
    RewardSourcePlatforms.PINDUODUO -> "拼多多"
    RewardSourcePlatforms.DOUYIN -> "抖音"
    RewardSourcePlatforms.OTHER -> "商品链接"
    else -> ""
}

private fun matchesAnyDomain(host: String, vararg domains: String): Boolean =
    domains.any { domain -> host == domain || host.endsWith(".$domain") }
