package com.lemonkids.kidliteracy.feature.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingStageNavigatorTest {
    private fun sampleItems(charStars: Int = 0, word1Stars: Int = 0, sentStars: Int = 0): List<ReadingStageItem> = listOf(
        ReadingStageItem(
            key = "char",
            stepLabel = "主字",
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
            stepLabel = "句子",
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
        assertTrue(mid.canJumpTo(2))

        val completed = ReadingStageState.initial(sampleItems(charStars = 3, word1Stars = 1, sentStars = 1))
        assertEquals(0, completed.currentIndex)
        assertTrue(completed.canJumpTo(2))
        assertEquals(StageFinishDecision.ALL_COMPLETED, completed.evaluateFinishDecision())
    }

    @Test
    fun allowsFreeForwardAndBackwardJumpingAndChecksIssuesOnFinish() {
        var state = ReadingStageState.initial(sampleItems())
        // 即使未朗读，也随时允许点「下一项」与任意顶部步骤胶囊。
        assertTrue(state.canGoNextOrFinish())
        assertTrue(state.canJumpTo(1))
        assertTrue(state.canJumpTo(2))

        state = state.goNext()
        assertEquals(1, state.currentIndex)

        state = state.goNext()
        assertEquals(2, state.currentIndex)
        state = state.recordPass(1)

        // 最后一关完成时，因为第 0 关（主字）与第 1 关（词）未满星，必须走二次确认。
        assertEquals(StageFinishDecision.NEED_CONFIRM_WITH_ISSUES, state.evaluateFinishDecision())
        assertEquals(listOf("char", "word-1"), state.incompleteItems.map { it.key })
        assertEquals(0, state.firstIncompleteIndex())

        // 随时可以跳回任意未读关卡补读，全部读完后直接 ALL_COMPLETED。
        state = state.jumpTo(0).recordPass(3)
        assertFalse(state.currentItem.hasWrong)
        state = state.jumpTo(1).recordPass(1)
        assertEquals(StageFinishDecision.ALL_COMPLETED, state.evaluateFinishDecision())
    }
}
