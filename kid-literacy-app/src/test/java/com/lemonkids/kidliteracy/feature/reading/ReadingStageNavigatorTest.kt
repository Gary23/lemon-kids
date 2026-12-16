package com.lemonkids.kidliteracy.feature.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingStageNavigatorTest {
    private fun sampleItems(charStars: Int = 0, word1Stars: Int = 0, sentStars: Int = 0): List<ReadingStageItem> = listOf(
        ReadingStageItem(
            key = "char",
            stepLabel = "字",
            typeBadge = "认单字",
            target = ReadingTarget("id-1", "character", "袄"),
            correctReadings = charStars,
            requiredReadings = 3
        ),
        ReadingStageItem(
            key = "word-1",
            stepLabel = "词",
            typeBadge = "读词语",
            target = ReadingTarget("id-1", "word", "棉袄"),
            correctReadings = word1Stars,
            requiredReadings = 1
        ),
        ReadingStageItem(
            key = "sent-1",
            stepLabel = "句",
            typeBadge = "读句子",
            target = ReadingTarget("id-1", "sentence", "冬天穿上暖和的棉袄"),
            correctReadings = sentStars,
            requiredReadings = 1
        )
    )

    @Test
    fun startsAtFirstIncompleteItemOrFirstWhenAllCompleted() {
        val mid = ReadingStageState.initial(sampleItems(charStars = 3, word1Stars = 0, sentStars = 0))
        assertEquals(1, mid.currentIndex)
        assertTrue(mid.canJumpTo(0))
        assertFalse(mid.canJumpTo(2))

        val completed = ReadingStageState.initial(sampleItems(charStars = 3, word1Stars = 1, sentStars = 1))
        assertEquals(0, completed.currentIndex)
        assertTrue(completed.canJumpTo(2))
        assertEquals(StageFinishDecision.ALL_COMPLETED, completed.evaluateFinishDecision())
    }

    @Test
    fun blocksForwardUntilAttemptedAndAllowsAdvanceAfterWrongReading() {
        var state = ReadingStageState.initial(sampleItems())
        assertFalse(state.canGoNextOrFinish())
        assertFalse(state.canJumpTo(1))

        // 读错后标记 attemptedInSession，立即可往后切
        state = state.recordWrong(setOf(0))
        assertTrue(state.currentItem.hasWrong)
        assertTrue(state.canGoNextOrFinish())
        assertTrue(state.canJumpTo(1))

        state = state.goNext()
        assertEquals(1, state.currentIndex)
        // 词还未读，不能直接跳句子
        assertFalse(state.canJumpTo(2))

        // 词读对满星后解锁句子
        state = state.recordPass(1)
        assertTrue(state.canJumpTo(2))
        state = state.goNext()
        assertEquals(2, state.currentIndex)
        state = state.recordPass(1)

        // 最后一关完成时，因为第 0 关（单字）未满星，必须走二次确认
        assertEquals(StageFinishDecision.NEED_CONFIRM_WITH_ISSUES, state.evaluateFinishDecision())
        assertEquals(listOf("char"), state.incompleteItems.map { it.key })
        assertEquals(0, state.firstIncompleteIndex())

        // 随时可以跳回第 0 关重读
        state = state.jumpTo(0)
        assertEquals(0, state.currentIndex)
        state = state.recordPass(3)
        assertFalse(state.currentItem.hasWrong)
        assertEquals(StageFinishDecision.ALL_COMPLETED, state.evaluateFinishDecision())
    }
}
