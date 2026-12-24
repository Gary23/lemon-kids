package com.lemonkids.kidtask.feature.plan

import com.lemonkids.kidtask.feature.calendar.sortCalendarTasks
import com.lemonkids.kidtask.feature.home.buildHomeTaskLayout
import com.lemonkids.kidtask.ui.components.TaskUiItem
import com.lemonkids.shared.model.Task
import com.lemonkids.shared.model.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class FuturePlanTest {
    @Test
    fun includesAllFutureDatesAndStatusesInDateOrder() {
        val today = LocalDate.of(2026, 9, 29)
        val groups = buildFutureDateGroups(
            listOf(
                task("far", "2027-01-01", TaskStatus.DONE),
                task("near", "2026-10-01", TaskStatus.PENDING),
                task("verified", "2026-10-01", TaskStatus.VERIFIED),
                task("today", "2026-09-29", TaskStatus.PENDING),
                task("invalid", "tomorrow", TaskStatus.PENDING)
            ), today
        )
        assertEquals(listOf("2026-10-01", "2027-01-01"), groups.map { it.date })
        assertEquals(listOf(TaskStatus.PENDING, TaskStatus.VERIFIED), groups[0].tasks.map { it.status })
        assertEquals(TaskStatus.DONE, groups[1].tasks.single().status)
    }

    @Test
    fun sortsFutureGroupTasksConsistentlyWithHomeAndCalendar() {
        val today = LocalDate.of(2026, 9, 29)
        val dayTasks = listOf(
            task("done-0", "2026-10-01", TaskStatus.DONE, sortOrder = 0, dueTime = "07:00", createdAt = "2026-09-29T07:00:00Z"),
            task("pending-2", "2026-10-01", TaskStatus.PENDING, sortOrder = 2, dueTime = "08:00", createdAt = "2026-09-29T08:00:00Z"),
            task("pending-tie-b", "2026-10-01", TaskStatus.PENDING, sortOrder = 1, dueTime = null, createdAt = "2026-09-29T09:00:00Z"),
            task("pending-tie-a", "2026-10-01", TaskStatus.PENDING, sortOrder = 1, dueTime = null, createdAt = "2026-09-29T09:00:00Z"),
            task("pending-tie-due", "2026-10-01", TaskStatus.PENDING, sortOrder = 1, dueTime = "19:00", createdAt = "2026-09-29T10:00:00Z"),
            task("pending-0", "2026-10-01", TaskStatus.PENDING, sortOrder = 0, dueTime = null, createdAt = "2026-09-29T11:00:00Z")
        )
        val groupIds = buildFutureDateGroups(dayTasks, today).single().tasks.map { it.id }

        val uiItems = dayTasks.map {
            TaskUiItem(
                id = it.id,
                title = it.title,
                status = it.status.name,
                category = it.category,
                dueDate = it.dueDate,
                dueTime = it.dueTime,
                rewardPoints = it.rewardPoints,
                penaltyPoints = it.penaltyPoints,
                sortOrder = it.sortOrder,
                createdAt = it.createdAt
            )
        }
        val homeLayout = buildHomeTaskLayout(uiItems)
        val homeIds = (homeLayout.pending + homeLayout.completed).map { it.id }
        val calendarIds = sortCalendarTasks(uiItems).map { it.id }

        val expected = listOf("pending-0", "pending-tie-due", "pending-tie-a", "pending-tie-b", "pending-2", "done-0")
        assertEquals(expected, groupIds)
        assertEquals(expected, homeIds)
        assertEquals(expected, calendarIds)
    }

    private fun task(
        id: String,
        date: String,
        status: TaskStatus,
        sortOrder: Int = 0,
        dueTime: String? = null,
        createdAt: String = ""
    ) = Task(
        id = id,
        title = id,
        dueDate = date,
        status = status,
        sortOrder = sortOrder,
        dueTime = dueTime,
        createdAt = createdAt
    )
}
