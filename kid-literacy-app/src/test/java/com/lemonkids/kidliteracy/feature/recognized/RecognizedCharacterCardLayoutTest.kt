package com.lemonkids.kidliteracy.feature.recognized

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.lemonkids.kidliteracy.RecognizedCharacterCard
import com.lemonkids.kidliteracy.recognizedGridColumns
import com.lemonkids.kidliteracy.ui.theme.LemonLiteracyTheme
import com.lemonkids.shared.model.RecognizedCharacter
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h400dp-land")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecognizedCharacterCardLayoutTest {
    @get:Rule val compose = createComposeRule()
    private val card = RecognizedCharacter(id = "r", character = "春")

    @Test fun narrowCardHasFourSeparateEdgeClickableTargetsAndInertGaps() {
        assertEquals(listOf(4, 3, 2, 1), listOf(860f, 640f, 440f, 439f).map { recognizedGridColumns(it, 1f) })
        assertEquals(2, recognizedGridColumns(900f, 1.8f))
        val clicks = mutableListOf<Int>()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                LemonLiteracyTheme {
                    Box(Modifier.width(172.dp).testTag("card")) {
                        RecognizedCharacterCard(card, false, false, true,
                            { clicks += 0 }, { clicks += 1 }, { clicks += 2 }, { clicks += 3 })
                    }
                }
            }
        }
        val root = compose.onNodeWithTag("card")
        val origin = root.fetchSemanticsNode().boundsInRoot.topLeft
        val bounds = listOf("details", "top", "archive", "pending").mapIndexed { i, tag ->
            val node = compose.onNodeWithTag("recognized-action-$tag-r")
            node.assertTextEquals(listOf("查看", "置顶", "存库", "待认识")[i])
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            node.performTouchInput { click(Offset(1f, 1f)); click(Offset(width - 2f, height - 2f)) }
            node.fetchSemanticsNode().boundsInRoot
        }
        assertTrue(bounds[0].right < bounds[1].left && bounds[0].bottom < bounds[2].top)
        root.performTouchInput {
            click(Offset((bounds[0].right + bounds[1].left) / 2, bounds[0].center.y) - origin)
            click(Offset(bounds[0].center.x, (bounds[0].bottom + bounds[2].top) / 2) - origin)
        }
        compose.runOnIdle { assertEquals(listOf(0, 0, 1, 1, 2, 2, 3, 3), clicks) }
    }

    @Test fun keyboardInputAndScrollReachActionsWhileCloseRemainsVisible() {
        var state by mutableStateOf(MoveDialogState("kid", card, 1))
        var closed = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                LemonLiteracyTheme {
                    MoveRecognizedToPendingDialog(state, { state = state.copy(draft = it) }, {}, {}, { closed = true })
                }
            }
        }
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(2)
        compose.onNodeWithTag("move-words").performClick().performTextInput("春天")
        list.performScrollToIndex(3)
        compose.onNodeWithTag("move-sentence").performClick().performTextInput("春天。")
        list.performScrollToIndex(5)
        compose.onNodeWithText("确认添加到待认识").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(MoveToPendingInitialDraft("春天", "春天。"), state.draft)
            assertTrue(closed)
        }
    }
}
