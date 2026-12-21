package com.lemonkids.kidliteracy

import com.lemonkids.kidliteracy.feature.home.pendingPracticeTargets
import com.lemonkids.kidliteracy.feature.home.recognizedPracticeTargets
import com.lemonkids.kidliteracy.feature.reading.GeneratedLiteracyExample
import com.lemonkids.kidliteracy.feature.reading.GeneratedLiteracyTask
import com.lemonkids.kidliteracy.feature.reading.ReadingContentSource
import com.lemonkids.kidliteracy.feature.reading.ReadingTarget
import com.lemonkids.kidliteracy.feature.reading.practiceProgressKey
import com.lemonkids.shared.model.ChildLiteracyCharacter
import com.lemonkids.shared.model.LiteracyExample
import com.lemonkids.shared.model.RecognizedCharacter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TwoWordsLimitTest {
    @Test
    fun legacyThreeWordsAreTruncatedToTwoWhilePreservingOriginalItemOrder() {
        val pending = ChildLiteracyCharacter(
            id = "task-1",
            character = "朴",
            words = listOf(
                LiteracyExample("   "),
                LiteracyExample("朴素"),
                LiteracyExample("简朴"),
                LiteracyExample("古朴")
            ),
            sentences = listOf(LiteracyExample("他穿着很朴素。"))
        )

        val card = pending.toLiteracyCard(practiceProgress = emptyMap(), completed = false)
        assertEquals(listOf("朴素", "简朴"), card.terms.map { it.target.displayText })
        assertEquals(listOf(1, 2), card.terms.map { it.target.itemOrder })

        val targets = pending.pendingPracticeTargets()
        val wordTargets = targets.filter { it.targetType == "word" }
        assertEquals(listOf("朴素", "简朴"), wordTargets.map { it.displayText })
        assertEquals(listOf(1, 2), wordTargets.map { it.itemOrder })

        // 读完主字、前 2 个词和句子即全部完成，不需要第 3 个非空词“古朴”
        val completedCard = pending.toLiteracyCard(
            practiceProgress = mapOf(
                ReadingTarget("task-1", "character", "朴").practiceProgressKey() to 2,
                ReadingTarget("task-1", "word", "朴素", itemOrder = 1, wordText = "朴素").practiceProgressKey() to 1,
                ReadingTarget("task-1", "word", "简朴", itemOrder = 2, wordText = "简朴").practiceProgressKey() to 1,
                ReadingTarget("task-1", "sentence", "他穿着很朴素。", itemOrder = 0, sentenceText = "他穿着很朴素。").practiceProgressKey() to 1
            ),
            completed = false
        )
        assertTrue(completedCard.completed)

        val recognized = RecognizedCharacter(
            id = "rec-1",
            character = "朴",
            words = listOf(
                LiteracyExample("朴素"),
                LiteracyExample("简朴"),
                LiteracyExample("古朴")
            ),
            sentences = listOf(LiteracyExample("他穿着很朴素。"))
        )
        val recCard = recognized.toLiteracyCard(practiceProgress = emptyMap(), characterRequiredReadings = 1)
        assertEquals(listOf("朴素", "简朴"), recCard.terms.map { it.target.displayText })
        assertEquals(
            listOf("朴素", "简朴"),
            recognized.recognizedPracticeTargets(1)
                .filter { it.targetType == "word" && it.contentSource == ReadingContentSource.RECOGNIZED }
                .map { it.displayText }
        )
    }

    @Test
    fun validateEditedLiteracyTasksAllowsOneToTwoWordsAndRejectsZeroOrThree() {
        val oneWord = GeneratedLiteracyTask(
            character = "春",
            words = listOf(GeneratedLiteracyExample("春天")),
            sentence = GeneratedLiteracyExample("春天来了")
        )
        val twoWords = GeneratedLiteracyTask(
            character = "春",
            words = listOf(GeneratedLiteracyExample("春天"), GeneratedLiteracyExample("春风")),
            sentence = GeneratedLiteracyExample("春天来了")
        )
        val zeroWords = oneWord.copy(words = emptyList())
        val threeWords = oneWord.copy(
            words = listOf(
                GeneratedLiteracyExample("春天"),
                GeneratedLiteracyExample("春风"),
                GeneratedLiteracyExample("春花")
            )
        )

        assertNull(validateEditedLiteracyTasks(listOf(oneWord, twoWords)))
        assertNotNull(validateEditedLiteracyTasks(listOf(zeroWords)))
        assertNotNull(validateEditedLiteracyTasks(listOf(threeWords)))
    }
}
