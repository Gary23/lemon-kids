package com.lemonkids.kidtask.feature.calendar

import com.lemonkids.kidtask.feature.home.buildHomeTaskLayout
import com.lemonkids.kidtask.ui.components.TaskUiItem
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class CalendarStateTest {
    @Test
    fun monthSelectionHandlesYearBoundaryAndReturnsToToday() {
        val today = LocalDate.of(2026, 12, 31)
        assertEquals(LocalDate.of(2027, 1, 1), selectedDateForMonth(YearMonth.of(2027, 1), today))
        assertEquals(today, selectedDateForMonth(YearMonth.of(2026, 12), today))
    }

    @Test
    fun selectingDateSynchronizesDisplayedMonth() {
        val state = CalendarUiState(year = 2026, month = 12, selectedDate = "2026-12-31")
            .withSelectedDate(LocalDate.of(2027, 2, 1))
        assertEquals(2027, state.year)
        assertEquals(2, state.month)
        assertEquals("2027-02-01", state.selectedDate)
    }

    @Test
    fun summaryUsesOnlyRealTaskStatusesAndEmptyDayIsEmpty() {
        assertEquals(DayTaskStatus.EMPTY, dayTaskSummary(emptyList()).status)
        val tasks = listOf(task("DONE"), task("VERIFIED"), task("PENDING"))
        assertEquals(DayTaskSummary(3, 2, 2), dayTaskSummary(tasks))
        assertEquals(DayTaskStatus.PENDING, dayTaskSummary(tasks).status)
        assertEquals(DayTaskStatus.COMPLETE, dayTaskSummary(tasks.take(2)).status)
    }

    @Test
    fun earnedStarsOnlyIncludeCompletedAndVerifiedRewards() {
        val tasks = listOf(task("DONE", 3), task("VERIFIED", 2), task("PENDING", 9), task("REJECTED", 7))
        assertEquals(DayTaskSummary(4, 2, 5), dayTaskSummary(tasks))
        assertEquals(DayTaskSummary(1, 1, 0), dayTaskSummary(listOf(task("DONE", 0))))
        assertEquals(DayTaskSummary(1, 0, 0), dayTaskSummary(listOf(task("PENDING", 4))))
    }

    @Test
    fun calendarDotUsesFutureAndEmptyDaysAsNeutral() {
        val today = LocalDate.of(2026, 9, 29)
        val partial = dayTaskSummary(listOf(task("DONE"), task("PENDING")))
        assertEquals(DayTaskStatus.PENDING, dayDisplayStatus(today, today, partial))
        assertEquals(DayTaskStatus.PENDING, dayDisplayStatus(today.minusDays(1), today, partial))
        assertEquals(DayTaskStatus.EMPTY, dayDisplayStatus(today.plusDays(1), today, partial))
        assertEquals(DayTaskStatus.EMPTY, dayDisplayStatus(today, today, dayTaskSummary(emptyList())))
        assertEquals(DayTaskStatus.COMPLETE, dayDisplayStatus(today, today, dayTaskSummary(listOf(task("DONE")))))
    }

    @Test
    fun taskOrderPlacesPendingBeforeCompletedAndFollowsParentSortOrderThenFallback() {
        val doneEarly = task("DONE").copy(sortOrder = 2, dueTime = "08:00", createdAt = "2026-12-24T08:00:00Z")
        val pendingLateTimeHigherOrder = task("PENDING").copy(sortOrder = 1, dueTime = "10:00", createdAt = "2026-12-24T07:00:00Z")
        val verifiedFirst = task("VERIFIED").copy(sortOrder = 0, dueTime = "09:00", createdAt = "2026-12-24T09:00:00Z")
        val rejectedFirst = task("REJECTED").copy(sortOrder = 0, dueTime = null, createdAt = "2026-12-24T10:00:00Z")
        val pendingTieDueA = task("PENDING_A").copy(status = "PENDING", sortOrder = 0, dueTime = null, createdAt = "2026-12-24T10:00:00Z")
        val pendingTieDueB = task("PENDING_B").copy(status = "PENDING", sortOrder = 0, dueTime = null, createdAt = "2026-12-24T09:00:00Z")
        val expected = listOf(pendingTieDueB, pendingTieDueA, rejectedFirst, pendingLateTimeHigherOrder, verifiedFirst, doneEarly)
        val inputA = listOf(doneEarly, pendingLateTimeHigherOrder, verifiedFirst, rejectedFirst, pendingTieDueA, pendingTieDueB)
        val inputB = inputA.reversed()

        assertEquals(expected, sortCalendarTasks(inputA))
        assertEquals(expected, sortCalendarTasks(inputB))

        val homeLayout = buildHomeTaskLayout(inputA)
        assertEquals(homeLayout.pending + homeLayout.completed, sortCalendarTasks(inputA))
    }

    @Test
    fun taskOrderFallsBackToDueTimeWhenAllSortOrdersAreZero() {
        val doneEarly = task("DONE").copy(dueTime = "08:00")
        val pendingLate = task("PENDING").copy(dueTime = "10:00")
        val verified = task("VERIFIED").copy(dueTime = "09:00")
        val rejected = task("REJECTED").copy(dueTime = null)
        val expected = listOf(pendingLate, rejected, doneEarly, verified)
        assertEquals(expected, sortCalendarTasks(listOf(doneEarly, pendingLate, verified, rejected)))
        assertEquals(expected, sortCalendarTasks(listOf(verified, rejected, doneEarly, pendingLate)))
    }

    private fun task(status: String, points: Int = 1) = TaskUiItem(
        id = status, title = status, status = status, category = "默认",
        dueTime = null, rewardPoints = points, penaltyPoints = 0
    )
}
