package com.lemonkids.kidliteracy.ui.components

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
import com.lemonkids.kidliteracy.feature.home.LiteracyCharacterGroup
import com.lemonkids.kidliteracy.feature.home.LiteracyGroupType
import com.lemonkids.kidliteracy.feature.home.sampleZootopiaVictorySnapshot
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
class ZootopiaVictoryCelebrationTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun victoryOverlayDisplaysFourDistrictsStampAndTwoBottomButtonsWithCloseStayingHere() {
        var goHomeClicks = 0
        var stayHereClicks = 0
        compose.mainClock.autoAdvance = false

        compose.setContent {
            LemonLiteracyTheme {
                ZootopiaVictoryCelebrationOverlay(
                    childName = "乐乐",
                    snapshot = sampleZootopiaVictorySnapshot(),
                    onGoHome = { goHomeClicks++ },
                    onStayHere = { stayHereClicks++ },
                    enableSoundByDefault = false
                )
            }
        }

        // 推进完整 5 幕时间轴（> 3 秒）
        compose.mainClock.advanceTimeBy(3_500L)
        compose.waitForIdle()

        compose.onNodeWithTag("zootopia-victory-overlay").assertIsDisplayed()
        compose.onNodeWithTag("victory-title").assertIsDisplayed()
        compose.onNodeWithText("太棒啦，乐乐小警官！").assertIsDisplayed()
        compose.onNodeWithText("今日 4 组共 24 个汉字全部完整认完！").assertIsDisplayed()
        compose.onNodeWithTag("victory-district-0").assertIsDisplayed()
        compose.onNodeWithTag("victory-district-1").assertIsDisplayed()
        compose.onNodeWithTag("victory-district-2").assertIsDisplayed()
        compose.onNodeWithTag("victory-district-3").assertIsDisplayed()
        compose.onNodeWithTag("victory-stamp").assertIsDisplayed()
        compose.onNodeWithText("荣耀结案").assertIsDisplayed()

        // 验证底部已取消第三枚次级文字按钮「留在今日认字页自由回看 →」
        compose.onNodeWithText("留在今日认字页自由回看 →").assertDoesNotExist()
        compose.onNodeWithTag("victory-stay-button").assertDoesNotExist()

        // 点击彩蛋英雄台会切换到动物城趣味夸奖文案
        compose.onNodeWithTag("victory-hero-stage").performClick()
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        compose.onNodeWithText("尼克：小警官今天太厉害了，请你吃一根红爪爪冰棍！🐾").assertIsDisplayed()

        // 点击「再看一遍」重新触发时间轴
        compose.onNodeWithTag("victory-replay-button").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(3_200L)
        compose.waitForIdle()

        // 点击静音开关、「凯旋回首页」大按钮与右上角关闭按钮（触发 onStayHere）
        compose.onNodeWithTag("victory-mute-button").assertIsDisplayed().performClick()
        compose.onNodeWithTag("victory-home-button").assertIsDisplayed().performClick()
        compose.onNodeWithTag("victory-close-button").assertIsDisplayed().performClick()

        assertEquals(1, goHomeClicks)
        assertEquals(1, stayHereClicks)
    }

    @Test
    fun homeScreenExposesReplayVictoryEntryOnlyWhenAllTasksCompleted() {
        val completedGroup = LiteracyCharacterGroup(
            type = LiteracyGroupType.TO_LEARN,
            groupNumber = 1,
            characters = listOf("春", "风"),
            learningCharacters = listOf(
                ChildLiteracyCharacter(id = "p-0", childId = "c-1", character = "春"),
                ChildLiteracyCharacter(id = "p-1", childId = "c-1", character = "风")
            ),
            completedCharacterIds = setOf("p-0", "p-1")
        )
        var homeReplayClicks = 0

        compose.setContent {
            LemonLiteracyTheme {
                HomeHubScreen(
                    childName = "乐乐",
                    avatarUrl = null,
                    groups = listOf(completedGroup),
                    practiceProgress = emptyMap(),
                    isTaskCharacterCompleted = { true },
                    knownLibraryCount = 88,
                    onStartStudy = {},
                    onKnown = {},
                    onPending = {},
                    onLibrary = {},
                    onHelped = {},
                    onParentPasses = {},
                    onGenerateLiteracyTasks = {},
                    onReplayVictory = { homeReplayClicks++ }
                )
            }
        }
        compose.onNodeWithTag("home-replay-victory-button").assertIsDisplayed().performClick()
        assertEquals(1, homeReplayClicks)
    }

    @Test
    fun homeScreenHidesReplayVictoryEntryWhenIncomplete() {
        val incompleteGroup = LiteracyCharacterGroup(
            type = LiteracyGroupType.TO_LEARN,
            groupNumber = 1,
            characters = listOf("春", "风"),
            learningCharacters = listOf(
                ChildLiteracyCharacter(id = "p-0", childId = "c-1", character = "春"),
                ChildLiteracyCharacter(id = "p-1", childId = "c-1", character = "风")
            ),
            completedCharacterIds = setOf("p-0")
        )

        compose.setContent {
            LemonLiteracyTheme {
                HomeHubScreen(
                    childName = "乐乐",
                    avatarUrl = null,
                    groups = listOf(incompleteGroup),
                    practiceProgress = emptyMap(),
                    isTaskCharacterCompleted = { it == "p-0" },
                    knownLibraryCount = 88,
                    onStartStudy = {},
                    onKnown = {},
                    onPending = {},
                    onLibrary = {},
                    onHelped = {},
                    onParentPasses = {},
                    onGenerateLiteracyTasks = {},
                    onReplayVictory = {}
                )
            }
        }
        compose.onNodeWithTag("home-replay-victory-button").assertDoesNotExist()
    }

    @Test
    fun todayReadingScreenExposesReplayVictoryEntryWhenAllTasksCompleted() {
        val completedGroup = LiteracyCharacterGroup(
            type = LiteracyGroupType.TO_LEARN,
            groupNumber = 1,
            characters = listOf("春", "风"),
            learningCharacters = listOf(
                ChildLiteracyCharacter(id = "p-0", childId = "c-1", character = "春"),
                ChildLiteracyCharacter(id = "p-1", childId = "c-1", character = "风")
            ),
            completedCharacterIds = setOf("p-0", "p-1")
        )
        var studyReplayClicks = 0

        compose.setContent {
            LemonLiteracyTheme {
                TodayReadingScreen(
                    groups = listOf(completedGroup),
                    isLoading = false,
                    practiceProgress = emptyMap(),
                    isTaskCharacterCompleted = { true },
                    selectedCharacterId = "p-0",
                    onBack = {},
                    onRefresh = {},
                    onSelectCharacter = { _, _ -> },
                    stageContent = { modifier -> Box(modifier) { Text("舞台") } },
                    onReplayVictory = { studyReplayClicks++ }
                )
            }
        }
        compose.onNodeWithTag("study-replay-victory-button").assertIsDisplayed().performClick()
        assertEquals(1, studyReplayClicks)
    }

    @Test
    fun todayReadingScreenHidesReplayVictoryEntryWhenIncomplete() {
        val incompleteGroup = LiteracyCharacterGroup(
            type = LiteracyGroupType.TO_LEARN,
            groupNumber = 1,
            characters = listOf("春", "风"),
            learningCharacters = listOf(
                ChildLiteracyCharacter(id = "p-0", childId = "c-1", character = "春"),
                ChildLiteracyCharacter(id = "p-1", childId = "c-1", character = "风")
            ),
            completedCharacterIds = setOf("p-0")
        )

        compose.setContent {
            LemonLiteracyTheme {
                TodayReadingScreen(
                    groups = listOf(incompleteGroup),
                    isLoading = false,
                    practiceProgress = emptyMap(),
                    isTaskCharacterCompleted = { it == "p-0" },
                    selectedCharacterId = "p-0",
                    onBack = {},
                    onRefresh = {},
                    onSelectCharacter = { _, _ -> },
                    stageContent = { modifier -> Box(modifier) { Text("舞台") } },
                    onReplayVictory = {}
                )
            }
        }
        compose.onNodeWithTag("study-replay-victory-button").assertDoesNotExist()
    }
}
