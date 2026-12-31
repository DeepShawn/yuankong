package com.aicode.lancmd

import android.app.Application
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.aicode.lancmd.net.ConnectionManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w411dp-h891dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MiuixHomeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @After fun stop() = ConnectionManager.stop()

    private fun preview(name: String) = compose.runOnIdle {
        previewWindow(compose.activity.window.decorView, name)
    }

    @Test fun packageAndUpdateAreIndependent() {
        assertEquals("com.aicode.lancmd.miuix", BuildConfig.APPLICATION_ID)
        assertEquals("LanCmd-Miuix-5.0.0.apk", UpdateChecker.apkName("5.0.0"))
        compose.onNodeWithText("连接密钥").assertIsDisplayed()
        preview("home")
    }

    @Test fun navigateToolsAndBackWithoutLosingConsoleDraft() {
        compose.runOnIdle { compose.activity.commandLine = "draft" }
        compose.onNodeWithContentDescription("工具").performClick()
        preview("tools")
        compose.onNode(hasText("文件") and hasClickAction()).performClick()
        compose.onNodeWithText("文件管理").assertIsDisplayed()
        compose.onNodeWithText("远程桌面").assertDoesNotExist()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("远程桌面").assertIsDisplayed()
        compose.onNodeWithContentDescription("控制台").performClick()
        compose.onNodeWithText("draft").assertIsDisplayed()
    }

    @Test fun toolSearchFiltersResultsAndBackRestoresTheDirectory() {
        compose.onNodeWithContentDescription("工具").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("没有这个功能")
        compose.onNodeWithText("没有匹配的工具").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("日期")
        compose.onNodeWithText("文件管理").assertIsDisplayed()
        preview("search")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("全部").assertIsDisplayed()
        compose.runOnIdle { assertEquals("", compose.activity.toolQuery) }
    }

    @Test fun everySharedToolHasExactlyOneEntry() {
        val shared = ToolNavigator.groups.values.flatten().map { it.title }.sorted()
        val entries = HomeCatalog.groups.values.flatten()
        assertEquals(shared, entries.flatMap { entry -> entry.tools.map { it.title } }.sorted())
        assertEquals(entries.size, entries.map { it.title }.toSet().size)
    }

    @Test fun mergedToolsStaySearchableAndPanoramaStaysReachableOffline() {
        fun titles(query: String) = HomeCatalog.search(query).values.flatten().map { it.title }
        assertEquals("文件管理", titles("文件搜索").first())
        assertEquals("录音与录屏", titles("全景录制").first())
        assertEquals("定时任务", titles("定时任务").first())
        val recording = HomeCatalog.find("录音与录屏")!!
        assertEquals("全景录制", recording.target(connected = false).title)
        assertEquals("录音与录屏", recording.target(connected = true).title)
    }

    @Test fun pinsPersistAndStopAtTheLimit() {
        val app = compose.activity
        assertEquals(listOf("远程桌面", "文件管理", "剪贴板", "电脑音量"), HomeCatalog.pins(app))
        HomeCatalog.togglePin(app, "任务管理器")
        HomeCatalog.togglePin(app, "网络管理")
        assertNull(HomeCatalog.togglePin(app, "应用锁"))
        assertEquals(HomeCatalog.MAX_PINS, HomeCatalog.pins(app).size)
        HomeCatalog.togglePin(app, "远程桌面")
        assertEquals("文件管理", HomeCatalog.pins(app).first())
    }

    private fun scrollHomeTo(text: String) =
        // 提示条容器也是一个纵向列表，首页列表排在它前面。
        compose.onAllNodes(hasScrollToNodeAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        ).onFirst().performScrollToNode(hasText(text))

    @Test fun homeKeepsPowerAndComputerActionsOffUntilConnected() {
        scrollHomeTo("关机")
        compose.onNodeWithText("关机").assertIsNotEnabled()
        scrollHomeTo("测试连接")
        compose.onNodeWithText("测试连接").assertIsNotEnabled()
        preview("home-bottom")
        compose.onNodeWithText("切换电脑").assertIsDisplayed()
    }

    @Test fun connectedHomeShowsTheComputerAndEnablesPowerActions() {
        compose.runOnIdle {
            HomeCatalog.opened(compose.activity, "任务管理器")
            compose.activity.recreate()
        }
        compose.waitForIdle()
        compose.runOnIdle {
            ConnectionManager.stop()
            compose.activity.onStatus(ConnectionManager.Status(state = ConnectionManager.State.CONNECTED,
                name = "书房电脑", host = "192.168.1.10", port = 47823, latencyMs = 12))
        }
        compose.onNodeWithText("书房电脑").assertIsDisplayed()
        preview("home-connected")
        scrollHomeTo("最近使用")
        compose.onNodeWithText("任务管理器").assertIsDisplayed()
        scrollHomeTo("关机")
        compose.onNodeWithText("关机").assertIsEnabled()
    }

    @Test fun colorModeAndContrastAreChangedFromSettings() {
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("颜色模式").performClick()
        compose.onNodeWithText("深色").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(ColorMode.DARK, Prefs.appearance(compose.activity).colorMode) }
        compose.onNodeWithText("高对比度").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(Prefs.appearance(compose.activity).highContrast) }
        preview("settings-dark")
    }

    @Test @Config(sdk = [33], qualifiers = "w360dp-h640dp-mdpi")
    fun smallScreenConsoleKeepsTheCommandFieldReachable() {
        compose.onNodeWithContentDescription("控制台").performClick()
        compose.onNodeWithText("发送").assertIsDisplayed()
        preview("console-small")
        assertConsoleLayout()
    }

    @Test @Config(sdk = [33], qualifiers = "w360dp-h640dp-night-mdpi")
    fun darkConsoleKeepsTheSameLayout() {
        compose.onNodeWithContentDescription("控制台").performClick()
        preview("console-dark")
        assertConsoleLayout()
    }

    /** 环境切换在输出上方；常用操作排成一行并紧挨输入框。 */
    private fun assertConsoleLayout() {
        fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top
        val output = compose.onNodeWithContentDescription("命令输出").fetchSemanticsNode().boundsInRoot
        val rows = listOf("常用命令", "命令历史", "传文件", "延迟").map(::top)
        assertTrue(top("CMD") < output.top)
        assertEquals(1, rows.toSet().size)
        assertTrue(rows.first() >= output.bottom)
        assertTrue(top("发送") > rows.first())
    }

    @Test fun clearingConnectionRecordsAsksFirst() {
        Prefs.trustHost(compose.activity, "a".repeat(64))
        compose.onNodeWithContentDescription("设置").performClick()
        preview("settings")
        compose.onNodeWithText("清除连接记录").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals(1, Prefs.trustedHosts(compose.activity).size) }
        compose.onNodeWithText("清除连接记录").performClick()
        compose.onNodeWithText("清除").performClick()
        compose.runOnIdle { assertEquals(0, Prefs.trustedHosts(compose.activity).size) }
    }

    @Test
    @Config(sdk = [24], qualifiers = "w360dp-h640dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    fun minimumAndroidVersionCanUseHomeAndOpenDialogs() {
        compose.onNodeWithText("连接密钥").assertIsDisplayed()
        compose.onNodeWithContentDescription("控制台").performClick()
        compose.onNodeWithText("发送").assertIsDisplayed()
        compose.runOnIdle {
            WorkspaceDialog.Builder(compose.activity).setTitle("基础显示模式")
                .setPositiveButton("完成", null).show()
        }
        compose.onNodeWithText("基础显示模式").assertIsDisplayed()
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithText("基础显示模式").assertDoesNotExist()
    }

    @Test @Config(sdk = [32], qualifiers = "w1000dp-h740dp")
    fun wideLayoutHasNavigationWithoutShaderSupport() {
        compose.onNodeWithText("连接密钥").assertIsDisplayed()
        preview("wide")
        compose.onNodeWithContentDescription("工具").performClick()
        compose.onNodeWithText("全部").assertIsDisplayed()
    }
}
