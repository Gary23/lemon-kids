package com.lemonkids.parent.feature.tasks

import java.time.LocalDate

/** 纯 Kotlin 辅助函数：分类标签规范、显示顺序比较、草稿操作与拖拽偏移计算。 */

data class DragSwap(
    val newIndex: Int,
    val offsetDelta: Float
)

/** 将内部占位值 "other" 或空白分类名统一展示为「默认」。 */
fun displayTaskCategory(categoryName: String): String = when (categoryName.trim()) {
    "other", "" -> "默认"
    else -> categoryName.trim()
}

/** 服务端返回的权威显示顺序，使用 createdAt 和 id 兜底保持稳定。 */
val TaskDisplayOrderComparator: Comparator<TaskUiItem> =
    compareBy<TaskUiItem>({ it.sortOrder }, { it.createdAt }, { it.id })

fun sortTasksForDisplay(tasks: List<TaskUiItem>): List<TaskUiItem> =
    tasks.sortedWith(TaskDisplayOrderComparator)

/** 校验日期是否允许排序（仅今天及未来日期，与服务端 reorder_tasks 规则一致）。 */
fun isSortableDueDate(dueDate: String, todayDate: String): Boolean = runCatching {
    !LocalDate.parse(dueDate).isBefore(LocalDate.parse(todayDate))
}.getOrDefault(false)

/** 至少有一个孩子在指定日期有 2 条及以上任务时，才允许进入排序模式。 */
fun canEnterSortMode(tasks: List<TaskUiItem>, dueDate: String): Boolean =
    tasks.asSequence()
        .filter { it.dueDate == dueDate }
        .groupBy { it.childId }
        .values
        .any { it.size >= 2 }

/** 判断指定日期在满足日期边界（今天及未来）与任务数量条件时是否可进入排序模式。 */
fun canEnterSortModeOnDate(tasks: List<TaskUiItem>, dueDate: String, todayDate: String): Boolean =
    isSortableDueDate(dueDate, todayDate) && canEnterSortMode(tasks, dueDate)

/** 基于指定日期任务构建「childId → 按当前顺序排列的 taskId 列表」草稿。 */
fun buildSortDraft(tasks: List<TaskUiItem>, dueDate: String): Map<String, List<String>> =
    tasks.filter { it.dueDate == dueDate }
        .groupBy { it.childId }
        .mapValues { (_, items) -> sortTasksForDisplay(items).map { it.id } }

/** 在同一孩子内移动元素位置；越界或同位移动时原样返回。 */
fun moveItem(ids: List<String>, fromIndex: Int, toIndex: Int): List<String> {
    if (fromIndex !in ids.indices || toIndex !in ids.indices || fromIndex == toIndex) return ids
    return ids.toMutableList().apply {
        val moved = removeAt(fromIndex)
        add(toIndex, moved)
    }
}

/** 按草稿顺序重排单个孩子的任务；未出现在草稿中的任务按默认顺序追加在末尾。 */
fun applyChildSortDraft(tasks: List<TaskUiItem>, draftIds: List<String>?): List<TaskUiItem> {
    if (draftIds.isNullOrEmpty()) return sortTasksForDisplay(tasks)
    val byId = tasks.associateBy { it.id }
    val ordered = draftIds.mapNotNull { byId[it] }
    val draftSet = draftIds.toHashSet()
    val leftovers = sortTasksForDisplay(tasks.filter { it.id !in draftSet })
    return ordered + leftovers
}

/** 返回草稿与进入排序前基线相比顺序实际发生变化的 (childId, taskIds) 列表。 */
fun changedChildOrders(
    baselineIdsByChild: Map<String, List<String>>,
    draftIdsByChild: Map<String, List<String>>
): List<Pair<String, List<String>>> = draftIdsByChild.mapNotNull { (childId, draftIds) ->
    val baseline = baselineIdsByChild[childId]
    if (baseline != null && draftIds != baseline) childId to draftIds else null
}

/**
 * 根据被拖动项的垂直位移及各槽位高度（像素），计算目标索引及需要补偿到 dragOffsetY 的偏移差。
 * 使用被拖动项自身高度参与所有相邻阈值计算，支持变高卡片且无往返抖动。
 */
fun computeDragSwap(
    draggedIndex: Int,
    dragOffsetY: Float,
    itemHeights: List<Int>,
    spacingPx: Int
): DragSwap? {
    if (draggedIndex !in itemHeights.indices || itemHeights.size < 2) return null
    val draggedHeight = itemHeights[draggedIndex].coerceAtLeast(1)
    var index = draggedIndex
    var offset = dragOffsetY
    var deltaSum = 0f

    while (index < itemHeights.lastIndex) {
        val nextHeight = itemHeights[index + 1].coerceAtLeast(1)
        val threshold = (draggedHeight + nextHeight) / 2f + spacingPx
        if (offset > threshold) {
            val step = (nextHeight + spacingPx).toFloat()
            offset -= step
            deltaSum -= step
            index += 1
        } else {
            break
        }
    }

    if (index == draggedIndex) {
        while (index > 0) {
            val prevHeight = itemHeights[index - 1].coerceAtLeast(1)
            val threshold = -((draggedHeight + prevHeight) / 2f + spacingPx)
            if (offset < threshold) {
                val step = (prevHeight + spacingPx).toFloat()
                offset += step
                deltaSum += step
                index -= 1
            } else {
                break
            }
        }
    }

    return if (index == draggedIndex) null else DragSwap(newIndex = index, offsetDelta = deltaSum)
}

/** 计算拖拽靠近视口上下边缘时的自动滚动像素步长。 */
fun computeEdgeScrollDelta(
    pointerYInViewport: Float,
    viewportHeight: Float,
    edgeZonePx: Float,
    maxSpeedPx: Float
): Float {
    if (viewportHeight <= 0f || edgeZonePx <= 0f || maxSpeedPx <= 0f) return 0f
    return when {
        pointerYInViewport < edgeZonePx -> {
            val ratio = ((edgeZonePx - pointerYInViewport) / edgeZonePx).coerceIn(0f, 1f)
            -maxSpeedPx * ratio
        }
        pointerYInViewport > viewportHeight - edgeZonePx -> {
            val ratio = ((pointerYInViewport - (viewportHeight - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1f)
            maxSpeedPx * ratio
        }
        else -> 0f
    }
}

/** 将服务端排序错误转换为面向家长的提示文案，并标识是否为并发集合变化冲突。 */
fun formatSortSubmitError(rawMessage: String?): Pair<String, Boolean> {
    val msg = rawMessage.orEmpty()
    return when {
        msg.contains("Task list changed", ignoreCase = true) ->
            "任务列表已变化，请刷新后重新排序" to true
        msg.contains("Only today or future", ignoreCase = true) ->
            "仅支持调整今天及未来的任务顺序" to false
        msg.contains("Only parents", ignoreCase = true) ->
            "仅家长账号可以调整任务顺序" to false
        msg.contains("Child is outside current family", ignoreCase = true) ->
            "只能调整当前家庭孩子的任务顺序" to false
        msg.isNotBlank() -> msg to false
        else -> "排序保存失败，请重试" to false
    }
}
