package com.aicode.lancmd

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.tesseraui.components.TesseraCard
import com.tesseraui.Tessera
import com.tesseraui.TesseraText

@Composable
fun ConfirmAction(title:String,message:String,confirm:String="确认",onDismiss:()->Unit,onConfirm:()->Unit) {
    Dialog(onDismissRequest=onDismiss) {
        TesseraCard(Modifier.fillMaxWidth(), elevated = true, padding = 12.dp) {
            Column(Modifier.padding(16.dp)) {
                TesseraText(title, style = Tessera.type.title2)
                Column(Modifier.fillMaxWidth().weight(1f,fill=false).heightIn(max=260.dp).verticalScroll(rememberScrollState())) { Note(message) }
                ActionRow {
                    Action("取消",modifier=Modifier.weight(1f),onClick=onDismiss)
                    Action(confirm,primary=true,modifier=Modifier.weight(1f),onClick=onConfirm)
                }
            }
        }
    }
}
