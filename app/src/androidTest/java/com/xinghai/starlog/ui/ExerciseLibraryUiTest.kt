package com.xinghai.starlog.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.ui.exercises.ExerciseLibraryBrowser
import com.xinghai.starlog.ui.exercises.ExerciseLibraryScreen
import com.xinghai.starlog.ui.theme.StarLogTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExerciseLibraryUiTest {
    @get:Rule val compose = createComposeRule()
    private val press = Exercise("press", "哑铃卧推", "胸部", "哑铃、训练凳", "")
    private val pushup = Exercise("pushup", "俯卧撑", "胸部", "徒手", "")
    private val row = Exercise("row", "绳索划船", "背部", "绳索器械", "")
    private val catalog = listOf(press, pushup, row)

    private fun show(restoration: StateRestorationTester? = null) {
        val content: @Composable () -> Unit = { StarLogTheme { ExerciseLibraryBrowser(catalog, {}, {}) } }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
    }

    @Test
    fun equipmentCategoryRowIsRemovedAndSearchStillMatchesEquipment() {
        show()
        compose.onNodeWithTag("library-equipment-哑铃").assertDoesNotExist()
        compose.onNodeWithTag("library-search").performTextInput("哑铃")
        compose.onNodeWithTag("library-search").performImeAction()
        compose.onNodeWithTag("library-exercise-press").assertIsDisplayed()
        compose.onNodeWithTag("library-exercise-pushup").assertDoesNotExist()
    }

    @Test
    fun muscleAndSearchFiltersSurviveRestoration() {
        val restoration = StateRestorationTester(compose)
        show(restoration)
        compose.onNodeWithTag("library-muscle-胸").performClick()
        compose.onNodeWithTag("library-search").performTextInput("哑铃")
        compose.onNodeWithTag("library-search").performImeAction()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("library-muscle-胸").assertIsSelected()
        compose.onNodeWithText("胸").assertIsDisplayed()
        compose.onNodeWithText("胸部").assertDoesNotExist()
        compose.onNodeWithTag("library-exercise-press").assertIsDisplayed()
        compose.onNodeWithTag("library-exercise-pushup").assertDoesNotExist()
    }

    @Test
    fun cardsHideEquipmentAndCenterNamesWhileDetailsAndCreateRemainReachable() {
        var detail: Exercise? = null
        var adds = 0
        compose.setContent { StarLogTheme { ExerciseLibraryBrowser(catalog, { detail = it }, { adds++ }) } }
        compose.onNodeWithText("动作库").assertIsDisplayed()
        compose.onNodeWithText("目标肌群").assertDoesNotExist()
        compose.onNodeWithText("哑铃、训练凳").assertDoesNotExist()
        val first = compose.onNodeWithTag("library-exercise-press").fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithTag("library-exercise-pushup").fetchSemanticsNode().boundsInRoot
        assertEquals(first.top, second.top, 1f)
        assertTrue(first.right < second.left)
        compose.onNodeWithTag("library-exercise-press").performClick()
        compose.onNodeWithTag("library-add").performClick()
        compose.runOnIdle { assertEquals(press, detail); assertEquals(1, adds) }
    }

    @Test
    fun screenKeepsActualCreateAndDetailDialogsReachable() {
        compose.setContent { StarLogTheme { ExerciseLibraryScreen(catalog, {}) } }
        compose.onNodeWithTag("library-add").performClick()
        compose.onNodeWithText("创建自定义动作").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭创建自定义动作").performClick()
        compose.onNodeWithTag("library-exercise-press").performClick()
        compose.onNodeWithContentDescription("胸部 · 男性正面和背面").assertIsDisplayed()
        compose.onNodeWithText("女性").performClick()
        compose.onNodeWithContentDescription("胸部 · 女性正面和背面").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭动作详情").performClick()
    }
}
