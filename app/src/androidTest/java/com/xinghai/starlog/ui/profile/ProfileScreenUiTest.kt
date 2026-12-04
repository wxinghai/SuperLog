package com.xinghai.starlog.ui.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xinghai.starlog.domain.StoreSnapshot
import com.xinghai.starlog.domain.UserSettings
import com.xinghai.starlog.data.ExerciseImportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProfileScreenUiTest {
    @get:Rule val compose = createComposeRule()

    private fun reveal(text: String) {
        compose.onNodeWithTag("profile-list").performScrollToNode(hasText(text))
        compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
    }

    @Test fun exerciseLibraryJsonImportIsReachableAndReportsResult() {
        var imported = ""
        compose.setContent {
            MaterialTheme {
                ProfileScreen(StoreSnapshot(), {}, {}, {}, {}, {}, {},
                    onImportExercises = { text -> imported = text; ExerciseImportResult(2, 1) })
            }
        }
        reveal("导入动作库 JSON")
        compose.onNodeWithText("导入动作库 JSON").performClick()
        compose.onNodeWithTag("profile-exercise-import-json").performTextInput(
            "[{\"name\":\"深蹲\"}]",
        )
        compose.onNodeWithTag("profile-exercise-import-confirm").performClick()
        compose.waitUntil(5_000) { imported.isNotEmpty() }
        compose.onNodeWithText("已导入 2 个动作，跳过重复项 1 个").assertIsDisplayed()
        assertEquals("[{\"name\":\"深蹲\"}]", imported)
    }

    @Test fun soundAndVibrationKeepLegacyDefaultAndOtherSettings() {
        val state = mutableStateOf(StoreSnapshot(settings = UserSettings(defaultRestSeconds = 137)))
        compose.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                ProfileScreen(state.value, { state.value = state.value.copy(settings = it) }, {}, {}, {}, {}, {})
            }
        }
        reveal("休息结束提示音")
        compose.onNodeWithText("休息结束提示音").performClick()
        reveal("休息结束振动")
        compose.onNodeWithText("休息结束振动").performClick()
        compose.runOnIdle {
            assertFalse(state.value.settings.restSound)
            assertFalse(state.value.settings.restVibration)
            assertEquals(137, state.value.settings.defaultRestSeconds)
        }
        compose.onNodeWithText("默认组间休息").assertDoesNotExist()
    }

    @Test fun overlayToggleAndPermissionCallbacksRemainAvailable() {
        val enabled = mutableStateOf(false)
        var permissions = 0
        compose.setContent {
            MaterialTheme {
                ProfileScreen(StoreSnapshot(), {}, {}, {}, {}, {}, {},
                    overlayEnabled = enabled.value, overlayPermissionGranted = false,
                    onOverlayToggle = { enabled.value = it }, onOverlayPermission = { permissions++ })
            }
        }
        reveal("桌面休息球")
        compose.onNodeWithTag("profile-overlay-toggle").performClick().assertIsOn()
        reveal("授予悬浮窗权限")
        compose.onNodeWithTag("profile-overlay-permission").performClick()
        compose.runOnIdle { assertEquals(1, permissions) }
    }

    @Test fun dataActionsAndReminderPermissionsStillDispatchAndImportRequiresConfirmation() {
        var memory = 0
        var exports = 0
        var imports = 0
        var notifications = 0
        var alarms = 0
        compose.setContent {
            MaterialTheme {
                ProfileScreen(StoreSnapshot(), {}, { memory++ }, { exports++ }, { imports++ },
                    { notifications++ }, { alarms++ })
            }
        }
        reveal("允许训练提醒通知")
        compose.onNodeWithText("允许训练提醒通知").performClick()
        reveal("设置准时提醒权限")
        compose.onNodeWithText("设置准时提醒权限").performClick()
        reveal("长期记忆")
        compose.onNodeWithText("长期记忆").performClick()
        reveal("导出完整备份")
        compose.onNodeWithText("导出完整备份").performClick()
        reveal("从备份恢复")
        compose.onNodeWithText("从备份恢复").performClick()
        compose.runOnIdle { assertEquals(0, imports) }
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("从备份恢复").performClick()
        compose.onNodeWithText("选择备份").performClick()
        compose.runOnIdle {
            assertEquals(1, memory)
            assertEquals(1, exports)
            assertEquals(1, imports)
            assertEquals(1, notifications)
            assertEquals(1, alarms)
        }
    }

    @Test fun darkLargeFontNarrowScreenKeepsControlsReachable() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.requiredSize(320.dp, 480.dp)) {
                        ProfileScreen(StoreSnapshot(), {}, {}, {}, {}, {}, {})
                    }
                }
            }
        }
        reveal("累计完成 0 次训练 · 0 条记忆")
        reveal("训练助手")
        reveal("长期记忆")
        reveal("桌面休息球")
        compose.onNodeWithTag("profile-overlay-toggle").assertHeightIsAtLeast(48.dp)
        reveal("从备份恢复")
        compose.onNodeWithText("从备份恢复").performClick()
        compose.onNodeWithText("恢复会替换当前数据").assertIsDisplayed()
    }
}
