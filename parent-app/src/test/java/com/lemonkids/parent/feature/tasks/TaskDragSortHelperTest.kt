package com.lemonkids.parent.feature.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskDragSortHelperTest {

    private fun task(
        id: String,
        childId: String = "c1",
        dueDate: String = "2026-12-24",
        sortOrder: Int = 0,
        createdAt: String = "2026-12-24T01:00:00Z",
        categoryName: String = "学习"
    ) = TaskUiItem(
        id = id,
        title = "任务$id",
        status = "PENDING",
        category = categoryName,
        rewardPoints = 5,
        dueDate = dueDate,
        childId = childId,
        categoryName = categoryName,
        sortOrder = sortOrder,
        createdAt = createdAt
    )

    @Test
    fun displayTaskCategoryMapsOtherAndBlankToDefault() {
        assertEquals("默认", displayTaskCategory("other"))
        assertEquals("默认", displayTaskCategory(""))
        assertEquals("默认", displayTaskCategory("   "))
        assertEquals("阅读", displayTaskCategory("阅读"))
        assertEquals("运动", displayTaskCategory(" 运动 "))
    }

    @Test
    fun sortTasksForDisplayOrdersBySortOrderThenCreatedAtThenId() {
        val sorted = sortTasksForDisplay(
            listOf(
                task("b", sortOrder = 1, createdAt = "2026-12-24T02:00:00Z"),
                task("a2", sortOrder = 0, createdAt = "2026-12-24T01:00:00Z"),
                task("a1", sortOrder = 0, createdAt = "2026-12-24T01:00:00Z"),
                task("a0", sortOrder = 0, createdAt = "2026-12-24T00:30:00Z")
            )
        )
        assertEquals(listOf("a0", "a1", "a2", "b"), sorted.map { it.id })
    }

    @Test
    fun canEnterSortModeRequiresAtLeastTwoTasksForSameChildOnToday() {
        val singlePerChild = listOf(
            task("t1", childId = "c1", dueDate = "2026-12-24"),
            task("t2", childId = "c2", dueDate = "2026-12-24"),
            task("t3", childId = "c1", dueDate = "2026-12-25")
        )
        assertFalse(canEnterSortMode(singlePerChild, "2026-12-24"))

        val twoForOneChild = singlePerChild + task("t4", childId = "c1", dueDate = "2026-12-24")
        assertTrue(canEnterSortMode(twoForOneChild, "2026-12-24"))
    }

    @Test
    fun isSortableDueDateAndCanEnterSortModeOnDateRejectPastDates() {
        assertFalse(isSortableDueDate("2026-12-23", "2026-12-24"))
        assertTrue(isSortableDueDate("2026-12-24", "2026-12-24"))
        assertTrue(isSortableDueDate("2026-12-25", "2026-12-24"))
        assertFalse(isSortableDueDate("invalid-date", "2026-12-24"))

        val pastTasks = listOf(
            task("p1", dueDate = "2026-12-23"),
            task("p2", dueDate = "2026-12-23")
        )
        assertFalse(canEnterSortModeOnDate(pastTasks, "2026-12-23", "2026-12-24"))

        val futureTasks = listOf(
            task("f1", dueDate = "2026-12-26"),
            task("f2", dueDate = "2026-12-26")
        )
        assertTrue(canEnterSortModeOnDate(futureTasks, "2026-12-26", "2026-12-24"))
    }

    @Test
    fun moveItemAndChangedChildOrdersWorkCorrectly() {
        assertEquals(listOf("b", "c", "a"), moveItem(listOf("a", "b", "c"), 0, 2))
        assertEquals(listOf("c", "a", "b"), moveItem(listOf("a", "b", "c"), 2, 0))
        assertEquals(listOf("a", "b", "c"), moveItem(listOf("a", "b", "c"), 0, 5))

        val baseline = mapOf("c1" to listOf("a", "b"), "c2" to listOf("x", "y"))
        val draft = mapOf("c1" to listOf("a", "b"), "c2" to listOf("y", "x"))
        assertEquals(listOf("c2" to listOf("y", "x")), changedChildOrders(baseline, draft))
    }

    @Test
    fun applyChildSortDraftAppendsUnknownTasksAtEnd() {
        val items = listOf(
            task("a", sortOrder = 0),
            task("b", sortOrder = 1),
            task("c", sortOrder = 2)
        )
        val ordered = applyChildSortDraft(items, listOf("b", "a"))
        assertEquals(listOf("b", "a", "c"), ordered.map { it.id })
    }

    @Test
    fun computeDragSwapHandlesEqualAndVariableHeightsWithoutOscillation() {
        // 等高三项：100px，间距 10px
        val equalHeights = listOf(100, 100, 100)
        assertNull(computeDragSwap(0, 80f, equalHeights, 10))
        val downOne = computeDragSwap(0, 115f, equalHeights, 10)
        assertNotNull(downOne)
        assertEquals(1, downOne!!.newIndex)
        assertEquals(-110f, downOne.offsetDelta, 0.01f)

        // 变高三项：向上/向下跨两项时保持使用被拖动项自身高度（80px）
        val downHeights = listOf(80, 100, 120)
        val downTwo = computeDragSwap(0, 260f, downHeights, 10)
        assertNotNull(downTwo)
        assertEquals(2, downTwo!!.newIndex)
        assertEquals(-240f, downTwo.offsetDelta, 0.01f)

        val upHeights = listOf(100, 120, 80)
        val upTwo = computeDragSwap(2, -260f, upHeights, 10)
        assertNotNull(upTwo)
        assertEquals(0, upTwo!!.newIndex)
        assertEquals(240f, upTwo.offsetDelta, 0.01f)
    }

    @Test
    fun computeEdgeScrollDeltaRespondsOnlyInsideEdgeZones() {
        assertEquals(0f, computeEdgeScrollDelta(200f, 600f, 72f, 18f), 0.01f)
        assertEquals(-18f, computeEdgeScrollDelta(0f, 600f, 72f, 18f), 0.01f)
        assertEquals(9f, computeEdgeScrollDelta(564f, 600f, 72f, 18f), 0.01f)
        assertEquals(18f, computeEdgeScrollDelta(620f, 600f, 72f, 18f), 0.01f)
    }

    @Test
    fun formatSortSubmitErrorFlagsConcurrentConflict() {
        val (msg, isConflict) = formatSortSubmitError("Task list changed, please refresh and reorder again")
        assertTrue(isConflict)
        assertEquals("任务列表已变化，请刷新后重新排序", msg)

        val (permMsg, permConflict) = formatSortSubmitError("Only parents can reorder tasks")
        assertFalse(permConflict)
        assertEquals("仅家长账号可以调整任务顺序", permMsg)
    }
}
