package com.lemonkids.kidliteracy.feature.home

import androidx.compose.ui.graphics.Color
import com.lemonkids.kidliteracy.feature.reading.practiceProgressKey
import com.lemonkids.kidliteracy.feature.reading.requiredCorrectReadings
import com.lemonkids.shared.model.ChildLiteracyCharacter
import com.lemonkids.shared.model.LiteracyExample
import com.lemonkids.shared.model.RecognizedCharacter

/**
 * 动物城四大巡逻区主题元数据，与首页最多 4 组任务（1 组待认识 + 最多 3 组已认识）一一对应。
 */
internal data class ZootopiaDistrictMeta(
    val districtName: String,
    val badgeTitle: String,
    val emoji: String,
    val accentColor: Color,
    val badgeBgColor: Color
)

/** 单个任务组在胜利结算中的统计摘要。 */
internal data class MissionGroupSummary(
    val type: LiteracyGroupType,
    val groupNumber: Int,
    val district: ZootopiaDistrictMeta,
    val totalCount: Int,
    val completedCount: Int,
    val characters: List<String>
) {
    val isKnown: Boolean get() = type == LiteracyGroupType.KNOWN
    val isCompleted: Boolean get() = totalCount > 0 && completedCount >= totalCount
}

/** 当前全部认字任务（待认识 + 已认识，通常共 4 组）的完成度快照。 */
internal data class DailyMissionCompletionSnapshot(
    val groupSummaries: List<MissionGroupSummary>,
    val totalCharacters: Int,
    val completedCharacters: Int,
    val pendingTotalCount: Int,
    val pendingCompletedCount: Int,
    val recognizedTotalCount: Int,
    val recognizedCompletedCount: Int,
    val missionKey: String
) {
    val totalGroups: Int get() = groupSummaries.size
    val completedGroups: Int get() = groupSummaries.count { it.isCompleted }
    val isAllCompleted: Boolean get() = totalCharacters > 0 && completedCharacters >= totalCharacters
    val progressRatio: Float
        get() = if (totalCharacters > 0) {
            (completedCharacters.toFloat() / totalCharacters.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

/** 待认识单字整字读完判定（字、前 2 个非空词、句全部达标），与首页绿格口径完全同源。 */
internal fun ChildLiteracyCharacter.isPendingPracticeComplete(
    practiceProgress: Map<String, Int>
): Boolean = pendingPracticeTargets().all { target ->
    (practiceProgress[target.practiceProgressKey()] ?: 0) >= target.requiredCorrectReadings()
}

internal fun zootopiaDistrictForGroup(
    type: LiteracyGroupType,
    groupNumber: Int
): ZootopiaDistrictMeta = when {
    type == LiteracyGroupType.TO_LEARN -> ZootopiaDistrictMeta(
        districtName = "市中心总部",
        badgeTitle = "新字探索组",
        emoji = "🏙️",
        accentColor = Color(0xFFFF8C24),
        badgeBgColor = Color(0xFFFFF3DC)
    )
    groupNumber == 1 -> ZootopiaDistrictMeta(
        districtName = "雨林区",
        badgeTitle = "复习第 1 组",
        emoji = "🌿",
        accentColor = Color(0xFF28A745),
        badgeBgColor = Color(0xFFE9FAEE)
    )
    groupNumber == 2 -> ZootopiaDistrictMeta(
        districtName = "冰川镇",
        badgeTitle = "复习第 2 组",
        emoji = "❄️",
        accentColor = Color(0xFF1E88E5),
        badgeBgColor = Color(0xFFE8F4FF)
    )
    else -> ZootopiaDistrictMeta(
        districtName = "撒哈拉广场",
        badgeTitle = "复习第 ${groupNumber} 组",
        emoji = "☀️",
        accentColor = Color(0xFFE09200),
        badgeBgColor = Color(0xFFFFF7DE)
    )
}

/**
 * 计算当前全部任务组（待认识 + 已认识）的完整认完状态。
 *
 * 与首页字格变绿与 [LiteracyHomeViewModel] 分组锁定完全共用同一判定规则：
 * - 待认识组：命中 [isTaskCharacterCompleted]、组快照 [LiteracyCharacterGroup.completedCharacterIds]
 *   或本地 [isPendingPracticeComplete] 即视为该字已完成；
 * - 已认识组：命中 [RecognizedCharacter.isRecognizedPracticeComplete]（主字 + 前 2 词）即视为该字已完成。
 */
internal fun evaluateDailyMissionCompletion(
    groups: List<LiteracyCharacterGroup>,
    practiceProgress: Map<String, Int>,
    isTaskCharacterCompleted: (String) -> Boolean
): DailyMissionCompletionSnapshot {
    val summaries = groups.map { group ->
        val total = if (group.isKnown) group.recognizedCharacters.size else group.learningCharacters.size
        val completed = if (group.isKnown) {
            group.recognizedCharacters.count { character ->
                character.isRecognizedPracticeComplete(
                    practiceProgress = practiceProgress,
                    characterRequiredReadings = group.recognizedCharacterRequiredReadings
                )
            }
        } else {
            group.learningCharacters.count { character ->
                isTaskCharacterCompleted(character.id) ||
                    character.id in group.completedCharacterIds ||
                    character.isPendingPracticeComplete(practiceProgress)
            }
        }
        MissionGroupSummary(
            type = group.type,
            groupNumber = group.groupNumber,
            district = zootopiaDistrictForGroup(group.type, group.groupNumber),
            totalCount = total,
            completedCount = completed,
            characters = group.characters
        )
    }

    val pendingSummaries = summaries.filterNot { it.isKnown }
    val recognizedSummaries = summaries.filter { it.isKnown }
    val missionKey = groups.joinToString(separator = "|") { group ->
        val ids = if (group.isKnown) {
            group.recognizedCharacters.joinToString(separator = ",") { it.id }
        } else {
            group.learningCharacters.joinToString(separator = ",") { it.id }
        }
        "${group.type.name}:${group.groupNumber}:$ids"
    }

    return DailyMissionCompletionSnapshot(
        groupSummaries = summaries,
        totalCharacters = summaries.sumOf { it.totalCount },
        completedCharacters = summaries.sumOf { it.completedCount },
        pendingTotalCount = pendingSummaries.sumOf { it.totalCount },
        pendingCompletedCount = pendingSummaries.sumOf { it.completedCount },
        recognizedTotalCount = recognizedSummaries.sumOf { it.totalCount },
        recognizedCompletedCount = recognizedSummaries.sumOf { it.completedCount },
        missionKey = missionKey
    )
}

/**
 * 胜利结算动画自动触发状态机（纯 JVM 可测）：
 * 1. 仅当同一批任务（同 [missionKey]）从「未全部完成」真实跃迁到「全部完成」时置位待触发标记；
 * 2. 冷启动进入应用时如果今天任务早已全部完成，不突兀弹全屏动画（改由页面回看入口触发）；
 * 3. 单字完成后服务端刷新首页不会改变 [missionKey]，确保绝不重复触发两次；
 * 4. 若家长在“通过记录”中撤销了某字通过导致回退为未完成，随后孩子重新认完时会再次触发庆典。
 */
internal class DailyMissionCelebrationTracker {
    private var trackedMissionKey: String? = null
    private var lastObservedAllCompleted: Boolean? = null
    private var celebratedMissionKey: String? = null

    var hasPendingCelebration: Boolean = false
        private set

    fun observe(snapshot: DailyMissionCompletionSnapshot): Boolean {
        if (snapshot.totalCharacters <= 0 || snapshot.missionKey.isBlank()) {
            return false
        }
        if (trackedMissionKey != snapshot.missionKey) {
            trackedMissionKey = snapshot.missionKey
            lastObservedAllCompleted = snapshot.isAllCompleted
            if (celebratedMissionKey != snapshot.missionKey) {
                hasPendingCelebration = false
            }
            return false
        }

        val previous = lastObservedAllCompleted
        lastObservedAllCompleted = snapshot.isAllCompleted

        if (!snapshot.isAllCompleted) {
            // 家长撤销通过或进度回退后解除已庆祝锁定，待重新全部认完时允许再次触发。
            if (celebratedMissionKey == snapshot.missionKey) {
                celebratedMissionKey = null
            }
            hasPendingCelebration = false
            return false
        }

        val transitionedToComplete = previous == false && snapshot.isAllCompleted
        if (transitionedToComplete && celebratedMissionKey != snapshot.missionKey) {
            celebratedMissionKey = snapshot.missionKey
            hasPendingCelebration = true
            return true
        }
        return false
    }

    fun consumePendingCelebration(): Boolean {
        if (!hasPendingCelebration) return false
        hasPendingCelebration = false
        return true
    }

    fun markCelebrated(missionKey: String) {
        if (missionKey.isNotBlank()) {
            celebratedMissionKey = missionKey
        }
        hasPendingCelebration = false
    }
}

/**
 * 方案预览与测试用的 4 组完整通关示例数据（1 组待认识 + 3 组已认识，共 24 字）。
 */
internal fun sampleZootopiaVictorySnapshot(): DailyMissionCompletionSnapshot {
    val pendingChars = listOf("春", "风", "花", "草", "树", "云")
    val known1Chars = listOf("山", "水", "日", "月", "星", "光")
    val known2Chars = listOf("天", "地", "人", "大", "小", "多")
    val known3Chars = listOf("红", "蓝", "绿", "白", "黄", "金")

    val groups = listOf(
        LiteracyCharacterGroup(
            type = LiteracyGroupType.TO_LEARN,
            groupNumber = 1,
            characters = pendingChars,
            learningCharacters = pendingChars.mapIndexed { idx, ch ->
                ChildLiteracyCharacter(
                    id = "preview-pending-$idx",
                    childId = "preview-child",
                    character = ch,
                    words = listOf(LiteracyExample("${ch}天"))
                )
            },
            completedCharacterIds = pendingChars.indices.map { "preview-pending-$it" }.toSet()
        ),
        LiteracyCharacterGroup(
            type = LiteracyGroupType.KNOWN,
            groupNumber = 1,
            characters = known1Chars,
            recognizedCharacters = known1Chars.mapIndexed { idx, ch ->
                RecognizedCharacter(id = "preview-k1-$idx", childId = "preview-child", character = ch)
            }
        ),
        LiteracyCharacterGroup(
            type = LiteracyGroupType.KNOWN,
            groupNumber = 2,
            characters = known2Chars,
            recognizedCharacters = known2Chars.mapIndexed { idx, ch ->
                RecognizedCharacter(id = "preview-k2-$idx", childId = "preview-child", character = ch)
            }
        ),
        LiteracyCharacterGroup(
            type = LiteracyGroupType.KNOWN,
            groupNumber = 3,
            characters = known3Chars,
            recognizedCharacters = known3Chars.mapIndexed { idx, ch ->
                RecognizedCharacter(id = "preview-k3-$idx", childId = "preview-child", character = ch)
            }
        )
    )
    val progress = buildMap {
        groups.filter { it.isKnown }.forEach { group ->
            group.recognizedCharacters.forEach { ch ->
                ch.recognizedPracticeTargets(group.recognizedCharacterRequiredReadings).forEach { target ->
                    put(target.practiceProgressKey(), target.requiredCorrectReadings())
                }
            }
        }
    }
    return evaluateDailyMissionCompletion(
        groups = groups,
        practiceProgress = progress,
        isTaskCharacterCompleted = { it.startsWith("preview-pending-") }
    )
}
