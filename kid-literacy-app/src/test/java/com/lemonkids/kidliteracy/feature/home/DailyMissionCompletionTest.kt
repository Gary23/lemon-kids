package com.lemonkids.kidliteracy.feature.home

import com.lemonkids.kidliteracy.feature.reading.practiceProgressKey
import com.lemonkids.kidliteracy.feature.reading.requiredCorrectReadings
import com.lemonkids.shared.model.ChildLiteracyCharacter
import com.lemonkids.shared.model.LiteracyExample
import com.lemonkids.shared.model.RecognizedCharacter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyMissionCompletionTest {

    private fun buildFourGroups(): List<LiteracyCharacterGroup> {
        val pending = listOf(
            ChildLiteracyCharacter(
                id = "p-1",
                childId = "c-1",
                character = "春",
                words = listOf(LiteracyExample("春天"), LiteracyExample("春风")),
                sentences = listOf(LiteracyExample("春天来了。"))
            ),
            ChildLiteracyCharacter(
                id = "p-2",
                childId = "c-1",
                character = "花",
                words = listOf(LiteracyExample("花朵")),
                sentences = listOf(LiteracyExample("花朵真香。"))
            )
        )
        val known1 = listOf(
            RecognizedCharacter(
                id = "k1-1",
                childId = "c-1",
                character = "山",
                words = listOf(LiteracyExample("高山"), LiteracyExample("山水"))
            )
        )
        val known2 = listOf(
            RecognizedCharacter(
                id = "k2-1",
                childId = "c-1",
                character = "日",
                words = listOf(LiteracyExample("日光"))
            )
        )
        val known3 = listOf(
            RecognizedCharacter(
                id = "k3-1",
                childId = "c-1",
                character = "月",
                words = listOf(LiteracyExample("月亮"))
            )
        )
        return listOf(
            LiteracyCharacterGroup(
                type = LiteracyGroupType.TO_LEARN,
                groupNumber = 1,
                characters = pending.map { it.character },
                learningCharacters = pending
            ),
            LiteracyCharacterGroup(
                type = LiteracyGroupType.KNOWN,
                groupNumber = 1,
                characters = known1.map { it.character },
                recognizedCharacters = known1,
                recognizedCharacterRequiredReadings = 1
            ),
            LiteracyCharacterGroup(
                type = LiteracyGroupType.KNOWN,
                groupNumber = 2,
                characters = known2.map { it.character },
                recognizedCharacters = known2,
                recognizedCharacterRequiredReadings = 1
            ),
            LiteracyCharacterGroup(
                type = LiteracyGroupType.KNOWN,
                groupNumber = 3,
                characters = known3.map { it.character },
                recognizedCharacters = known3,
                recognizedCharacterRequiredReadings = 1
            )
        )
    }

    private fun fullProgressFor(groups: List<LiteracyCharacterGroup>): MutableMap<String, Int> {
        val map = mutableMapOf<String, Int>()
        groups.forEach { group ->
            group.practiceTargetsForSync().forEach { target ->
                map[target.practiceProgressKey()] = target.requiredCorrectReadings()
            }
        }
        return map
    }

    @Test
    fun allFourGroupsCompleteOnlyWhenEveryPendingAndRecognizedTargetPasses() {
        val groups = buildFourGroups()
        val progress = fullProgressFor(groups)

        val fullSnapshot = evaluateDailyMissionCompletion(groups, progress) { false }
        assertTrue(fullSnapshot.isAllCompleted)
        assertEquals(4, fullSnapshot.totalGroups)
        assertEquals(4, fullSnapshot.completedGroups)
        assertEquals(5, fullSnapshot.totalCharacters)
        assertEquals(5, fullSnapshot.completedCharacters)
        assertEquals(2, fullSnapshot.pendingCompletedCount)
        assertEquals(3, fullSnapshot.recognizedCompletedCount)
        assertEquals(listOf("市中心总部", "雨林区", "冰川镇", "撒哈拉广场"), fullSnapshot.groupSummaries.map { it.district.districtName })

        // 缺少待认识组最后一个句子 → 未全部完成
        val missingPendingSentence = progress.toMutableMap()
        val sentenceTarget = groups.first().learningCharacters.last().pendingPracticeTargets().last()
        missingPendingSentence.remove(sentenceTarget.practiceProgressKey())
        val partialPending = evaluateDailyMissionCompletion(groups, missingPendingSentence) { false }
        assertFalse(partialPending.isAllCompleted)
        assertEquals(4, partialPending.completedCharacters)
        assertEquals(3, partialPending.completedGroups)

        // 缺少第 3 个已认识组的一个词语 → 未全部完成
        val missingKnownWord = progress.toMutableMap()
        val knownWordTarget = groups.last().recognizedCharacters.first().recognizedPracticeTargets(1).last()
        missingKnownWord.remove(knownWordTarget.practiceProgressKey())
        val partialKnown = evaluateDailyMissionCompletion(groups, missingKnownWord) { false }
        assertFalse(partialKnown.isAllCompleted)
        assertEquals(4, partialKnown.completedCharacters)
        assertEquals(3, partialKnown.completedGroups)
    }

    @Test
    fun completedPendingCharactersRemainCompleteAfterLocalProgressCleared() {
        val groups = buildFourGroups()
        val progress = fullProgressFor(groups)
        // 模拟待认识字完成收录后本地进度被 clearCharacter 清理，仅保留 completedTaskCharacterIds / 快照完成态
        groups.first().learningCharacters.forEach { ch ->
            ch.pendingPracticeTargets().forEach { target ->
                progress.remove(target.practiceProgressKey())
            }
        }

        val snapshot = evaluateDailyMissionCompletion(
            groups = groups,
            practiceProgress = progress,
            isTaskCharacterCompleted = { it == "p-1" || it == "p-2" }
        )
        assertTrue(snapshot.isAllCompleted)
        assertEquals(5, snapshot.completedCharacters)
    }

    @Test
    fun fewerThanFourGroupsStillCompletesWhenAllExistingGroupsFinish() {
        val twoGroups = buildFourGroups().take(2)
        val progress = fullProgressFor(twoGroups)

        val snapshot = evaluateDailyMissionCompletion(twoGroups, progress) { false }
        assertTrue(snapshot.isAllCompleted)
        assertEquals(2, snapshot.totalGroups)
        assertEquals(2, snapshot.completedGroups)
        assertEquals(listOf("市中心总部", "雨林区"), snapshot.groupSummaries.map { it.district.districtName })
    }

    @Test
    fun celebrationTrackerTriggersOnlyOnFalseToTrueTransitionAndResetsAfterUndo() {
        val groups = buildFourGroups()
        val fullProgress = fullProgressFor(groups)
        val partialProgress = fullProgress.toMutableMap().apply {
            val lastTarget = groups.last().recognizedCharacters.first().recognizedPracticeTargets(1).last()
            remove(lastTarget.practiceProgressKey())
        }

        val partialSnapshot = evaluateDailyMissionCompletion(groups, partialProgress) { false }
        val completeSnapshot = evaluateDailyMissionCompletion(groups, fullProgress) { false }

        // 1. 正常流程：未完成 -> 全部完成，触发一次
        val tracker = DailyMissionCelebrationTracker()
        assertFalse(tracker.observe(partialSnapshot))
        assertTrue(tracker.observe(completeSnapshot))
        assertTrue(tracker.hasPendingCelebration)
        assertTrue(tracker.consumePendingCelebration())
        assertFalse(tracker.hasPendingCelebration)

        // 2. 服务端刷新同一批任务后再次观察完整态，绝不重复触发
        assertFalse(tracker.observe(completeSnapshot))
        assertFalse(tracker.hasPendingCelebration)

        // 3. 家长在“通过记录”撤销某字后退回未完成，再次认完允许重新触发
        assertFalse(tracker.observe(partialSnapshot))
        assertTrue(tracker.observe(completeSnapshot))
        assertTrue(tracker.consumePendingCelebration())
    }

    @Test
    fun celebrationTrackerDoesNotAutoTriggerOnColdStartWhenAlreadyCompleted() {
        val sample = sampleZootopiaVictorySnapshot()
        assertTrue(sample.isAllCompleted)
        assertEquals(4, sample.totalGroups)
        assertEquals(24, sample.totalCharacters)

        val tracker = DailyMissionCelebrationTracker()
        assertFalse(tracker.observe(sample))
        assertFalse(tracker.hasPendingCelebration)
    }
}
