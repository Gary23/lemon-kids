package com.lemonkids.kidliteracy.feature.recognized

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import com.lemonkids.kidliteracy.GenerateLiteracyTasksDialog
import com.lemonkids.kidliteracy.LiteracySaveDestination
import com.lemonkids.kidliteracy.feature.reading.GeneratedLiteracyExample
import com.lemonkids.kidliteracy.feature.reading.GeneratedLiteracyTask
import com.lemonkids.kidliteracy.feature.reading.LiteracyTasksPreview
import com.lemonkids.kidliteracy.feature.reading.SavedLiteracyTasks
import com.lemonkids.kidliteracy.ui.theme.LemonLiteracyTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1280dp-h800dp-land")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecognizedDateSelectorTest {
    @get:Rule
    val compose = createComposeRule()

    private fun samplePreview() = LiteracyTasksPreview(
        tasks = listOf(
            GeneratedLiteracyTask(
                character = "春",
                words = listOf(GeneratedLiteracyExample("春天")),
                sentence = GeneratedLiteracyExample("春天来了")
            )
        ),
        knownCharacters = emptyList(),
        skippedExistingCharacters = emptyList(),
        skippedRecognizedCharacters = emptyList()
    )

    @Test
    fun recentDateOptionsCoverTodayAndSevenDaysPriorInOrder() {
        val today = LocalDate.of(2026, 12, 6)
        val options = recentRecognizedDateOptions(today)

        assertEquals(8, options.size)
        assertEquals("今天", options.first().label)
        assertEquals(today, options.first().date)
        assertEquals("前1天", options[1].label)
        assertEquals(LocalDate.of(2026, 12, 5), options[1].date)
        assertEquals("前7天", options.last().label)
        assertEquals(LocalDate.of(2026, 11, 29), options.last().date)
    }

    @Test
    fun formatRecognizedDateConvertsUtcOffsetToChinaDate() {
        assertEquals("2026-12-05", formatRecognizedDateInChina("2026-12-04T16:00:00Z"))
        assertEquals("2026-12-03", formatRecognizedDateInChina("2026-12-03T12:00:00+08:00"))
        assertEquals("2026-12-01", formatRecognizedDateInChina("2026-12-01"))
        assertEquals("未知日期", formatRecognizedDateInChina(null))
    }

    @Test
    fun smartAddDialogDefaultsToTodayAndSubmitsSelectedHistoricalDate() {
        val savedCalls = mutableListOf<Pair<LiteracySaveDestination, LocalDate>>()
        val today = chinaTodayDate()

        compose.setContent {
            LemonLiteracyTheme {
                GenerateLiteracyTasksDialog(
                    onDismiss = {},
                    onPreview = { Result.success(samplePreview()) },
                    onSave = { destination, _, _, recognizedDate ->
                        savedCalls += destination to recognizedDate
                        Result.success(
                            SavedLiteracyTasks(
                                createdCharacters = listOf("春"),
                                knownCharacters = emptyList(),
                                skippedExistingCharacters = emptyList(),
                                skippedRecognizedCharacters = emptyList()
                            )
                        )
                    },
                    helpedCharacter = "春"
                )
            }
        }

        compose.waitForIdle()
        compose.onNode(hasScrollToKeyAction()).performScrollToKey("recognized-date-selector")
        compose.onNodeWithText("收录日期").assertIsDisplayed()
        compose.onNodeWithTag("recognized-date-option-0")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        compose.onNodeWithTag("recognized-date-option-7").assertIsDisplayed()

        compose.onNodeWithTag("recognized-date-option-2").performClick()
        compose.onNodeWithTag("recognized-date-option-2")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))

        compose.onNode(hasScrollToKeyAction()).performScrollToKey("literacy-dialog-actions")
        compose.onNodeWithText("确认并添加到已认识").performClick()
        compose.waitForIdle()

        assertEquals(
            listOf(LiteracySaveDestination.RECOGNIZED to today.minusDays(2)),
            savedCalls
        )
    }

    @Test
    fun smartAddDialogAllowsBothPendingAndRecognizedWithSelectedDate() {
        val savedCalls = mutableListOf<Pair<LiteracySaveDestination, LocalDate>>()
        val today = chinaTodayDate()

        compose.setContent {
            LemonLiteracyTheme {
                GenerateLiteracyTasksDialog(
                    onDismiss = {},
                    onPreview = { Result.success(samplePreview()) },
                    onSave = { destination, _, _, recognizedDate ->
                        savedCalls += destination to recognizedDate
                        Result.success(
                            SavedLiteracyTasks(
                                createdCharacters = listOf("春"),
                                knownCharacters = emptyList(),
                                skippedExistingCharacters = emptyList(),
                                skippedRecognizedCharacters = emptyList()
                            )
                        )
                    }
                )
            }
        }

        compose.onNodeWithText("要添加的汉字").performTextInput("春")
        compose.onNodeWithText("生成内容").performClick()
        compose.waitForIdle()

        compose.onNode(hasScrollToKeyAction()).performScrollToKey("recognized-date-selector")
        compose.onNodeWithText("添加到已认识的日期").assertIsDisplayed()
        compose.onNodeWithText("所选日期仅对「添加到已认识」生效，「添加到待认识」不受影响")
            .assertIsDisplayed()
        compose.onNodeWithTag("recognized-date-option-4").performClick()
        compose.onNode(hasScrollToKeyAction()).performScrollToKey("literacy-dialog-actions")
        compose.onNodeWithText("添加到已认识").performClick()
        compose.waitForIdle()

        assertEquals(
            listOf(LiteracySaveDestination.RECOGNIZED to today.minusDays(4)),
            savedCalls
        )
    }

    @Test
    fun smartAddShowsPendingHintAndPassesSelectedDateOnlyToRecognized() {
        val savedCalls = mutableListOf<Pair<LiteracySaveDestination, LocalDate>>()
        val today = chinaTodayDate()

        compose.setContent {
            LemonLiteracyTheme {
                RecognizedDateSelector(
                    selectedDate = today.minusDays(3),
                    onSelectDate = {},
                    enabled = true,
                    showPendingHint = true,
                    today = today
                )
            }
        }

        compose.onNodeWithText("添加到已认识的日期").assertIsDisplayed()
        compose.onNodeWithText("所选日期仅对「添加到已认识」生效，「添加到待认识」不受影响")
            .assertIsDisplayed()
        compose.onNodeWithTag("recognized-date-option-3")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        assertEquals(0, savedCalls.size)
    }
}
