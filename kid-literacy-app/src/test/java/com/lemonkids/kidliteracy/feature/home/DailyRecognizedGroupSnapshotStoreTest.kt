package com.lemonkids.kidliteracy.feature.home

import android.app.Application
import android.content.Context
import com.lemonkids.shared.model.RecognizedCharacter
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DailyRecognizedGroupSnapshotStoreTest {
    private var today = LocalDate.of(2026, 12, 6)

    @Before
    fun setup() {
        today = LocalDate.of(2026, 12, 6)
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("lemonkids_daily_recognized_group_snapshot", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun sampleGroups(): List<LiteracyCharacterGroup> = listOf(
        LiteracyCharacterGroup(
            type = LiteracyGroupType.KNOWN,
            groupNumber = 1,
            recognizedDates = listOf(LocalDate.of(2026, 12, 5)),
            characters = listOf("春", "夏"),
            recognizedCharacters = listOf(
                RecognizedCharacter(id = "r1", character = "春"),
                RecognizedCharacter(id = "r2", character = "夏")
            ),
            recognizedCharacterRequiredReadings = 2
        ),
        LiteracyCharacterGroup(
            type = LiteracyGroupType.KNOWN,
            groupNumber = 2,
            recognizedDates = listOf(LocalDate.of(2026, 12, 4)),
            characters = listOf("秋"),
            recognizedCharacters = listOf(RecognizedCharacter(id = "r3", character = "秋")),
            recognizedCharacterRequiredReadings = 2
        )
    )

    @Test
    fun persistsWithinSameChinaDayAndExpiresNextDay() {
        val store = DailyRecognizedGroupSnapshotStore(RuntimeEnvironment.getApplication()) { today }
        store.replaceToday("child-1", sampleGroups(), preserveOrder = true)

        val loaded = store.getToday("child-1")
        assertEquals(2, loaded?.size)
        assertEquals(listOf("春", "夏"), loaded?.first()?.characters)
        // 旧快照中的 2 次要求在读取时应统一归一化为 1 次。
        assertEquals(listOf(1, 1), loaded?.map { it.recognizedCharacterRequiredReadings })
        assertTrue(store.preservesOrder("child-1"))

        today = LocalDate.of(2026, 12, 7)
        assertFalse(store.preservesOrder("child-1"))
        assertNull(store.getToday("child-1"))
    }

    @Test
    fun removeCharacterDropsArchivedCharacterWithoutRegroupingOthers() {
        val store = DailyRecognizedGroupSnapshotStore(RuntimeEnvironment.getApplication()) { today }
        store.replaceToday("child-1", sampleGroups())

        store.removeCharacter("child-1", "r1")
        val afterFirstRemoval = store.getToday("child-1")!!
        assertEquals(2, afterFirstRemoval.size)
        assertEquals(listOf("夏"), afterFirstRemoval[0].characters)
        assertEquals(listOf("秋"), afterFirstRemoval[1].characters)
        assertFalse(store.preservesOrder("child-1"))

        store.removeCharacter("child-1", "r3") { false }
        val afterSecondRemoval = store.getToday("child-1")!!
        assertEquals(1, afterSecondRemoval.size)
        assertEquals(listOf("夏"), afterSecondRemoval[0].characters)
        assertEquals(1, afterSecondRemoval[0].groupNumber)
        assertFalse(store.preservesOrder("child-1"))

        store.removeCharacter("child-1", "r2")
        assertNull(store.getToday("child-1"))
        assertFalse(store.preservesOrder("child-1"))
    }

    @Test
    fun matchingRemovalLocksOnlyWhenAlreadyLockedOrCompleteBeforeTrimming() {
        val store = DailyRecognizedGroupSnapshotStore(RuntimeEnvironment.getApplication()) { today }
        for (wasLocked in listOf(false, true)) {
            for (wasComplete in listOf(false, true)) {
                store.replaceToday("child-1", sampleGroups(), preserveOrder = wasLocked)
                val before = store.getToday("child-1")
                store.removeCharacter("child-1", "r1") { groups ->
                    assertEquals(before, groups)
                    wasComplete
                }
                assertEquals(wasLocked || wasComplete, store.preservesOrder("child-1"))
                assertEquals(listOf(listOf("夏"), listOf("秋")), store.getToday("child-1")?.map { it.characters })

                store.removeCharacter("child-1", "r3") { false }
                assertEquals(wasLocked || wasComplete, store.preservesOrder("child-1"))
                assertEquals(listOf(1), store.getToday("child-1")?.map { it.groupNumber })

                store.removeCharacter("child-1", "r2")
                assertFalse(store.preservesOrder("child-1"))
                assertNull(store.getToday("child-1"))
            }
        }
    }

    @Test
    fun absentIdDoesNotCheckProgressOrRewriteSnapshot() {
        val app = RuntimeEnvironment.getApplication()
        val store = DailyRecognizedGroupSnapshotStore(app) { today }
        val preferences = app.getSharedPreferences("lemonkids_daily_recognized_group_snapshot", Context.MODE_PRIVATE)
        for (wasLocked in listOf(false, true)) {
            store.replaceToday("child-1", sampleGroups(), preserveOrder = wasLocked)
            val before = preferences.getString("v1:child-1", null)
            store.removeCharacter("child-1", "absent") { error("未命中时不应判定完成态") }
            assertEquals(before, preferences.getString("v1:child-1", null))
            assertEquals(wasLocked, store.preservesOrder("child-1"))
        }
    }

    @Test
    fun trimmingAcrossMidnightKeepsOriginalSnapshotDate() {
        val store = DailyRecognizedGroupSnapshotStore(RuntimeEnvironment.getApplication()) { today }
        store.replaceToday("child-1", sampleGroups(), preserveOrder = true)

        store.removeCharacter("child-1", "r1") {
            today = today.plusDays(1)
            true
        }

        assertEquals(LocalDate.of(2026, 12, 7), today)
        assertFalse(store.preservesOrder("child-1"))
        assertNull(store.getToday("child-1"))
    }
}
