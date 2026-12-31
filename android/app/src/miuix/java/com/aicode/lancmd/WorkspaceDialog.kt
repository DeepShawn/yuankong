package com.aicode.lancmd

import android.content.Context
import android.content.DialogInterface
import android.content.DialogInterface.BUTTON_NEGATIVE
import android.content.DialogInterface.BUTTON_NEUTRAL
import android.content.DialogInterface.BUTTON_POSITIVE
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.view.Window
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toDrawable
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** A single window hosts the Miuix dialog. Its actions and fields are Compose state. */
class WorkspaceDialog private constructor(private val spec: Builder) : ComponentDialog(spec.ctx) {
    private val actions = mutableMapOf<Int, DialogButton>()
    internal val description get() = listOfNotNull(spec.title, spec.message).joinToString("\n")

    internal inner class DialogButton {
        var text by mutableStateOf<CharSequence>("")
        var isEnabled by mutableStateOf(true)
        var destructive by mutableStateOf(false)
        private var onClick: (() -> Unit)? = null

        fun setOnClickListener(listener: () -> Unit) { onClick = listener }

        fun performClick() {
            if (isShowing && isEnabled) onClick?.invoke()
        }
    }

    internal fun getButton(whichButton: Int) = actions.getValue(whichButton)
    internal fun hasButton(whichButton: Int) = whichButton in spec.buttons
    internal fun markDestructive(whichButton: Int) { getButton(whichButton).destructive = true }

    private fun choose(index: Int) {
        if (!isShowing || index !in (spec.items?.indices ?: IntRange.EMPTY)) return
        spec.selected?.onClick(this, index)
        dismiss()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        spec.buttons.forEach { (key, item) ->
            actions[key] = DialogButton().apply {
                text = item.first
                setOnClickListener {
                    item.second?.onClick(this@WorkspaceDialog, key)
                    dismiss()
                }
            }
        }
        setCancelable(spec.cancelable)
        setCanceledOnTouchOutside(false)
        window?.apply {
            setBackgroundDrawable(AndroidColor.TRANSPARENT.toDrawable())
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                if (spec.focusedInput != null) WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                else WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED)
        }
        val host = ComposeView(context).apply {
            setContent {
                LanCmdTheme(dialogWindow = true) {
                    GlassDialog(
                        show = true, onDismissRequest = ::cancelIfAllowed, backdrop = null,
                        stroke = null, maxWidth = 560.dp
                    ) {
                        DialogPanel(spec.title?.toString(), ::cancelIfAllowed, actions = { Buttons() }) {
                            DialogContent()
                        }
                    }
                }
            }
        }
        setContentView(host)
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    @Composable
    private fun Buttons() {
        DialogActions(spec.buttons.size) {
            for (key in listOf(BUTTON_NEGATIVE, BUTTON_NEUTRAL, BUTTON_POSITIVE)) {
                if (key !in spec.buttons) continue
                val button = actions.getValue(key)
                val label = button.text.toString()
                val role = when {
                    button.destructive || label.startsWith("删除") || label.startsWith("清空") ->
                        GlassDialogButtonRole.Destructive
                    key == BUTTON_POSITIVE -> GlassDialogButtonRole.Primary
                    else -> GlassDialogButtonRole.Normal
                }
                DialogAction(label, Modifier.weight(1f), button.isEnabled, role, button::performClick)
            }
        }
    }

    @Composable
    private fun ColumnScope.DialogContent() {
        spec.message?.takeIf { it.isNotBlank() }?.let {
            SelectionContainer {
                MiuixText(it.toString(), Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurfaceSecondary)
            }
        }
        spec.content?.invoke(this)
        spec.body?.Render()
        spec.items?.let { entries ->
            GlassCard(Modifier.fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                    items(entries.size) { index ->
                        BasicComponent(title = entries[index].toString(), onClick = { choose(index) })
                    }
                }
            }
        }
    }

    private fun cancelIfAllowed() {
        if (spec.cancelable) cancel()
    }

    class Builder(val ctx: Context) {
        internal var title: CharSequence? = null
        internal var message: CharSequence? = null
        internal var body: DialogField? = null
        internal var items: Array<out CharSequence>? = null
        internal var selected: DialogInterface.OnClickListener? = null
        internal var cancelable = true
        internal var focusedInput: DialogInput? = null
        internal var content: (@Composable ColumnScope.() -> Unit)? = null
        internal val buttons = linkedMapOf<Int, Pair<CharSequence, DialogInterface.OnClickListener?>>()
        fun setTitle(value: CharSequence?) = apply { title = value }
        fun setTitle(value: Int) = setTitle(ctx.getString(value))
        fun setMessage(value: CharSequence?) = apply { message = value }
        fun setMessage(value: Int) = setMessage(ctx.getString(value))
        internal fun setHostFingerprint(address: String, fingerprint: String, instructions: String) = setContent {
            MiuixText(address, Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                style = MiuixTheme.textStyles.body2, color = secondaryTextColor())
            GlassCard(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                colors = GlassCardDefaults.colors(color = MiuixTheme.colorScheme.surfaceContainerHigh),
                insideMargin = PaddingValues(14.dp)
            ) {
                MiuixText("电脑指纹 · SHA-256", Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center, color = secondaryTextColor())
                SelectionContainer {
                    MiuixText(fingerprint, Modifier.fillMaxWidth(), fontFamily = FontFamily.Monospace,
                        fontSize = 16.sp, lineHeight = 24.sp, textAlign = TextAlign.Center)
                }
            }
            MiuixText(instructions, style = MiuixTheme.textStyles.body1)
        }
        internal fun setView(value: DialogField) = apply { body = value }
        internal fun setContent(value: @Composable ColumnScope.() -> Unit) = apply { content = value }
        internal fun focusInput(value: DialogInput, selectAll: Boolean = false) = apply {
            focusedInput = value
            value.focusOnShow = true
            value.selectOnShow = selectAll
        }
        fun setItems(value: Array<out CharSequence>, listener: DialogInterface.OnClickListener?) =
            apply { items = value; selected = listener }
        fun setCancelable(value: Boolean) = apply { cancelable = value }
        fun setPositiveButton(text: CharSequence, listener: DialogInterface.OnClickListener?) =
            apply { buttons[BUTTON_POSITIVE] = text to listener }
        fun setPositiveButton(text: Int, listener: DialogInterface.OnClickListener?) = setPositiveButton(ctx.getString(text), listener)
        fun setNegativeButton(text: CharSequence, listener: DialogInterface.OnClickListener?) =
            apply { buttons[BUTTON_NEGATIVE] = text to listener }
        fun setNegativeButton(text: Int, listener: DialogInterface.OnClickListener?) = setNegativeButton(ctx.getString(text), listener)
        fun setNeutralButton(text: CharSequence, listener: DialogInterface.OnClickListener?) =
            apply { buttons[BUTTON_NEUTRAL] = text to listener }
        fun setNeutralButton(text: Int, listener: DialogInterface.OnClickListener?) = setNeutralButton(ctx.getString(text), listener)
        fun create() = WorkspaceDialog(this)
        fun show() = create().apply { show() }
    }
}
