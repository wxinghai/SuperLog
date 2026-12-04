package com.xinghai.starlog.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xinghai.starlog.domain.Exercise
import com.xinghai.starlog.ui.exercises.ExerciseSelectionDialog
import com.xinghai.starlog.ui.theme.StarLogTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Callback-only host: no database, ViewModel, clock, or workout mutation is involved. */
@RunWith(AndroidJUnit4::class)
class ExerciseSelectionUiTest {
    @get:Rule val compose = createComposeRule()
    private val press = Exercise("press", "哑铃卧推", "胸部", "哑铃", "缓慢下放。")
    private val row = Exercise("row", "弹力带划船", "背部", "弹力带", "收紧背部。")
    private val squat = Exercise("squat", "杠铃深蹲", "腿部", "杠铃", "保持稳定。")
    private val catalog = listOf(press, row, squat)

    private class Host(exercises: List<Exercise>, excluded: Set<String>, limit: Int) {
        var exercises by mutableStateOf(exercises)
        var excluded by mutableStateOf(excluded)
        var limit by mutableStateOf(limit)
        var visible by mutableStateOf(true)
        val confirmations = mutableListOf<List<Exercise>>()
        var dismissals = 0
    }

    private fun show(
        exercises: List<Exercise> = catalog,
        excluded: Set<String> = emptySet(),
        limit: Int = Int.MAX_VALUE,
        restoration: StateRestorationTester? = null,
    ): Host {
        val host = Host(exercises, excluded, limit)
        val content: @Composable () -> Unit = {
            StarLogTheme {
                if (host.visible) ExerciseSelectionDialog(
                    exercises = host.exercises,
                    excludedIds = host.excluded,
                    onConfirm = { host.confirmations.add(it) },
                    onDismiss = { host.dismissals++; host.visible = false },
                    maxSelection = host.limit,
                )
            }
        }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
        return host
    }

    private fun choice(exercise: Exercise): SemanticsNodeInteraction {
        compose.onNodeWithTag("exercise-selection-list")
            .performScrollToNode(hasTestTag("exercise-choice-${exercise.id}"))
        return compose.onNodeWithTag("exercise-choice-${exercise.id}")
    }

    private fun confirm() = compose.onNodeWithTag("exercise-selection-confirm")

    private fun search(value: String) {
        compose.onNodeWithTag("exercise-selection-search").performTextReplacement(value)
        compose.onNodeWithTag("exercise-selection-search").performImeAction()
    }

    @Test
    fun multiSelectStagesLocallyAndConfirmsInTapOrder() {
        val host = show()
        confirm().assertIsNotEnabled()
        choice(row).performClick().assertIsSelected()
        choice(press).performClick().assertIsSelected()
        compose.onNodeWithText("添加 2 个动作").assertIsDisplayed()
        compose.runOnIdle { assertTrue(host.confirmations.isEmpty()) }
        confirm().performClick()
        compose.runOnIdle {
            assertEquals(listOf(listOf(row, press)), host.confirmations)
            assertEquals(0, host.dismissals)
        }
        // Only the parent closes the committed dialog; the callback must not implicitly dismiss.
        compose.onNodeWithText("选择动作").assertExists()
        confirm().assertIsNotEnabled()
    }

    @Test
    fun togglingOffThenOnMovesExerciseToEndOfTapOrder() {
        val host = show()
        choice(row).performClick()
        choice(press).performClick()
        choice(row).performClick().assertIsNotSelected()
        choice(row).performClick().assertIsSelected()
        confirm().performClick()
        compose.runOnIdle { assertEquals(listOf(press, row), host.confirmations.single()) }
    }

    @Test
    fun cancelCommitsNothingAndReopeningHasEmptyDraft() {
        val host = show()
        choice(press).performClick()
        compose.onNodeWithContentDescription("关闭选择动作").performClick()
        compose.runOnIdle {
            assertTrue(host.confirmations.isEmpty())
            assertEquals(1, host.dismissals)
            host.visible = true
        }
        choice(press).assertIsNotSelected()
        confirm().assertIsNotEnabled()
    }

    @Test
    fun nameMuscleAndEquipmentSearchPreserveHiddenSelections() {
        val host = show()
        choice(press).performClick()
        search("划船")
        choice(row).performClick()
        compose.onNodeWithTag("exercise-choice-press").assertDoesNotExist()
        search("腿部")
        choice(squat).assertIsDisplayed()
        compose.onNodeWithTag("exercise-choice-row").assertDoesNotExist()
        search("弹力带")
        choice(row).assertIsSelected()
        search("没有这个动作")
        compose.onNodeWithText("没有找到匹配动作").assertIsDisplayed()
        compose.onNodeWithText("添加 2 个动作").assertIsDisplayed()
        confirm().performClick()
        compose.runOnIdle { assertEquals(listOf(press, row), host.confirmations.single()) }
    }

    @Test
    fun muscleChipDoesNotClearDraft() {
        val host = show()
        choice(press).performClick()
        compose.onNodeWithTag("exercise-selection-filter-背部").performClick()
        compose.onNodeWithTag("exercise-choice-press").assertDoesNotExist()
        choice(row).performClick()
        compose.onNodeWithTag("exercise-selection-filter-all").performClick()
        choice(press).assertIsSelected()
        confirm().performClick()
        compose.runOnIdle { assertEquals(listOf(press, row), host.confirmations.single()) }
    }

    @Test
    fun savedDraftRestoresTapOrderSearchAndCategoryWithoutCommitting() {
        val restoration = StateRestorationTester(compose)
        val host = show(restoration = restoration)
        choice(row).performClick()
        choice(press).performClick()
        compose.onNodeWithTag("exercise-selection-filter-背部").performClick()
        search("没有这个动作")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("exercise-selection-search").assertTextContains("没有这个动作")
        compose.onNodeWithTag("exercise-selection-filter-背部").assertIsSelected()
        compose.onNodeWithText("添加 2 个动作").assertIsDisplayed()
        compose.runOnIdle { assertTrue(host.confirmations.isEmpty()) }
        search("")
        choice(row).assertIsSelected()
        compose.onNodeWithTag("exercise-selection-filter-all").performClick()
        choice(press).assertIsSelected()
        confirm().performClick()
        compose.runOnIdle { assertEquals(listOf(row, press), host.confirmations.single()) }
    }

    @Test
    fun singleModeReplacesChoiceAndTappingItAgainClears() {
        val host = show(limit = 1)
        compose.onNodeWithText("替换动作").assertIsDisplayed()
        confirm().assertIsNotEnabled()
        choice(press).performClick()
        choice(row).performClick().assertIsSelected()
        choice(press).assertIsNotSelected()
        choice(row).performClick().assertIsNotSelected()
        confirm().assertIsNotEnabled()
        choice(squat).performClick()
        compose.runOnIdle { assertTrue(host.confirmations.isEmpty()) }
        confirm().performClick()
        compose.runOnIdle { assertEquals(listOf(squat), host.confirmations.single()) }
    }

    @Test
    fun excludedCatalogIdsCannotBeSelected() {
        val host = show(excluded = setOf(press.id))
        compose.onNodeWithTag("exercise-choice-press").assertDoesNotExist()
        choice(row).performClick()
        confirm().performClick()
        compose.runOnIdle { assertEquals(listOf(row), host.confirmations.single()) }
    }

    @Test
    fun catalogDeletionAndExclusionUpdatesPruneDraftPermanently() {
        val host = show()
        choice(row).performClick()
        choice(press).performClick()
        choice(squat).performClick()
        compose.runOnIdle {
            host.exercises = listOf(press, squat)
            host.excluded = setOf(press.id)
        }
        compose.onNodeWithText("添加 1 个动作").assertIsDisplayed()
        compose.runOnIdle {
            host.exercises = catalog
            host.excluded = emptySet()
        }
        choice(row).assertIsNotSelected()
        choice(press).assertIsNotSelected()
        choice(squat).assertIsSelected()
        confirm().performClick()
        compose.runOnIdle { assertEquals(listOf(squat), host.confirmations.single()) }
    }

    @Test
    fun removingLastSelectedExerciseDisablesConfirmation() {
        val host = show()
        choice(press).performClick()
        compose.runOnIdle { host.excluded = setOf(press.id) }
        confirm().assertIsNotEnabled()
        compose.onNodeWithText("添加 0 个动作").assertIsDisplayed()
        compose.runOnIdle { assertTrue(host.confirmations.isEmpty()) }
    }

    @Test
    fun restoredDraftIsValidatedAgainstCurrentCatalogAndExclusions() {
        val restoration = StateRestorationTester(compose)
        val host = show(restoration = restoration)
        choice(row).performClick()
        choice(press).performClick()
        compose.runOnIdle { host.excluded = setOf(row.id) }
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("添加 1 个动作").assertIsDisplayed()
        confirm().performClick()
        compose.runOnIdle { assertEquals(listOf(press), host.confirmations.single()) }
    }

    @Test
    fun finiteLimitDisablesExtraChoicesAndAllowsDeselection() {
        val host = show(limit = 2)
        choice(row).performClick()
        choice(press).performClick()
        choice(squat).assertIsNotEnabled()
        choice(row).performClick()
        choice(squat).assertIsEnabled().performClick()
        confirm().performClick()
        compose.runOnIdle { assertEquals(listOf(press, squat), host.confirmations.single()) }
    }

    @Test
    fun shrinkingLimitKeepsFirstTapAndZeroLimitDisablesAllChoices() {
        val host = show()
        choice(row).performClick()
        choice(press).performClick()
        compose.runOnIdle { host.limit = 1 }
        choice(row).assertIsSelected()
        choice(press).assertIsNotSelected()
        compose.runOnIdle { host.limit = 0 }
        choice(row).assertIsNotSelected().assertIsNotEnabled()
        confirm().assertIsNotEnabled()
        compose.runOnIdle { assertTrue(host.confirmations.isEmpty()) }
    }

    @Test
    fun confirmationUsesCurrentExerciseValuesAndDeduplicatesCatalogIds() {
        val updated = press.copy(name = "更新后的卧推")
        val host = show(exercises = catalog + press)
        choice(press).performClick()
        compose.runOnIdle { host.exercises = listOf(updated, row, squat, updated) }
        confirm().performClick()
        compose.runOnIdle { assertEquals(listOf(updated), host.confirmations.single()) }
    }

    @Test
    fun rapidRepeatedConfirmAndRestorationCannotCommitTwice() {
        val restoration = StateRestorationTester(compose)
        val host = show(restoration = restoration)
        choice(press).performClick()
        val click = confirm().fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnIdle {
            click()
            click()
            assertEquals(1, host.confirmations.size)
        }
        restoration.emulateSavedInstanceStateRestore()
        confirm().assertIsNotEnabled()
        compose.runOnIdle { assertEquals(listOf(listOf(press)), host.confirmations) }
    }

    @Test
    fun selectionCardHasNoDecorativeWarningIcon() {
        val host = show()
        choice(row).performClick()
        choice(press).assertIsNotSelected()
        compose.onNodeWithTag("exercise-detail-press", useUnmergedTree = true).assertDoesNotExist()
        choice(press).assertIsNotSelected()
        choice(row).assertIsSelected()
        compose.runOnIdle { assertTrue(host.confirmations.isEmpty()) }
    }

    @Test
    fun footerStaysVisibleAfterScrollingCatalog() {
        val many = (0 until 40).map { press.copy(id = "press-$it", name = "卧推 $it") }
        val host = show(exercises = many)
        choice(many.first()).performClick()
        choice(many.last()).performClick()
        confirm().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf(many.first(), many.last()), host.confirmations.single()) }
    }

    @Test
    fun emptyCatalogExplainsStateAndDisablesConfirmation() {
        show(exercises = emptyList())
        compose.onNodeWithText("动作库还是空的").assertIsDisplayed()
        confirm().assertIsNotEnabled()
    }
}
