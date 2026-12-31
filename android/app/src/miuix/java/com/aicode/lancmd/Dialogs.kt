package com.aicode.lancmd

import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class DialogRole { Normal, Primary, Destructive }

@Composable
internal fun DialogAction(
    label: String, modifier: Modifier = Modifier, enabled: Boolean = true,
    role: DialogRole = DialogRole.Normal, onClick: () -> Unit
) {
    TextButton(
        text = label, onClick = onClick, modifier = modifier, enabled = enabled,
        colors = when (role) {
            DialogRole.Primary -> ButtonDefaults.textButtonColorsPrimary()
            DialogRole.Destructive -> ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error)
            DialogRole.Normal -> ButtonDefaults.textButtonColors()
        }
    )
}

/** 对话框里的分组底色比页面卡片深一层。 */
@Composable
internal fun DialogCard(
    modifier: Modifier = Modifier, insideMargin: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier.fillMaxWidth(), insideMargin = insideMargin,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainerHigh),
        content = content
    )
}

@Composable
internal fun DialogActions(count: Int, content: @Composable RowScope.() -> Unit) {
    if (count == 0) return
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        val stack = count > 2 || maxWidth < 245.dp * LocalDensity.current.fontScale
        FlowRow(
            modifier = Modifier.fillMaxWidth(), maxItemsInEachRow = if (stack) 1 else 2,
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
        ) { content() }
    }
}

@Composable
internal fun DialogPanel(
    title: String?, onCancel: () -> Unit, actions: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val scroll = rememberScrollState()
    BoxWithConstraints(
        Modifier.fillMaxWidth().onPreviewKeyEvent {
            if (it.key == Key.Escape && it.type == KeyEventType.KeyUp) {
                onCancel()
                true
            } else false
        }
    ) {
        // Reserve the footer on tall screens. With the IME up or in landscape, let the
        // whole sheet scroll so even three stacked actions leave room for the editor.
        val fixedActions = maxHeight >= 360.dp * LocalDensity.current.fontScale
        Column(if (fixedActions) Modifier else Modifier.verticalScroll(scroll)) {
            val body = if (fixedActions) Modifier.weight(1f, fill = false).verticalScroll(scroll) else Modifier
            Column(body.fillMaxWidth()) {
                if (!title.isNullOrBlank()) {
                    MiuixText(
                        title, Modifier.fillMaxWidth().padding(bottom = 12.dp).semantics { heading() },
                        style = MiuixTheme.textStyles.title3, textAlign = TextAlign.Center
                    )
                }
                content()
            }
            actions()
        }
    }
}

@Composable
fun ConfirmAction(title: String, message: String, confirm: String = "确认", onDismiss: () -> Unit, onConfirm: () -> Unit) {
    // The page owns the pending action. Both callbacks clear that state, so a previous
    // dismissal must never clear a new confirmation opened during the exit animation.
    OverlayDialog(show = true, onDismissRequest = onDismiss) {
        DialogPanel(title, onDismiss, actions = {
            DialogActions(2) {
                DialogAction("取消", Modifier.weight(1f), onClick = onDismiss)
                DialogAction(confirm, Modifier.weight(1f), role = DialogRole.Primary, onClick = onConfirm)
            }
        }) {
            SelectionContainer { MiuixText(message, style = MiuixTheme.textStyles.body1) }
        }
    }
}

@Composable
internal fun SettingsDialog(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(true) }
    val close = { open = false }
    OverlayDialog(show = open, onDismissRequest = close, onDismissFinished = onClose) {
        DialogPanel(title, close, actions = {
            DialogActions(1) { DialogAction("完成", Modifier.fillMaxWidth(), open, onClick = close) }
        }) {
            DialogCard(content = content)
        }
    }
}

@Composable
internal fun PropertyDialog(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    OverlayDialog(show = true, onDismissRequest = onClose) {
        DialogPanel(title, onClose) {
            DialogCard(content = content)
        }
    }
}
