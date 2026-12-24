package com.lemonkids.kidtask.feature.home

import com.lemonkids.kidtask.ui.components.TaskUiItem
import com.lemonkids.shared.model.Task
import com.lemonkids.shared.model.TaskStatus

/** 首页展示派生数据；只重排 UI，不改变仓库中的任务状态。 */
data class HomeTaskLayout(
    val pending: List<TaskUiItem>,
    val completed: List<TaskUiItem>,
    val progressPercent: Int
)

fun isCompletedTaskStatus(status: String): Boolean =
    status == "DONE" || status == "VERIFIED"

fun isCompletedTaskStatus(status: TaskStatus): Boolean =
    status == TaskStatus.DONE || status == TaskStatus.VERIFIED

/**
 * 统一任务展示顺序比较器（供首页、日历页及未来计划页日期组内共同复用）：
 * 待办在前、已完成（DONE / VERIFIED）在后；组内按家长端提交的 sortOrder 升序；
 * 同序值/未排序兜底：有 dueTime 在前并按 dueTime 升序 → createdAt 升序 → id 升序。
 */
fun <T> parentTaskOrderComparator(
    isCompleted: (T) -> Boolean,
    sortOrder: (T) -> Int,
    dueTime: (T) -> String?,
    createdAt: (T) -> String,
    id: (T) -> String
): Comparator<T> = compareBy<T>(
    { isCompleted(it) },
    { sortOrder(it) },
    { dueTime(it).isNullOrBlank() },
    { dueTime(it)?.takeIf { time -> time.isNotBlank() } ?: "" },
    { createdAt(it) },
    { id(it) }
)

val taskUiItemParentOrderComparator: Comparator<TaskUiItem> = parentTaskOrderComparator(
    isCompleted = { isCompletedTaskStatus(it.status) },
    sortOrder = { it.sortOrder },
    dueTime = { it.dueTime },
    createdAt = { it.createdAt },
    id = { it.id }
)

val taskParentOrderComparator: Comparator<Task> = parentTaskOrderComparator(
    isCompleted = { isCompletedTaskStatus(it.status) },
    sortOrder = { it.sortOrder },
    dueTime = { it.dueTime },
    createdAt = { it.createdAt },
    id = { it.id }
)

fun sortTaskUiItemsByParentOrder(tasks: List<TaskUiItem>): List<TaskUiItem> =
    tasks.sortedWith(taskUiItemParentOrderComparator)

fun sortTasksByParentOrder(tasks: List<Task>): List<Task> =
    tasks.sortedWith(taskParentOrderComparator)

fun buildHomeTaskLayout(tasks: List<TaskUiItem>): HomeTaskLayout {
    val sorted = sortTaskUiItemsByParentOrder(tasks)
    val (completed, pending) = sorted.partition { isCompletedTaskStatus(it.status) }
    return HomeTaskLayout(
        pending = pending,
        completed = completed,
        progressPercent = if (tasks.isEmpty()) 0 else completed.size * 100 / tasks.size
    )
}
