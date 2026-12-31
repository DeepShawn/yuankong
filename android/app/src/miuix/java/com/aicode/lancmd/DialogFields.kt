package com.aicode.lancmd

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal interface DialogField {
    @Composable fun Render()
}

internal class DialogFields : DialogField {
    private val children = mutableListOf<DialogField>()
    fun addView(field: DialogField) { children.add(field) }

    @Composable override fun Render() {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            children.forEach { it.Render() }
        }
    }
}

internal class DialogInput(
    var hint: String, initial: String, private val singleLine: Boolean, val isEnabled: Boolean
) : DialogField {
    var inputType = InputType.TYPE_CLASS_TEXT
    var filters: Array<InputFilter> = emptyArray()
    var contentDescription = ""
    var minLines = 1
    var maxLines = if (singleLine) 1 else 8
    var error by mutableStateOf<String?>(null)
    private var draft by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    val text: String get() = draft.text
    fun length() = text.length
    fun setText(value: String) {
        if (text != value) error = null
        draft = TextFieldValue(value, TextRange(value.length))
    }
    var focusOnShow = false
    var selectOnShow = false

    @Composable
    override fun Render() {
        val focus = remember { FocusRequester() }
        val ime = LocalSoftwareKeyboardController.current
        val number = inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER
        val password = inputType and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_PASSWORD
        val multiline = !singleLine || inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        val type = when {
            password -> KeyboardType.Password
            number && inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0 -> KeyboardType.Decimal
            number -> KeyboardType.Number
            else -> KeyboardType.Text
        }
        val limit = filters.filterIsInstance<InputFilter.LengthFilter>().minOfOrNull { it.max } ?: Int.MAX_VALUE
        val problem = error
        val description = contentDescription
        GlassTextField(
            value = draft, onValueChange = { next ->
                if (next.text.length <= limit || next.text.length <= text.length) {
                    if (text != next.text) error = null
                    draft = next
                }
            },
            modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics {
                if (description.isNotBlank()) contentDescription = description
                if (problem != null) error(problem)
            },
            label = hint.ifBlank { description.ifBlank { if (password) "密码" else "" } },
            enabled = isEnabled, singleLine = !multiline, minLines = if (multiline) minLines else 1,
            maxLines = if (multiline) maxLines.coerceAtLeast(minLines) else 1,
            keyboardOptions = KeyboardOptions(keyboardType = type),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None
        )
        if (problem != null) Text(problem, Modifier.padding(horizontal = 8.dp), color = MiuixTheme.colorScheme.error)
        LaunchedEffect(Unit) {
            if (focusOnShow && isEnabled) {
                if (selectOnShow) draft = draft.copy(selection = TextRange(0, text.length))
                focus.requestFocus()
                ime?.show()
            }
        }
    }
}

internal class DialogChoice(private val labels: List<String>, selected: Int, private val title: String) : DialogField {
    var selectedItemPosition by mutableIntStateOf(selected.takeIf { it in labels.indices } ?: 0)
    @Composable override fun Render() {
        ChoiceField(labels, title, selectedItemPosition) { selectedItemPosition = it }
    }
}

internal fun Context.dialogInput(
    hint: String = "", text: String = "", singleLine: Boolean = true, enabled: Boolean = true
) = DialogInput(hint, text, singleLine, enabled)

internal fun Context.dialogSpinner(items: List<String>, selected: Int = 0, title: String) = DialogChoice(items, selected, title)

internal fun Context.dialogBox() = DialogFields()

internal fun Context.dialogButton(text: String, onClick: () -> Unit): DialogField = object : DialogField {
    @Composable override fun Render() = DialogAction(text, Modifier.fillMaxWidth(), onClick = onClick)
}
