package com.aicode.lancmd

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import org.junit.Assert.assertTrue

private fun View.tree(): List<View> = listOf(this) +
    if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).tree() } else emptyList()

internal fun AlertDialog.inputs() = window!!.decorView.tree().filterIsInstance<EditText>()
internal fun AlertDialog.renderedText() = window!!.decorView.tree().filterIsInstance<TextView>().joinToString("\n") { it.text }
internal fun AlertDialog.pressAction(label: String) {
    window!!.decorView.tree().filterIsInstance<TextView>().single { it.text == label }.performClick()
}
internal fun AlertDialog.readVolume(): Int? = findViewById<SeekBar>(R.id.audioSlider)?.takeIf { it.isEnabled }?.progress
internal fun AlertDialog.isMuted() = findViewById<MaterialButton>(R.id.audioMute)!!.text == "取消静音"
private fun AlertDialog.contentList() = window!!.decorView.tree().filterIsInstance<ListView>().single()
internal fun AlertDialog.choiceLabels(): List<String> {
    val options = listView?.adapter ?: return emptyList()
    return List(options.count) { options.getItem(it).toString() }
}
internal fun AlertDialog.panelRows() = contentList().adapter?.count ?: 0
internal fun AlertDialog.clickPanelRow(index: Int) = contentList().performItemClick(null, index, index.toLong())
internal fun AlertDialog.processCount() = findViewById<TextView>(R.id.tvCount)!!.text.toString()
internal fun AlertDialog.refreshProcesses() = findViewById<View>(R.id.btnRefresh)!!.performClick()
internal fun AlertDialog.processLoading() = findViewById<View>(R.id.pbLoading)!!.isShown
internal fun AlertDialog.privilegeText() = findViewById<TextView>(R.id.tvPrivilege)!!.text.toString()
internal fun AlertDialog.visibleProcessCount() = findViewById<RecyclerView>(R.id.rvProcess)!!.adapter!!.itemCount

internal fun pressVisibleVirtualKey(keyboard: VirtualKeyboard, label: String) {
    val key = keyboard.tree().filterIsInstance<MaterialButton>().single { it.text == label }
    val bounds = Rect()
    key.getDrawingRect(bounds)
    keyboard.offsetDescendantRectToMyCoords(key, bounds)
    assertTrue("Key must not be clipped: $label $bounds / ${keyboard.height}", bounds.bottom <= keyboard.height)
    key.performClick()
}
