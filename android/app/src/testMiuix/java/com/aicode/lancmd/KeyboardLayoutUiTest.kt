package com.aicode.lancmd

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w720dp-h891dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyboardLayoutUiTest {
    @get:Rule val compose = createComposeRule()
    private val sent = mutableListOf<List<String>>()
    private lateinit var keyboard: VirtualKeyboard
    private lateinit var scroll: androidx.compose.foundation.ScrollState
    private val width = mutableIntStateOf(360)

    private fun host() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LanCmd)
        keyboard = VirtualKeyboard(context, sent::add)
        compose.setContent {
            LanCmdTheme {
                scroll = rememberScrollState()
                Column(Modifier.width(width.intValue.dp).height(260.dp).verticalScroll(scroll)) {
                    HostedView(keyboard, Modifier.fillMaxWidth())
                }
            }
        }
    }

    private fun key(label: String) = compose.onNodeWithContentDescription(KeyboardLayout.description(label))
    private fun press(label: String) = key(label).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { it() }
    private fun section(title: String) = compose.onNodeWithText(title).performClick()

    @Test fun hostedKeyboardMeasuresAllRowsAndKeepsBackspaceAndDeleteOnEveryPage() {
        host()
        for (size in listOf(280, 360, 700)) {
            compose.runOnIdle { width.intValue = size }
            for ((index, name) in KeyboardLayout.tabs.withIndex()) {
                section(name)
                compose.waitForIdle()
                assertTrue(keyboard.height >= 400)
                assertTrue(scroll.maxValue >= keyboard.height - 260)
                val lines = KeyboardLayout.pages[index] + KeyboardLayout.editing + KeyboardLayout.modifiers
                for (label in lines.flatMap { it.labels }) {
                    val bounds = key(label).fetchSemanticsNode().boundsInRoot
                    assertTrue("$size / $name / $label clipped: $bounds", bounds.top >= 0f && bounds.bottom <= keyboard.height &&
                        bounds.left >= 0f && bounds.right <= keyboard.width && bounds.height >= 32f)
                }
                press("退格")
                press("删除")
                compose.waitForIdle()
                assertEquals(listOf(listOf("BACKSPACE"), listOf("DELETE")), sent.takeLast(2))
            }
        }
    }

    @Test fun modifiersAreOneShotAndDisablingClearsThem() {
        host()
        press("Ctrl"); press("Shift"); press("A"); press("B")
        assertEquals(listOf(listOf("CTRL", "SHIFT", "A"), listOf("B")), sent)
        press("Alt")
        compose.runOnIdle { keyboard.isEnabled = false }
        key("B").assertIsNotEnabled()
        compose.runOnIdle { keyboard.isEnabled = true }
        section("功能"); press("F12")
        section("符号"); press(";")
        assertEquals(listOf(listOf("F12"), listOf("OEM_1")), sent.takeLast(2))
    }

    @Test fun modifierSelectionSurvivesTabChangesAndResetsOnHide() {
        host()
        press("Ctrl"); press("Shift")
        key("Ctrl").assertIsSelected()
        key("Shift").assertIsSelected()
        val clear = compose.onNodeWithContentDescription("清除已选修饰键")
        clear.assertIsEnabled()
        section("功能")
        key("Ctrl").assertIsSelected()
        clear.performClick()
        key("Ctrl").assertIsNotSelected()
        clear.assertIsNotEnabled()
        press("Alt")
        compose.runOnIdle { keyboard.visibility = View.GONE; keyboard.visibility = View.VISIBLE }
        key("Alt").assertIsNotSelected()
        press("F1")
        assertEquals(listOf("F1"), sent.single())
    }

    @Test fun shiftedSymbolsKeepTheSameKeyboardProtocol() {
        host()
        section("符号")
        press("Ctrl"); press("Shift"); press("@"); press("?"); press("\\"); press("空格")
        assertEquals(listOf(listOf("CTRL", "SHIFT", "2"), listOf("SHIFT", "OEM_2"), listOf("OEM_5"), listOf("SPACE")), sent)
        key("Shift").assertIsNotSelected()
    }
}
