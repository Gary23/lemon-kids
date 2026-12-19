package com.lemonkids.kidliteracy.feature.reading

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingEvaluationResponseTest {
    @Test
    fun mapsChineseIndexesAcrossPunctuationAccurately() {
        val sentence = "天气真好，我们去公园玩吧"
        // 汉字索引 1 -> '气'(display 1), 汉字索引 4 -> '我'(display 5，跳过逗号)
        val mapped = mapChineseIndexesToDisplayIndexes(sentence, listOf(1, 4))
        assertEquals(setOf(1, 5), mapped)
    }

    @Test
    fun parsesTriggerWordRecheckAndHighlightsTargetSegment() {
        val raw = Json.parseToJsonElement(
            """
            {
              "decision": "TRIGGER_WORD_RECHECK",
              "wrongCharacterIndexes": [],
              "recheckSegments": [
                {"text": "天气", "startIndex": 0, "endIndex": 1, "suspectChars": ["气"]}
              ],
              "heardSummary": {"text": "天气真好", "pinyin": ["tian1", "qi3", "zhen1", "hao3"]},
              "reasons": ["tone_mismatch"],
              "userMessage": "把“天气”再读一遍吧",
              "latencyMs": 950
            }
            """.trimIndent()
        ).jsonObject

        val result = parseCloudReadingEvaluationResult(raw, "天气真好，我们去公园玩吧")
        assertEquals(CloudReadingDecision.TRIGGER_WORD_RECHECK, result.decision)
        assertEquals("天气真好", result.heardText)
        assertEquals(listOf("tian1", "qi3", "zhen1", "hao3"), result.heardPinyin)
        assertEquals(1, result.recheckSegments.size)
        assertEquals("天气", result.recheckSegments.first().text)
        assertEquals(setOf(0, 1), mapRecheckSegmentToDisplayIndexes("天气真好，我们去公园玩吧", result.recheckSegments.first()))
    }

    @Test
    fun mapsRecheckFailureWrongIndexesBackToFullSentenceDisplay() {
        val raw = Json.parseToJsonElement(
            """
            {
              "decision": "FAIL_RETRY_FULL",
              "wrongCharacterIndexes": [0],
              "recheckSegments": [],
              "reasons": ["tone_mismatch"],
              "userMessage": "有字没读准，再读一遍吧",
              "latencyMs": 812
            }
            """.trimIndent()
        ).jsonObject

        val result = parseCloudReadingEvaluationResult(raw, "妈妈去买菜", recheckSegment = "买菜")
        assertEquals(CloudReadingDecision.FAIL_RETRY_FULL, result.decision)
        assertEquals(setOf(3), result.wrongCharacterIndexes)
    }

    @Test
    fun mapsUnknownDecisionToRetryNeutral() {
        val raw = Json.parseToJsonElement("""{"decision":"UNKNOWN"}""").jsonObject
        val result = parseCloudReadingEvaluationResult(raw, "袄")
        assertEquals(CloudReadingDecision.RETRY_NEUTRAL, result.decision)
        assertEquals("没听清，请再读一遍", result.userMessage)
    }
}
