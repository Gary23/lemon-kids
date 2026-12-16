package com.lemonkids.kidliteracy.feature.reading

/**
 * 闯关式朗读舞台的单个关卡项状态（纯 JVM 可测）。
 */
data class ReadingStageItem(
    val key: String,
    val stepLabel: String,
    val typeBadge: String,
    val target: ReadingTarget,
    val correctReadings: Int,
    val requiredReadings: Int,
    /** 本次会话中是否已产生过至少一次真实评测（读对或读错均算；纯本地静音拦截不算）。 */
    val attemptedInSession: Boolean = false,
    /** 最近一次评测是否读错（用于顶部进度条琥珀色提醒与大字卡标红）。 */
    val hasWrong: Boolean = false,
    val lastWrongIndexes: Set<Int> = emptySet()
) {
    val isCompleted: Boolean get() = correctReadings >= requiredReadings
    val isUnlockedToAdvance: Boolean get() = isCompleted || attemptedInSession
}

enum class StageFinishDecision {
    /** 全部关卡已满星，直接庆祝完成返回主页。 */
    ALL_COMPLETED,
    /** 存在未满星/读错关卡，需弹出二次确认（回去重读 / 确认通过）。 */
    NEED_CONFIRM_WITH_ISSUES
}

/**
 * 纯 JVM 可测闯关导航状态机：
 * - 打开时默认落到第一个未满星关（若已全满星，则落在第 0 关且全部可自由回看）；
 * - 未读过且未满星的关卡禁止往后切换；只要读过至少一次（哪怕读错）即解锁往后切换；
 * - 随时允许向前切回之前关卡重读；
 * - 最后一关完成时根据未满星列表决定直接完成或弹出二次确认。
 */
data class ReadingStageState(
    val items: List<ReadingStageItem>,
    val currentIndex: Int
) {
    val currentItem: ReadingStageItem get() = items[currentIndex]
    val isFirst: Boolean get() = currentIndex <= 0
    val isLast: Boolean get() = currentIndex >= items.lastIndex
    val incompleteItems: List<ReadingStageItem> get() = items.filterNot { it.isCompleted }
    val allCompleted: Boolean get() = items.all { it.isCompleted }

    fun canJumpTo(targetIndex: Int): Boolean {
        if (targetIndex !in items.indices) return false
        if (targetIndex <= currentIndex) return true
        for (i in 0 until targetIndex) {
            if (!items[i].isUnlockedToAdvance) return false
        }
        return true
    }

    fun canGoNextOrFinish(): Boolean = currentItem.isUnlockedToAdvance

    fun jumpTo(targetIndex: Int): ReadingStageState =
        if (canJumpTo(targetIndex)) copy(currentIndex = targetIndex) else this

    fun goPrevious(): ReadingStageState =
        if (!isFirst) copy(currentIndex = currentIndex - 1) else this

    fun goNext(): ReadingStageState =
        if (!isLast && canGoNextOrFinish()) copy(currentIndex = currentIndex + 1) else this

    fun firstIncompleteIndex(): Int? =
        items.indexOfFirst { !it.isCompleted }.takeIf { it >= 0 }

    fun evaluateFinishDecision(): StageFinishDecision =
        if (allCompleted) StageFinishDecision.ALL_COMPLETED else StageFinishDecision.NEED_CONFIRM_WITH_ISSUES

    fun recordPass(newCorrectReadings: Int): ReadingStageState {
        val updated = items.mapIndexed { index, item ->
            if (index != currentIndex) {
                item
            } else {
                item.copy(
                    correctReadings = newCorrectReadings.coerceAtLeast(item.correctReadings),
                    attemptedInSession = true,
                    hasWrong = false,
                    lastWrongIndexes = emptySet()
                )
            }
        }
        return copy(items = updated)
    }

    fun recordWrong(wrongIndexes: Set<Int>): ReadingStageState {
        val updated = items.mapIndexed { index, item ->
            if (index != currentIndex) {
                item
            } else {
                item.copy(
                    attemptedInSession = true,
                    hasWrong = true,
                    lastWrongIndexes = wrongIndexes
                )
            }
        }
        return copy(items = updated)
    }

    fun syncExternalCounts(countByKey: Map<String, Int>): ReadingStageState {
        val updated = items.map { item ->
            val external = countByKey[item.key] ?: item.correctReadings
            if (external != item.correctReadings) {
                item.copy(correctReadings = external)
            } else {
                item
            }
        }
        return copy(items = updated)
    }

    companion object {
        fun initial(items: List<ReadingStageItem>): ReadingStageState {
            require(items.isNotEmpty()) { "ReadingStageState requires at least one item" }
            val startIndex = items.indexOfFirst { !it.isCompleted }.let { if (it >= 0) it else 0 }
            return ReadingStageState(items = items, currentIndex = startIndex)
        }
    }
}
