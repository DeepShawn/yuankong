package com.aicode.lancmd

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal class ProcessPanel(
    private val ctx: Context,
    private val search: (String) -> Unit,
    private val sort: () -> Unit,
    private val refresh: () -> Unit,
    private val help: () -> Unit,
    private val select: (ProcessDialog.Proc) -> Unit,
    private val singleAction: (ProcessDialog.Proc) -> Unit
) : DialogField {
    val body get() = this
    private var rows by mutableStateOf(ProcessRows())
    fun display(data: ProcessRows) { rows = data }

    @Composable override fun Render() {
        var query by remember { mutableStateOf("") }
        var expanded by remember { mutableStateOf(false) }
        InputField(
            query = query, onQueryChange = { query = it; search(it) }, onSearch = { expanded = false },
            expanded = expanded, onExpandedChange = { expanded = it }, label = "搜索名称或 PID",
            enabled = rows.filterEnabled, modifier = Modifier.fillMaxWidth()
        )
        ArrowPreference(title = rows.privilege, onClick = help, insideMargin = PaddingValues(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Note(rows.count, Modifier.weight(1f))
            Action(rows.sorting, enabled = rows.filterEnabled, onClick = sort)
            IconAction(AppIcons.Refresh, "刷新", refresh, enabled = !rows.busy)
        }
        if (rows.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (rows.empty.isNotEmpty()) EmptyNote(rows.empty)
        GlassCard(Modifier.fillMaxWidth()) {
            LazyColumn(Modifier.heightIn(max = 340.dp)) {
                items(rows.items.size) { index ->
                    val p = rows.items[index]
                    val locked = rows.isProtected(p)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            SelectionRow(p.name, rows.detail(p), checked = p.pid in rows.selected,
                                onCheckedChange = { select(p) }, enabled = !rows.busy && !locked)
                        }
                        if (!locked) IconAction(AppIcons.Trash, "结束 ${p.name}", { singleAction(p) }, enabled = !rows.busy)
                    }
                }
            }
        }
    }
}
