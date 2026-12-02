package com.aicode.lancmd

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.graphics.ColorUtils
import com.aicode.lancmd.net.ConnectionManager
import com.tesseraui.TesseraDarkColors
import com.tesseraui.TesseraLightColors
import com.tesseraui.TesseraLightHighContrastColors
import com.tesseraui.foundation.TesseraShape
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class ThemeTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()

    @After fun tearDown() {
        ConnectionManager.stop()
        app.getSharedPreferences("lancmd", 0).edit().clear().apply()
    }

    @Test fun oldShapeAndToneFollowTheClosestTesseraPreferences() {
        val prefs = app.getSharedPreferences("lancmd", 0)
        assertEquals(Appearance(), Prefs.appearance(app))
        prefs.edit().putString("ui_style", "miuix").putString("theme_tone", "paper").apply()
        assertEquals(Appearance(TesseraShape.Round, ColorMode.LIGHT), Prefs.appearance(app))
        prefs.edit().putString("ui_style", "glass").putString("theme_tone", "black").apply()
        assertEquals(Appearance(TesseraShape.Flow, ColorMode.DARK), Prefs.appearance(app))
        Prefs.saveAppearance(app, Appearance(TesseraShape.Tile, ColorMode.SYSTEM, true))
        assertEquals(Appearance(TesseraShape.Tile, ColorMode.SYSTEM, true), Prefs.appearance(app))
    }

    class PaletteActivity : WorkspaceActivity()

    @Test fun nativePaletteAndSystemBarMatchTheChosenMode() {
        val expected = listOf(
            Appearance(TesseraShape.Tile, ColorMode.LIGHT) to TesseraLightColors,
            Appearance(TesseraShape.Tile, ColorMode.DARK) to TesseraDarkColors,
            Appearance(TesseraShape.Tile, ColorMode.LIGHT, true) to TesseraLightHighContrastColors
        )
        for ((appearance, colors) in expected) {
            Prefs.saveAppearance(app, appearance)
            val controller = Robolectric.buildActivity(PaletteActivity::class.java).setup()
            val activity = controller.get()
            try {
                val surface = Themes.color(activity, R.color.surface)
                assertEquals(colors.bgSurface.toArgb(), surface)
                assertEquals(colors.accentSolid.toArgb(), Themes.actionColor(activity))
                assertEquals(colors.bgCanvas.toArgb(), activity.getColor(com.tesseraui.R.color.tessera_bg_canvas))
                for (id in listOf(R.color.text, R.color.dim, R.color.accent, R.color.danger, R.color.warn, R.color.ok)) {
                    assertTrue("Text $id must contrast with ${appearance.colorMode}",
                        ColorUtils.calculateContrast(Themes.color(activity, id), surface) >= 4.5)
                }
                val lightFlag = activity.window.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR != 0
                assertEquals(appearance.colorMode == ColorMode.LIGHT, lightFlag)
            } finally {
                controller.pause().stop().destroy()
            }
        }
    }

    @Test fun pickerOpensFromHomeAndAppliesThePreviewedAppearance() {
        val home = Robolectric.buildActivity(MainActivity::class.java).setup()
        val main = home.get()
        try {
            main.commandLine = "dir"
            main.consoleText = "主题切换前的日志"
            compose.onNodeWithContentDescription("外观主题").performClick()
            val launched = shadowOf(main).nextStartedActivityForResult
            assertEquals(AppearanceActivity::class.java.name, launched.intent.component!!.className)
            val picker = Robolectric.buildActivity(AppearanceActivity::class.java, launched.intent).setup()
            try {
                compose.onNodeWithText("圆融").performClick().assertIsSelected()
                compose.onNodeWithText("深色").performClick().assertIsSelected()
                compose.onNodeWithText("增强对比度").performClick()
                render(picker.get().window.decorView, "tessera-appearance")
                compose.onNodeWithText("应用").performClick()
                assertEquals(Appearance(TesseraShape.Round, ColorMode.DARK, true), Prefs.appearance(app))
            } finally {
                picker.pause().stop().destroy()
            }
            home.recreate()
            assertTrue(home.get().consoleText.contains("主题切换前的日志"))
            assertEquals("dir", home.get().commandLine)
        } finally {
            home.pause().stop().destroy()
        }
    }

    @Test fun tesseraRendersHomeAndToolsInLightAndDark() {
        val themes = listOf(
            Appearance(TesseraShape.Tile, ColorMode.LIGHT),
            Appearance(TesseraShape.Round, ColorMode.DARK)
        )
        for (appearance in themes) {
            Prefs.saveAppearance(app, appearance)
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            val page = controller.get()
            try {
                page.connected = true
                page.overlayVisible = false
                page.deviceName = "工作室电脑"
                page.deviceSub = "192.168.1.24:47823"
                page.latencyText = "8 ms"
                page.consoleText = "09:41:02 已连接工作室电脑\n09:41:18 连接测试成功"
                compose.onNodeWithText("工作室电脑").assertIsDisplayed()
                compose.onNodeWithText("发送").assertIsDisplayed()
                val suffix = "${appearance.shape.name.lowercase()}-${appearance.colorMode.name.lowercase()}"
                render(page.window.decorView, "tessera-home-$suffix")
                compose.onNodeWithText("工具库").performClick()
                compose.onNodeWithText("文件与存储").assertIsDisplayed()
                render(page.window.decorView, "tessera-tools-$suffix")
            } finally {
                controller.pause().stop().destroy()
            }
        }
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-mdpi")
    fun aWideConsolePlacesNavigationBesideTheOutputAndKeepsSendingVisible() {
        Prefs.saveAppearance(app, Appearance(TesseraShape.Tile, ColorMode.LIGHT))
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val page = controller.get()
        try {
            page.connected = true
            page.overlayVisible = false
            page.deviceName = "工作室电脑"
            page.deviceSub = "192.168.1.24:47823"
            page.latencyText = "8 ms"
            page.consoleText = "09:41:02 已连接工作室电脑"
            compose.onNodeWithText("发送").assertIsDisplayed()
            val navigation = compose.onNodeWithText("控制台").getUnclippedBoundsInRoot()
            val output = compose.onNodeWithContentDescription("命令输出").getUnclippedBoundsInRoot()
            assertTrue("navigation rail must sit beside the terminal", navigation.right < output.left)
            render(page.window.decorView, "tessera-console-landscape", width = 891, height = 411)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun homeIndicatorMovesBetweenTabsAndSnapsWhenAnimationsAreDisabled() {
        val resolver = app.contentResolver
        val oldScale = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        try {
            for (scale in listOf(1f, 0f)) {
                Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
                val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
                try {
                    val indicator = compose.onNodeWithTag("home-tab-indicator")
                    val console = compose.onNodeWithText("控制台")
                    val tools = compose.onNodeWithText("工具库")
                    val start = indicator.getUnclippedBoundsInRoot().left.value
                    val destination = tools.getUnclippedBoundsInRoot().left.value
                    assertTrue(destination > start + 10f)

                    compose.mainClock.autoAdvance = false
                    tools.performClick()
                    compose.mainClock.advanceTimeBy(112)
                    val intermediate = indicator.getUnclippedBoundsInRoot().left.value
                    if (scale > 0f) {
                        assertTrue("The indicator should move continuously between tabs", intermediate > start && intermediate < destination)
                        render(controller.get().window.decorView, "tessera-tabs-transition")
                        console.performClick()
                        compose.mainClock.advanceTimeBy(420)
                        assertEquals(start, indicator.getUnclippedBoundsInRoot().left.value, 2f)
                        compose.onNodeWithText("发送").assertIsDisplayed()
                    } else {
                        assertEquals(destination, intermediate, 2f)
                        tools.assertIsSelected()
                    }
                } finally {
                    compose.mainClock.autoAdvance = true
                    controller.pause().stop().destroy()
                }
            }
        } finally {
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, oldScale)
        }
    }

    private fun render(view: View, name: String, width: Int = 411, height: Int = 891) {
        compose.waitForIdle()
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/ui-previews/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
