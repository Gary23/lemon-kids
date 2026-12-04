package com.lemonkids.kidliteracy.feature.home

import android.app.Application
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.lemonkids.kidliteracy.HomePageHeader
import com.lemonkids.kidliteracy.Lesson
import com.lemonkids.kidliteracy.LessonCard
import com.lemonkids.kidliteracy.ui.theme.LemonLiteracyTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
class HomeLessonCardLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun lesson(count: Int) = Lesson(
        title = "待认识的字",
        dateLabel = "12月5日",
        known = false,
        characters = List(count) { "字" },
        characterIds = List(count) { "id-$it" }
    )

    @Test
    fun refreshButtonShowsSpinnerWhileLoadingAndKeepsSize() {
        var loading by mutableStateOf(false)
        var clicks = 0
        compose.setContent {
            LemonLiteracyTheme {
                HomePageHeader(childName = "小明", isLoading = loading, onRefresh = { clicks++ })
            }
        }
        val idleBounds = compose.onNodeWithTag("home-refresh-button").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("home-refresh-loading").assertDoesNotExist()
        compose.onNodeWithTag("home-refresh-button").assertIsEnabled()

        compose.runOnIdle { loading = true }
        compose.waitForIdle()
        compose.onNodeWithTag("home-refresh-loading").assertExists()
        compose.onNodeWithTag("home-refresh-button").assertIsNotEnabled()
        val loadingBounds = compose.onNodeWithTag("home-refresh-button").fetchSemanticsNode().boundsInRoot
        assertEquals(idleBounds.width, loadingBounds.width, 0.5f)
        assertEquals(idleBounds.height, loadingBounds.height, 0.5f)

        // 加载中点击被禁用，不触发刷新回调。
        compose.onNodeWithTag("home-refresh-button").performClick()
        assertEquals(0, clicks)

        compose.runOnIdle { loading = false }
        compose.waitForIdle()
        compose.onNodeWithTag("home-refresh-loading").assertDoesNotExist()
        compose.onNodeWithTag("home-refresh-button").assertIsEnabled()
        compose.onNodeWithTag("home-refresh-button").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun cardWidthStaysFixedWhileCharactersWrapInside() {
        compose.setContent {
            LemonLiteracyTheme {
                Row(Modifier.fillMaxWidth()) {
                    LessonCard(lesson(6), onCharacterClick = {}, knownCornerIndex = 0,
                        modifier = Modifier.weight(1f).testTag("card-six"))
                    LessonCard(lesson(10), onCharacterClick = {}, knownCornerIndex = 0,
                        modifier = Modifier.weight(1f).testTag("card-ten"))
                }
            }
        }
        val six = compose.onNodeWithTag("card-six").fetchSemanticsNode().boundsInRoot
        val ten = compose.onNodeWithTag("card-ten").fetchSemanticsNode().boundsInRoot
        assertEquals(six.width, ten.width, 0.5f)

        // 第 7 个字换到第二行：y 严格大于第一行，x 回到行首附近。
        // 两张卡都有 lesson-character-0，用父卡标签限定到 10 字卡。
        val tenCard = compose.onNodeWithTag("card-ten")
        val first = tenCard.onChildren().filter(hasTestTag("lesson-character-0")).fetchSemanticsNodes().single().boundsInRoot
        val seventh = tenCard.onChildren().filter(hasTestTag("lesson-character-6")).fetchSemanticsNodes().single().boundsInRoot
        assertTrue("第 7 字应换行", seventh.top > first.bottom)
        assertTrue("换行后应回到行首", kotlin.math.abs(seventh.left - first.left) < 1f)
    }

    @Test
    fun tenCharacterCardKeepsTileTouchSizeAndClickIndexes() {
        val clicked = mutableListOf<Int>()
        compose.setContent {
            LemonLiteracyTheme {
                LessonCard(lesson(10), onCharacterClick = { clicked += it }, knownCornerIndex = 0,
                    modifier = Modifier.width(403.dp))
            }
        }
        val minTouchPx = with(compose.density) { 48.dp.toPx() }
        (0..9).forEach { index ->
            val tile = compose.onNodeWithTag("lesson-character-$index", useUnmergedTree = true)
            val bounds = tile.fetchSemanticsNode().boundsInRoot
            assertTrue("字格 $index 宽 ${bounds.width}", bounds.width >= minTouchPx)
            assertTrue("字格 $index 高 ${bounds.height}", bounds.height >= minTouchPx)
            tile.performClick()
        }
        assertEquals((0..9).toList(), clicked)
    }

    @Test
    fun eighteenCharacterCardWrapsIntoThreeRows() {
        compose.setContent {
            LemonLiteracyTheme {
                LessonCard(lesson(18), onCharacterClick = {}, knownCornerIndex = 0,
                    modifier = Modifier.width(403.dp))
            }
        }
        val row1 = compose.onNodeWithTag("lesson-character-0", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val row2 = compose.onNodeWithTag("lesson-character-6", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val row3 = compose.onNodeWithTag("lesson-character-12", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue(row2.top > row1.bottom)
        assertTrue(row3.top > row2.bottom)
        compose.onNodeWithTag("lesson-character-17", useUnmergedTree = true).assertIsDisplayed()
    }
}