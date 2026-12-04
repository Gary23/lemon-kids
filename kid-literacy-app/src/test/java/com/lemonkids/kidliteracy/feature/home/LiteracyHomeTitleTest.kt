package com.lemonkids.kidliteracy.feature.home

import com.lemonkids.shared.model.ChildLiteracyCharacter
import com.lemonkids.shared.model.RecognizedCharacter
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteracyHomeTitleTest {
    @Test
    fun recognizedReadingRequirementsFollowDisplayGroups() {
        val characters = (10 downTo 5).flatMap { day ->
            List(3) { index ->
                RecognizedCharacter(id = "$day-$index", character = "山",
                    recognizedAt = LocalDate.of(2026, 11, day).toString())
            }
        }

        val groups = characters.toKnownGroups()
        assertEquals(listOf(1, 2, 3), groups.map { it.groupNumber })
        assertEquals(listOf(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 9)), groups.first().recognizedDates)
        assertEquals(listOf(2, 2, 1), groups.map { it.recognizedCharacterRequiredReadings })
    }

    @Test
    fun pendingTitleUsesSnapshotDate() {
        val snapshot = DailyLiteracyTaskSnapshot(
            date = "2026-10-14",
            characters = listOf(ChildLiteracyCharacter(id = "a", character = "春"))
        )

        val group = snapshot.toLearningGroup().single()
        assertEquals(LocalDate.of(2026, 10, 14), group.taskDate)
        assertEquals("待认识的字", group.homeHeading())
        assertEquals("10月14日", group.homeDateLabel())
    }

    @Test
    fun invalidSnapshotDateDoesNotShowGroupNumber() {
        val group = DailyLiteracyTaskSnapshot(
            date = "invalid",
            characters = listOf(ChildLiteracyCharacter(id = "a", character = "春"))
        ).toLearningGroup().single()

        assertEquals(null, group.taskDate)
        assertEquals("待认识的字", group.homeHeading())
        assertEquals(null, group.homeDateLabel())
    }

    @Test
    fun recognizedTitleKeepsRecordedDates() {
        val group = LiteracyCharacterGroup(
            type = LiteracyGroupType.KNOWN,
            groupNumber = 2,
            recognizedDates = listOf(LocalDate.of(2026, 10, 12)),
            characters = listOf("山")
        )

        assertEquals("已认识的字", group.homeHeading())
        assertEquals("10月12日", group.homeDateLabel())
    }

    @Test
    fun recognizedDatesStayOnOneDateLineAcrossMonths() {
        val group = LiteracyCharacterGroup(
            type = LiteracyGroupType.KNOWN,
            groupNumber = 2,
            recognizedDates = listOf(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 9, 30)),
            characters = listOf("山")
        )

        assertEquals("已认识的字", group.homeHeading())
        assertEquals("10月1日 · 9月30日", group.homeDateLabel())
    }

    @Test
    fun recognizedGroupWithoutDateKeepsGroupFallback() {
        val group = LiteracyCharacterGroup(
            type = LiteracyGroupType.KNOWN,
            groupNumber = 3,
            characters = listOf("山")
        )

        assertEquals("已认识的字", group.homeHeading())
        assertEquals("第3组", group.homeDateLabel())
    }

    private fun recognizedOn(day: Int, count: Int) = List(count) { index ->
        RecognizedCharacter(
            id = "$day-$index",
            character = "山",
            recognizedAt = LocalDate.of(2026, 11, day).toString()
        )
    }

    @Test
    fun singleCharacterLimitSplitsEveryDayIntoItsOwnGroup() {
        val characters = (10 downTo 6).flatMap { day -> recognizedOn(day, 2) }

        val groups = characters.toKnownGroups(1)
        assertEquals(3, groups.size)
        assertTrue(groups.all { it.characters.size == 1 })
        // 上限 1 时相邻日期无法合并（1+1>1），余数字只能单独成组：
        // 11-10 的第 1、2 字各成一组，11-09 的第 1 字成第三组，其余截断。
        assertEquals(
            listOf(
                listOf(LocalDate.of(2026, 11, 10)),
                listOf(LocalDate.of(2026, 11, 10)),
                listOf(LocalDate.of(2026, 11, 9))
            ),
            groups.map { it.recognizedDates }
        )
        assertEquals(listOf(2, 2, 1), groups.map { it.recognizedCharacterRequiredReadings })
    }

    @Test
    fun fourCharacterLimitMergesAdjacentDaysWithinCap() {
        // 11-10 收 3 字、11-09 收 1 字：合计 4，恰好合并为一组。
        val characters = recognizedOn(10, 3) + recognizedOn(9, 1)

        val groups = characters.toKnownGroups(4)
        assertEquals(1, groups.size)
        assertEquals(4, groups.first().characters.size)
        assertEquals(
            listOf(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 9)),
            groups.first().recognizedDates
        )
    }

    @Test
    fun fourCharacterLimitSplitsOversizedDayAndCarriesRemainder() {
        // 11-10 收 6 字：先取 4 成组，余 2 必须与更早日期组合；11-09 收 3 字取 2 补齐，
        // 11-09 还剩 1 字独立成第三组。
        val characters = recognizedOn(10, 6) + recognizedOn(9, 3)

        val groups = characters.toKnownGroups(4)
        assertEquals(3, groups.size)
        assertEquals(4, groups[0].characters.size)
        assertEquals(listOf(LocalDate.of(2026, 11, 10)), groups[0].recognizedDates)
        assertEquals(4, groups[1].characters.size)
        assertEquals(
            listOf(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 9)),
            groups[1].recognizedDates
        )
        assertEquals(1, groups[2].characters.size)
        assertEquals(listOf(LocalDate.of(2026, 11, 9)), groups[2].recognizedDates)
    }

    @Test
    fun defaultSixLimitKeepsLegacySplitAndMergeRules() {
        val characters = (10 downTo 5).flatMap { day -> recognizedOn(day, 3) }

        val groups = characters.toKnownGroups(6)
        assertEquals(3, groups.size)
        assertTrue(groups.all { it.characters.size == 6 })
        assertEquals(
            listOf(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 9)),
            groups.first().recognizedDates
        )
        assertEquals(listOf(2, 2, 1), groups.map { it.recognizedCharacterRequiredReadings })
    }

    @Test
    fun eightCharacterLimitMergesTwoFourCharacterDays() {
        val characters = recognizedOn(10, 4) + recognizedOn(9, 4) + recognizedOn(8, 4)

        val groups = characters.toKnownGroups(8)
        assertEquals(2, groups.size)
        assertEquals(8, groups[0].characters.size)
        assertEquals(4, groups[1].characters.size)
        assertEquals(
            listOf(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 9)),
            groups[0].recognizedDates
        )
    }

    @Test
    fun twelveCharacterLimitSplitsLargeDayAndCombinesRemainder() {
        // 11-10 收 20 字：先取 12，余 8 与 11-09 的 5 字中的 4 字组合成第二组 12，
        // 11-09 还剩 1 字独立成第三组。
        val characters = recognizedOn(10, 20) + recognizedOn(9, 5)

        val groups = characters.toKnownGroups(12)
        assertEquals(3, groups.size)
        assertEquals(12, groups[0].characters.size)
        assertEquals(12, groups[1].characters.size)
        assertEquals(
            listOf(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 9)),
            groups[1].recognizedDates
        )
        assertEquals(1, groups[2].characters.size)
        assertEquals(listOf(LocalDate.of(2026, 11, 9)), groups[2].recognizedDates)
    }

    @Test
    fun ninetyNineCharacterLimitKeepsWholeDayInOneGroup() {
        val characters = recognizedOn(10, 99) + recognizedOn(9, 2)

        val groups = characters.toKnownGroups(99)
        assertEquals(2, groups.size)
        assertEquals(99, groups[0].characters.size)
        assertEquals(listOf(LocalDate.of(2026, 11, 10)), groups[0].recognizedDates)
        assertEquals(2, groups[1].characters.size)
    }

    @Test
    fun invalidLimitsFallBackToSixWithoutCrashOrLoop() {
        val characters = (10 downTo 5).flatMap { day -> recognizedOn(day, 3) }

        listOf(0, -3, 100).forEach { invalid ->
            val groups = characters.toKnownGroups(invalid)
            assertEquals("limit=$invalid", 3, groups.size)
            assertTrue("limit=$invalid", groups.all { it.characters.size == 6 })
            assertEquals("limit=$invalid", listOf(2, 2, 1), groups.map { it.recognizedCharacterRequiredReadings })
        }
    }

    @Test
    fun atMostThreeGroupsRegardlessOfLimit() {
        val characters = (10 downTo 1).flatMap { day -> recognizedOn(day, 1) }

        listOf(1, 2, 6, 99).forEach { limit ->
            val groups = characters.toKnownGroups(limit)
            assertTrue("limit=$limit size=${groups.size}", groups.size <= 3)
            assertEquals("limit=$limit", listOf(1, 2, 3).take(groups.size), groups.map { it.groupNumber })
        }
    }
}
