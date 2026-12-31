package com.aicode.lancmd

import android.content.DialogInterface
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.aicode.lancmd.net.ConnectionManager
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

internal fun previewWindow(view: View, name: String, behind: View? = null) {
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    behind?.draw(canvas)
    view.draw(canvas)
    File("build/ui-previews/miuix-$name.png").apply { parentFile?.mkdirs() }.outputStream().use {
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
    }
    bitmap.recycle()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MiuixControlsTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @After fun stop() = ConnectionManager.stop()

    @Test fun consoleOffersEnvironmentsAndKeepsDrafts() {
        compose.runOnIdle { compose.activity.commandLine = "draft" }
        compose.onNodeWithContentDescription("控制台").performClick()
        compose.onNodeWithText("发送").assertIsNotEnabled()
        compose.runOnIdle { previewWindow(compose.activity.window.decorView, "console") }
        compose.onNodeWithContentDescription("选择命令环境").performClick()
        compose.onNodeWithText("PowerShell").assertIsDisplayed()
        compose.runOnIdle { previewWindow(compose.activity.window.decorView, "shells") }
        compose.onNodeWithText("PowerShell").performClick()
        compose.runOnIdle {
            assertEquals("powershell", compose.activity.shell)
            assertEquals("draft", compose.activity.commandLine)
        }
    }

    @Test fun editsValidateAndRemainOpenUntilConfirmed() {
        lateinit var dialog: WorkspaceDialog
        var accepted = false
        compose.runOnIdle {
            val field = compose.activity.dialogInput("电脑名称", "原名称")
            dialog = WorkspaceDialog.Builder(compose.activity)
                .setTitle("编辑名称").setView(field).focusInput(field, true)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create()
            dialog.setOnShowListener {
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                    if (field.text.isBlank()) field.error = "请输入名称"
                    else { accepted = true; dialog.dismiss() }
                }
            }
            dialog.show()
        }
        compose.waitForIdle()
        compose.runOnIdle { previewWindow(dialog.window!!.decorView, "rename", compose.activity.window.decorView) }
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextClearance()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("请输入名称").assertIsDisplayed()
        assertTrue(dialog.isShowing)
        compose.onNode(hasSetTextAction()).performTextInput("笔记本")
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle { assertTrue(accepted); assertFalse(dialog.isShowing) }
    }

    @Test fun menuInsideEditorCommitsTheChoiceOnlyWhenTheDialogIsSaved() {
        lateinit var dialog: WorkspaceDialog
        var committed = -1
        compose.runOnIdle {
            val choice = compose.activity.dialogSpinner(listOf("ZIP", "7z"), title = "压缩格式")
            val fields = compose.activity.dialogBox().apply {
                addView(compose.activity.dialogInput("文件名", "示例"))
                addView(choice)
            }
            dialog = WorkspaceDialog.Builder(compose.activity).setTitle("压缩选项")
                .setView(fields).setNegativeButton("取消", null)
                .setPositiveButton("保存") { _, _ -> committed = choice.selectedItemPosition }.show()
        }
        compose.onNodeWithText("压缩格式").performClick()
        compose.onNodeWithText("7z").assertIsDisplayed().performClick()
        compose.onNodeWithText("7z").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertTextContains("示例")
        compose.runOnIdle { assertTrue(dialog.isShowing); assertEquals(-1, committed) }
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle { assertFalse(dialog.isShowing); assertEquals(1, committed) }
    }

    private fun changeWheel(name: String, value: Int) {
        compose.onNodeWithContentDescription(name).performSemanticsAction(SemanticsActions.SetProgress) {
            assertTrue(it(value.toFloat()))
        }
        compose.waitForIdle()
    }

    @Test fun dateWheelHandlesTouchAndRespectsTheMaximumDate() {
        val current = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2024, Calendar.APRIL, 15)
        }
        compose.runOnIdle { compose.activity.pickFileDate(current) {} }
        compose.onNodeWithContentDescription("日").performTouchInput {
            swipe(center.copy(y = height * .74f), center.copy(y = height * .35f), durationMillis = 500)
        }
        compose.onNodeWithText("确定").performClick()
        compose.runOnIdle {
            assertTrue(current[Calendar.DAY_OF_MONTH] > 15)
            compose.activity.pickFileDate(current) {}
        }
        changeWheel("年", 2100)
        compose.onNodeWithContentDescription("月").assert(hasStateDescription("1月"))
        compose.onNodeWithContentDescription("日").assert(hasStateDescription("1日"))
        compose.onNodeWithText("确定").performClick()
        compose.runOnIdle { assertEquals(FILE_TIME_RANGE.last, current.timeInMillis) }
    }

    @Test fun longMessageKeepsTheActionsReachableAndCancelDoesNotAccept() {
        lateinit var dialog: WorkspaceDialog
        var accepted = false
        compose.runOnIdle {
            dialog = WorkspaceDialog.Builder(compose.activity)
                .setTitle("查看详情").setMessage("一段很长的说明\n".repeat(120))
                .setNegativeButton("取消", null).setPositiveButton("继续") { _, _ -> accepted = true }.show()
        }
        compose.onNodeWithText("继续").assertIsDisplayed()
        compose.onNodeWithText("取消").assertIsDisplayed().performClick()
        compose.runOnIdle { assertFalse(dialog.isShowing); assertFalse(accepted) }
    }

    @Test fun monthAndYearClampTheDayAndCancelPreservesTheOriginal() {
        val current = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2024, Calendar.JANUARY, 31, 14, 30, 20)
        }
        val before = current.timeInMillis
        var accepted = 0
        compose.runOnIdle { compose.activity.pickFileDate(current) { accepted++ } }
        changeWheel("月", 2)
        compose.onNodeWithContentDescription("日").assert(hasStateDescription("29日"))
        changeWheel("年", 2023)
        compose.onNodeWithContentDescription("日").assert(hasStateDescription("28日"))
        compose.runOnIdle {
            previewWindow(ShadowDialog.getLatestDialog().window!!.decorView, "date", compose.activity.window.decorView)
        }
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle {
            assertEquals(0, accepted)
            assertEquals(before, current.timeInMillis)
            compose.activity.pickFileDate(current) { accepted++ }
        }
        changeWheel("月", 2)
        compose.onNodeWithText("确定").performClick()
        compose.runOnIdle {
            assertEquals(1, accepted)
            assertEquals(Calendar.FEBRUARY, current[Calendar.MONTH])
            assertEquals(29, current[Calendar.DAY_OF_MONTH])
            assertEquals(14, current[Calendar.HOUR_OF_DAY])
            compose.activity.pickFileTime(current) { accepted++ }
        }
        changeWheel("分", 42)
        compose.onNodeWithText("确定").performClick()
        compose.runOnIdle {
            assertEquals(2, accepted)
            assertEquals(14, current[Calendar.HOUR_OF_DAY])
            assertEquals(42, current[Calendar.MINUTE])
            assertEquals(20, current[Calendar.SECOND])
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MiuixAppearanceTest {
    @get:Rule val compose = createAndroidComposeRule<AppearanceActivity>()

    @Test fun updateKeepsColorAndContrastUntilTheNewEditorSavesChanges() {
        val prefs = compose.activity.getSharedPreferences("appearance-upgrade", 0)
        prefs.edit().putString("tessera_color", "DARK").putBoolean("tessera_contrast", true).apply()
        assertEquals(Appearance(ColorMode.DARK, highContrast = true), readAppearance(prefs))
        val chosen = Appearance(ColorMode.LIGHT, highContrast = false, blurEnabled = false)
        writeAppearance(prefs, chosen)
        assertEquals(chosen, readAppearance(prefs))
        assertTrue(prefs.getBoolean("tessera_contrast", false))
    }

    @Test fun applyingDarkContrastKeepsUnavailableEffectPreferences() {
        val context = compose.activity.applicationContext
        val before = Prefs.appearance(context)
        compose.onNodeWithText("深色").performClick()
        compose.onNodeWithText("高对比度").performClick()
        compose.onNodeWithText("高对比度").assertIsOn()
        compose.onNodeWithText("平滑圆角").assertIsNotEnabled()
        compose.runOnIdle { previewWindow(compose.activity.window.decorView, "contrast") }
        assertEquals(before, Prefs.appearance(context))
        compose.onNodeWithText("应用").performClick()
        assertEquals(before.copy(colorMode = ColorMode.DARK, highContrast = true), Prefs.appearance(context))
    }

    @Test fun colorModeIsPreviewedAndCancelPreservesSettings() {
        val before = Prefs.appearance(compose.activity)
        compose.runOnIdle { previewWindow(compose.activity.window.decorView, "appearance") }
        compose.onNodeWithText("深色").performClick()
        compose.onNodeWithText("深色").assertIsSelected()
        compose.onNodeWithText("玻璃模糊").assertIsNotEnabled()
        compose.runOnIdle { previewWindow(compose.activity.window.decorView, "appearance-dark") }
        assertEquals(before, Prefs.appearance(compose.activity))
        val activity = compose.activity
        compose.onNodeWithText("取消").performClick()
        assertEquals(before, Prefs.appearance(activity))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MiuixKeysUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComputersActivity>()

    @After fun stop() = ConnectionManager.stop()

    private fun preview(name: String) {
        compose.runOnIdle {
            previewWindow(ShadowDialog.getLatestDialog().window!!.decorView, name, compose.activity.window.decorView)
        }
    }

    @Test fun publicKeyAndFingerprintDialogsUseTheRealConnectionFlow() {
        val waiting = ConnectionManager.Status(
            ConnectionManager.State.WAITING, host = "127.0.0.1", port = 48999,
            untrustedPin = "0123456789abcdef".repeat(4)
        )
        compose.runOnIdle { compose.activity.showKeys() }
        compose.onNodeWithText("保存公钥文件").assertIsDisplayed()
        compose.onNodeWithText("分享公钥文件").assertIsDisplayed()
        preview("keys")
        compose.runOnIdle {
            ShadowDialog.getLatestDialog().dismiss()
            compose.activity.connect(ComputerBook.Computer(key = "test", host = waiting.host, port = waiting.port,
                reportedName = "test", agentId = ""))
            compose.activity.offerTrust(waiting)
        }
        compose.onNodeWithText("0123 4567 89ab cdef", substring = true).assertIsDisplayed()
        compose.onNodeWithText("信任并连接").assertIsDisplayed()
        compose.runOnIdle { assertTrue((ShadowDialog.getLatestDialog() as WorkspaceDialog).inputs().isEmpty()) }
        preview("fingerprint")
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle {
            assertFalse(ShadowDialog.getLatestDialog().isShowing)
            assertTrue(Prefs.trustedHosts(compose.activity).isEmpty())
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MiuixLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun editingStartsAtTheTopAndReadOnlyFilesCannotBeChanged() {
        var value by mutableStateOf("one\ntwo")
        var editable by mutableStateOf(true)
        compose.setContent {
            LanCmdTheme {
                DocumentEditor(value, { value = it }, editable, Modifier.width(280.dp).height(240.dp))
            }
        }
        val field = compose.onNodeWithContentDescription("电脑文件文本内容")
        // Hit the second line near the top of a tall editor, not the middle of the panel.
        field.performTouchInput { click(center.copy(x = 18.dp.toPx(), y = 46.dp.toPx())) }
        field.performTextInput("!")
        compose.runOnIdle {
            assertTrue(value.startsWith("one\n"))
            assertTrue(value.contains('!'))
        }
        val longFile = (1..100).joinToString("\n") { "line $it" }
        field.performTextReplacement(longFile)
        field.performTextInput("!")
        compose.runOnIdle {
            assertEquals("$longFile!", value)
            editable = false
        }
        field.assertIsDisplayed().assert(!hasSetTextAction())
    }

    @Test fun preferencesExposeBusyStatesAndDistinguishTapFromLongPress() {
        var taps = 0
        var holds = 0
        compose.setContent {
            LanCmdTheme {
                Column {
                    RowItem("目录", onLongClick = { holds++ }) { taps++ }
                    RowItem("正在刷新", enabled = false) { taps++ }
                    ChoiceField(emptyList(), "浏览器", 0) { taps++ }
                }
            }
        }
        compose.onNodeWithText("正在刷新").assertIsNotEnabled()
        compose.onNodeWithText("浏览器").assertIsNotEnabled()
        compose.onNodeWithText("暂无可选项").assertIsDisplayed()
        compose.onNodeWithText("目录").performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(1, holds); assertEquals(0, taps) }
        compose.onNodeWithText("目录").performClick()
        compose.runOnIdle { assertEquals(1, holds); assertEquals(1, taps) }
    }

    @Test fun narrowAndLargeTypeKeepAllModesReachable() {
        var selected by mutableIntStateOf(0)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 1.6f)) {
                LanCmdTheme {
                    Column(Modifier.width(280.dp)) {
                        ModeSelector(listOf("电脑列表", "连接历史"), selected) { selected = it }
                        SuperSwitch(false, {}, "玻璃模糊", enabled = false)
                    }
                }
            }
        }
        compose.onNodeWithText("电脑列表").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("连接历史").assertIsDisplayed().performClick()
        compose.onNodeWithText("连接历史").assertIsSelected()
        compose.onNodeWithText("玻璃模糊").assertIsNotEnabled().assertIsOff()
        compose.runOnIdle { assertEquals(1, selected) }
    }

    @Test fun segmentedModesExposeSelectionAndRespondToTouch() {
        var selected by mutableIntStateOf(0)
        compose.setContent {
            LanCmdTheme { ModeSelector(listOf("触控", "键盘", "终端"), selected, inDock = true) { selected = it } }
        }
        compose.onNodeWithText("触控").assertHeightIsAtLeast(48.dp).assertIsSelected()
        compose.onNodeWithText("键盘").performClick()
        compose.onNodeWithText("键盘").assertIsSelected()
        compose.runOnIdle { assertEquals(1, selected) }
    }
}
