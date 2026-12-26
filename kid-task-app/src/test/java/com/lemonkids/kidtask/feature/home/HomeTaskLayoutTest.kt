package com.lemonkids.kidtask.feature.home

import com.lemonkids.kidtask.ui.components.TaskUiItem
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTaskLayoutTest {
    @Test
    fun ordersPendingAndCompletedByParentSortOrderRegardlessOfCategory() {
        val tasks = listOf(
            task("p2", "阅读", "PENDING", sortOrder = 2),
            task("d1", "运动", "VERIFIED", sortOrder = 1),
            task("p0", "数学", "PENDING", sortOrder = 0),
            task("d0", "阅读", "DONE", sortOrder = 0),
            task("e1", "运动", "EXPIRED", sortOrder = 1)
        )

        val layout = buildHomeTaskLayout(tasks)

        assertEquals(listOf("p0", "e1", "p2"), layout.pending.map { it.id })
        assertEquals(listOf("d0", "d1"), layout.completed.map { it.id })
        assertEquals(40, layout.progressPercent)
    }

    @Test
    fun emptyTasksHaveZeroProgress() {
        val layout = buildHomeTaskLayout(emptyList())
        assertEquals(0, layout.progressPercent)
        assertEquals(emptyList<TaskUiItem>(), layout.pending)
        assertEquals(emptyList<TaskUiItem>(), layout.completed)
    }

    @Test
    fun fallsBackToDueTimeThenCreatedAtThenIdWhenSortOrderTies() {
        val tasks = listOf(
            task("id-b", "阅读", "PENDING", sortOrder = 0, dueTime = null, createdAt = "2026-12-24T08:00:00Z"),
            task("id-a", "运动", "PENDING", sortOrder = 0, dueTime = "   ", createdAt = "2026-12-24T08:00:00Z"),
            task("later-created", "运动", "PENDING", sortOrder = 0, dueTime = null, createdAt = "2026-12-24T09:00:00Z"),
            task("due-late", "阅读", "PENDING", sortOrder = 0, dueTime = "18:00", createdAt = "2026-12-24T07:00:00Z"),
            task("due-early", "数学", "PENDING", sortOrder = 0, dueTime = "08:30", createdAt = "2026-12-24T10:00:00Z"),
            task("sorted-first", "语文", "PENDING", sortOrder = -1, dueTime = null, createdAt = "2026-12-24T12:00:00Z")
        )

        val layout = buildHomeTaskLayout(tasks)

        assertEquals(
            listOf("sorted-first", "due-early", "due-late", "id-a", "id-b", "later-created"),
            layout.pending.map { it.id }
        )
    }

    @Test
    fun keepsDeterministicOrderAcrossInputPermutations() {
        val a = task("a", "阅读", "PENDING", sortOrder = 1, dueTime = "09:00", createdAt = "2026-12-24T08:00:00Z")
        val b = task("b", "运动", "PENDING", sortOrder = 0, dueTime = null, createdAt = "2026-12-24T09:00:00Z")
        val c = task("c", "语文", "DONE", sortOrder = 2, dueTime = "07:00", createdAt = "2026-12-24T07:00:00Z")
        val d = task("d", "数学", "VERIFIED", sortOrder = 0, dueTime = null, createdAt = "2026-12-24T08:00:00Z")

        val forward = buildHomeTaskLayout(listOf(a, b, c, d))
        val reversed = buildHomeTaskLayout(listOf(d, c, b, a))

        assertEquals(listOf("b", "a"), forward.pending.map { it.id })
        assertEquals(listOf("d", "c"), forward.completed.map { it.id })
        assertEquals(forward, reversed)
    }

    private fun task(
        id: String,
        category: String,
        status: String,
        sortOrder: Int = 0,
        dueTime: String? = null,
        createdAt: String = ""
    ) = TaskUiItem(
        id = id,
        title = id,
        status = status,
        category = category,
        dueTime = dueTime,
        rewardPoints = 1,
        penaltyPoints = 0,
        sortOrder = sortOrder,
        createdAt = createdAt
    )
}
