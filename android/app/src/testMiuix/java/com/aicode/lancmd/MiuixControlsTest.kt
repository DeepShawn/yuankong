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
        compose.onNodeWithText("PowerShell").assertIsDisplayed()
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
