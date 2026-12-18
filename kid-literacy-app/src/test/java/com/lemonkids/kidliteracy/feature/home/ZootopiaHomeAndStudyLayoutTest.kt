package com.lemonkids.kidliteracy.feature.home

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.lemonkids.kidliteracy.HomeHubScreen
import com.lemonkids.kidliteracy.TodayReadingScreen
import com.lemonkids.kidliteracy.feature.reading.CloudReadingDecision
import com.lemonkids.kidliteracy.feature.reading.CloudReadingEvaluationResult
import com.lemonkids.kidliteracy.feature.reading.FocusedReadingStagePanel
import com.lemonkids.kidliteracy.feature.reading.ReadingStageItem
import com.lemonkids.kidliteracy.feature.reading.ReadingTarget
import com.lemonkids.kidliteracy.ui.theme.LemonLiteracyTheme
import com.lemonkids.shared.model.ChildLiteracyCharacter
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
class ZootopiaHomeAndStudyLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun pendingGroup8(): LiteracyCharacterGroup {
        val chars = listOf("春", "风", "花", "草", "树", "云", "雨", "雪")
        return LiteracyCharacterGroup(
            type = LiteracyGroupType.TO_LEARN,
            groupNumber = 1,
            characters = chars,
            learningCharacters = chars.mapIndexed { idx, ch ->
                ChildLiteracyCharacter(
                    id = "p-$idx",
                    childId = "child-1",
                    character = ch
                )
            }
        )
    }

    @Test
    fun homeHubDisplaysUnifiedEntriesWithoutBottomTabs() {
        var started = 0
        var smartAdded = 0
        compose.setContent {
            LemonLiteracyTheme {
                HomeHubScreen(
                    childName = "乐乐",
                    avatarUrl = null,
                    groups = listOf(pendingGroup8()),
                    practiceProgress = emptyMap(),
                    isTaskCharacterCompleted = { false },
                    knownLibraryCount = 128,
                    onStartStudy = { started++ },
                    onKnown = {},
                    onPending = {},
                    onLibrary = {},
                    onHelped = {},
                    onParentPasses = {},
                    onGenerateLiteracyTasks = { smartAdded++ }
                )
            }
        }
        compose.onNodeWithTag("home-main-study-entry").assertIsDisplayed().performClick()
        compose.onNodeWithTag("home-smart-add-button").assertIsDisplayed().performClick()
        compose.onNodeWithText("已认识的字").assertIsDisplayed()
        compose.onNodeWithText("待认识的字").assertIsDisplayed()
        compose.onNodeWithText("字库").assertIsDisplayed()
        compose.onNodeWithText("帮助过的内容").assertIsDisplayed()
        compose.onNodeWithText("通过记录").assertIsDisplayed()
        // 主入口不展示具体汉字
        compose.onNodeWithText("春").assertDoesNotExist()
        assertEquals(1, started)
        assertEquals(1, smartAdded)
    }

    @Test
    fun todayReadingSplitDisplaysFourByTwoTilesAndSelectsCharacter() {
        var selectedIdx = -1
        val group = pendingGroup8()
        compose.setContent {
            LemonLiteracyTheme {
                TodayReadingScreen(
                    groups = listOf(group),
                    isLoading = false,
                    practiceProgress = emptyMap(),
                    isTaskCharacterCompleted = { false },
                    selectedCharacterId = "p-2",
                    onBack = {},
                    onRefresh = {},
                    onSelectCharacter = { _, idx -> selectedIdx = idx },
                    stageContent = { modifier ->
                        Box(modifier) { Text("内嵌舞台") }
                    }
                )
            }
        }
        compose.onNodeWithText("内嵌舞台").assertIsDisplayed()
        compose.onNodeWithTag("study-tile-${group.type}-${group.groupNumber}-5").assertIsDisplayed().performClick()
        assertEquals(5, selectedIdx)
    }

    @Test
    fun focusedReadingStageAllowsSwitchingStepsAndNextBeforeReading() {
        val items = listOf(
            ReadingStageItem("char", "主字", "认单字", ReadingTarget("t-1", "character", "春"), 0, 3),
            ReadingStageItem("word-1", "词1", "读词语", ReadingTarget("t-1", "word", "春天", wordText = "春天"), 0, 1),
            ReadingStageItem("sent-1", "句子", "读句子", ReadingTarget("t-1", "sentence", "春天来了", sentenceText = "春天来了"), 0, 1)
        )
        compose.setContent {
            LemonLiteracyTheme {
                FocusedReadingStagePanel(
                    characterWord = "春",
                    items = items,
                    embedded = true,
                    onPointRead = { _, _, _ -> },
                    onStopPlayback = {},
                    onCorrectReadings = { _, inc -> inc },
                    onParentPass = { Result.success(Unit) },
                    onEvaluateAudio = { _, _, _ ->
                        CloudReadingEvaluationResult(
                            decision = CloudReadingDecision.PASS,
                            wrongCharacterIndexes = emptySet(),
                            recheckSegments = emptyList(),
                            userMessage = "读对啦"
                        )
                    }
                )
            }
        }

        // 未开始朗读时，直接点击「下一项 →」可切到「词1」；再点顶部「句子」可直接切换。
        compose.onNodeWithText("春").assertIsDisplayed()
        compose.onNodeWithText("下一项 →").assertIsDisplayed().performClick()
        compose.onNodeWithText("春天").assertIsDisplayed()
        compose.onNodeWithText("句子").assertIsDisplayed().performClick()
        compose.onNodeWithText("春天来了").assertIsDisplayed()
    }
}
