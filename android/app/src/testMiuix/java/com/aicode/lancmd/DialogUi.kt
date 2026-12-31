package com.aicode.lancmd

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.state.ToggleableState
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Read the user-facing Compose tree of the dialog window, including UI launched by another Activity. */
private fun View.rootForTest(): ViewRootForTest? = when (this) {
    is ViewRootForTest -> this
    is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).rootForTest() }
    else -> null
}

private fun SemanticsNode.tree(): List<SemanticsNode> = listOf(this) + children.flatMap { it.tree() }
private fun View.nodes(): List<SemanticsNode> {
    shadowOf(Looper.getMainLooper()).idleFor(40, TimeUnit.MILLISECONDS)
    val owner = checkNotNull(rootForTest()) { "No Compose content in $this" }
    owner.measureAndLayoutForTest()
    return owner.semanticsOwner.rootSemanticsNode.tree()
}

private fun WorkspaceDialog.nodes() = window!!.decorView.nodes()
private val SemanticsNode.labels get() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
private val SemanticsNode.descriptions get() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
private fun SemanticsNode.click() = check(config[SemanticsActions.OnClick].action?.invoke() == true)
private val SemanticsNode.disabled get() = config.contains(SemanticsProperties.Disabled)

internal class FieldUi(private val dialog: WorkspaceDialog, private val index: Int) {
    private val node get() = dialog.editors()[index]
    val text get() = node.config[SemanticsProperties.EditableText].text
    val error get() = node.config.getOrNull(SemanticsProperties.Error)
    val contentDescription get() = node.descriptions.firstOrNull()
    fun hasFocus() = node.config.getOrNull(SemanticsProperties.Focused) == true
    val selectionStart get() = node.config[SemanticsProperties.TextSelectionRange].start
    val selectionEnd get() = node.config[SemanticsProperties.TextSelectionRange].end
    fun setText(text: String) = check(node.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text)) == true)
}

private fun WorkspaceDialog.editors() = nodes().filter { it.config.contains(SemanticsActions.SetText) }
internal fun WorkspaceDialog.inputs() = editors().indices.map { FieldUi(this, it) }
internal fun WorkspaceDialog.renderedText() = nodes().flatMap { it.labels }.joinToString("\n")
internal fun WorkspaceDialog.pressAction(label: String) {
    nodes().single { label in it.labels || label in it.descriptions }.click()
}
internal fun WorkspaceDialog.readVolume(): Int? {
    val nodes = nodes()
    if (nodes.none { "+10" in it.labels && !it.disabled }) return null
    return nodes.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) }?.current?.roundToInt()
}
internal fun WorkspaceDialog.isMuted() = nodes().any {
    it.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On
}
private fun WorkspaceDialog.contentRows() = nodes().filter {
    it.config.contains(SemanticsActions.ScrollBy) && it.config.contains(SemanticsActions.ScrollToIndex)
}.flatMap { it.children }.filter { it.config.contains(SemanticsActions.OnClick) }
internal fun WorkspaceDialog.choiceLabels() = contentRows().map { it.labels.first() }
internal fun WorkspaceDialog.panelRows() = contentRows().size
internal fun WorkspaceDialog.clickPanelRow(index: Int) = contentRows()[index].click()
internal fun WorkspaceDialog.processCount() = nodes().flatMap { it.labels }.first { it.contains("个进程") }
internal fun WorkspaceDialog.refreshProcesses() = pressAction("刷新")
internal fun WorkspaceDialog.processLoading() = nodes().any { it.config.contains(SemanticsProperties.ProgressBarRangeInfo) }
internal fun WorkspaceDialog.privilegeText() = nodes().flatMap { it.labels }.first { it.startsWith("电脑权限") }
internal fun WorkspaceDialog.visibleProcessCount() = nodes().count { node -> node.labels.any { it.startsWith("PID ") } }

internal fun pressVisibleVirtualKey(keyboard: VirtualKeyboard, label: String) {
    val key = keyboard.nodes().single { KeyboardLayout.description(label) in it.descriptions }
    val bounds = key.boundsInRoot
    assertTrue("Key must not be clipped: $label $bounds / ${keyboard.height}", bounds.bottom <= keyboard.height)
    key.click()
}
