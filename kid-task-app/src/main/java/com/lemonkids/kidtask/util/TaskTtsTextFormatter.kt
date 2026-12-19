package com.lemonkids.kidtask.util

/**
 * 柠檬任务语音文本规范化与缓存键构造器（与云函数 `tts-client.js` 保持端云一致）。
 */
object TaskTtsTextFormatter {
    const val CACHE_VERSION = "qwen-v1"
    const val DEFAULT_VOICE_ID = "qwen-audio-3.1-tts-flash-judy-2c05466a07e24e1987236c60625d3e20"
    const val TASK_RATE = 0.9
    const val MAX_LENGTH = 200

    private val TRAILING_PUNCTUATION_REGEX = Regex("[。！？!?.；;，,：:]$")

    fun buildSpokenText(title: String, description: String?): String {
        val normalizedTitle = title.trim()
        val normalizedDescription = description.orEmpty().trim()
        val combined = when {
            normalizedTitle.isNotEmpty() && normalizedDescription.isNotEmpty() -> {
                val separator = if (TRAILING_PUNCTUATION_REGEX.containsMatchIn(normalizedTitle)) "" else "。"
                "$normalizedTitle$separator$normalizedDescription"
            }
            normalizedTitle.isNotEmpty() -> normalizedTitle
            else -> normalizedDescription
        }
        return combined.take(MAX_LENGTH)
    }

    fun cacheKeyFor(
        title: String,
        description: String?,
        voiceId: String = DEFAULT_VOICE_ID
    ): String? {
        val spokenText = buildSpokenText(title, description)
        if (spokenText.isEmpty()) return null
        return cacheKeyForSpokenText(spokenText, voiceId)
    }

    fun cacheKeyForSpokenText(
        spokenText: String,
        voiceId: String = DEFAULT_VOICE_ID
    ): String = "$CACHE_VERSION|$voiceId|task|$TASK_RATE|${spokenText.trim()}"
}
