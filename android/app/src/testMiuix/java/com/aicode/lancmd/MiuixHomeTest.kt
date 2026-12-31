package com.aicode.lancmd

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.aicode.lancmd.net.ConnectionManager
import org.junit.After
import org.junit.Assert.assertEquals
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

    private fun preview(name: String) {
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File("build/ui-previews/miuix-$name.png").apply { parentFile.mkdirs() }.outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }

    @Test fun packageAndUpdateAreIndependent() {
        assertEquals("com.aicode.lancmd.miuix", BuildConfig.APPLICATION_ID)
        assertEquals("LanCmd-Miuix-5.0.0.apk", UpdateChecker.apkName("5.0.0"))
        compose.onNodeWithText("连接密钥").assertIsDisplayed()
        preview("home")
    }

    @Test fun navigateToolsAndBackWithoutLosingConsoleDraft() {
        compose.runOnIdle { compose.activity.commandLine = "draft" }
        compose.onNodeWithContentDescription("工具库").performClick()
        preview("tools")
        compose.onNodeWithText("文件与存储").performClick()
        compose.onNodeWithText("文件管理").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("控制台").performClick()
        compose.onNodeWithText("draft").assertIsDisplayed()
    }

    @Test @Config(sdk = [32], qualifiers = "w1000dp-h740dp")
    fun wideLayoutHasNavigationWithoutShaderSupport() {
        compose.onNodeWithText("连接密钥").assertIsDisplayed()
        compose.onNodeWithContentDescription("工具库").performClick()
        compose.onNodeWithText("文件与存储").assertIsDisplayed()
    }
}
