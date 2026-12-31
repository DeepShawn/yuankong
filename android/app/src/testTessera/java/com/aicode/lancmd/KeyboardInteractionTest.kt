package com.aicode.lancmd

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import com.aicode.lancmd.net.ConnectionManager
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyboardInteractionTest {
    @Before fun before() = stopConnection()
    @After fun after() = stopConnection()
    private fun stopConnection() {
        ConnectionManager.stop()
        val field = ConnectionManager::class.java.getDeclaredField("loopJob").apply { isAccessible = true }
        runBlocking { (field.get(ConnectionManager) as? Job)?.join() }
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun waitUntil(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        fail("UI operation did not finish")
    }
    private fun buttons(view: View): List<MaterialButton> = when (view) {
        is MaterialButton -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { buttons(view.getChildAt(it)) }
        else -> emptyList()
    }
    private fun render(view: View, name: String, width: Int = 411) {
        val wrap = view is VirtualKeyboard
        if (wrap && !view.isAttachedToWindow) {
            (view.context as android.app.Activity).setContentView(view, ViewGroup.LayoutParams(-1, -2))
        }
        shadowOf(Looper.getMainLooper()).idle()
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(700, if (wrap) View.MeasureSpec.AT_MOST else View.MeasureSpec.EXACTLY))
        val height = if (wrap) view.measuredHeight else 700
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file = File("build/ui-previews/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun page() = Robolectric.buildActivity(ControlActivity::class.java,
        Intent(RuntimeEnvironment.getApplication(), ControlActivity::class.java).putExtra("kind", "message")).setup()

    @Test fun virtualModifiersAreOneShotAndDisablingClearsPendingKeys() {
        val controller = page()
        val sent = ArrayList<List<String>>()
        val keyboard = VirtualKeyboard(controller.get()) { sent.add(it) }
        fun key(name: String) = buttons(keyboard).single { it.text == name }
        key("Ctrl").performClick(); key("Shift").performClick(); key("A").performClick()
        key("B").performClick()
        assertEquals(listOf(listOf("CTRL", "SHIFT", "A"), listOf("B")), sent)
        key("Alt").performClick(); keyboard.isEnabled = false; keyboard.isEnabled = true
        key("功能").performClick(); key("F12").performClick()
        key("符号").performClick(); key(";").performClick()
        assertEquals(listOf("F12"), sent[2]); assertEquals(listOf("OEM_1"), sent[3])
        key("字母").performClick()
        render(keyboard, "virtual-keyboard")
        controller.pause().stop().destroy()
    }

    @Test fun virtualKeyboardHighlightsClearsAndResetsModifiersWhenHidden() {
        val controller = page()
        val sent = ArrayList<List<String>>()
        val keyboard = VirtualKeyboard(controller.get()) { sent.add(it) }
        fun key(name: String) = buttons(keyboard).single { it.text == name }
        val host = android.widget.LinearLayout(controller.get()).apply { addView(keyboard) }
        controller.get().setContentView(host)
        key("Ctrl").performClick(); key("Shift").performClick()
        assertTrue(key("Ctrl").isSelected); assertTrue(key("Shift").isSelected)
        assertEquals(1f, key("Shift").alpha, 0f)
        assertTrue(key("清除").isEnabled)
        render(keyboard, "virtual-keyboard-combination")
        key("功能").performClick()
        assertTrue("Switching pages must preserve the pending chord", key("Ctrl").isSelected)
        assertTrue(sent.isEmpty())
        key("清除").performClick()
        assertFalse(key("Ctrl").isSelected); assertFalse(key("清除").isEnabled)
        key("Alt").performClick()
        keyboard.visibility = View.GONE
        keyboard.visibility = View.VISIBLE
        assertFalse(key("Alt").isSelected)
        key("F1").performClick()
        assertEquals(listOf("F1"), sent.single())
        keyboard.isEnabled = false
        key("F2").performClick()
        assertEquals("Disabled keyboards cannot send input", 1, sent.size)
        controller.pause().stop().destroy()
    }

    @Test fun virtualKeyboardSymbolsDeduplicateShiftAndKeepOemProtocol() {
        val controller = page()
        val sent = ArrayList<List<String>>()
        val keyboard = VirtualKeyboard(controller.get()) { sent.add(it) }
        fun key(name: String) = buttons(keyboard).single { it.text == name }
        key("符号").performClick()
        key("Ctrl").performClick(); key("Shift").performClick(); key("@").performClick()
        key("?").performClick(); key("\\").performClick(); key("空格").performClick()
        assertEquals(listOf(listOf("CTRL", "SHIFT", "2"), listOf("SHIFT", "OEM_2"), listOf("OEM_5"), listOf("SPACE")), sent)
        assertFalse(key("Shift").isSelected)
        controller.pause().stop().destroy()
    }

    @Test fun virtualKeyboardPagesFitNarrowAndWideLayoutsWithoutHorizontalScrolling() {
        val controller = page()
        val keyboard = VirtualKeyboard(controller.get()) {}
        fun visible(view: View): List<MaterialButton> = when {
            view.visibility != View.VISIBLE -> emptyList()
            view is MaterialButton -> listOf(view)
            view is ViewGroup -> (0 until view.childCount).flatMap { visible(view.getChildAt(it)) }
            else -> emptyList()
        }
        for (width in listOf(280, 360, 600)) for (section in listOf("字母", "符号", "功能")) {
            buttons(keyboard).single { it.text == section }.performClick()
            keyboard.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.AT_MOST))
            keyboard.layout(0, 0, width, keyboard.measuredHeight)
            val shown = visible(keyboard)
            assertTrue(shown.isNotEmpty())
            shown.forEach { key ->
                val bounds = android.graphics.Rect()
                key.getDrawingRect(bounds)
                keyboard.offsetDescendantRectToMyCoords(key, bounds)
                assertTrue("$section / $width / ${key.text} must fit horizontally: $bounds", bounds.left >= 0 && bounds.right <= width)
                assertTrue("Key must have a usable height", key.height >= 32)
                assertEquals("Labels must fit the key", 0, key.layout.getEllipsisCount(0))
            }
            if (width == 360) {
                // A window may relayout its root between screenshots. Keep the measured
                // keyboard independent from that window and attach only the preview.
                val preview = VirtualKeyboard(controller.get()) {}
                buttons(preview).single { it.text == section }.performClick()
                render(preview, "virtual-keyboard-${section}", width)
            }
        }
        controller.pause().stop().destroy()
    }
}
