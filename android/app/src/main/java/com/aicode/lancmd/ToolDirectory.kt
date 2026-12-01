package com.aicode.lancmd

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tesseraui.Tessera
import com.tesseraui.TesseraMotion
import com.tesseraui.TesseraRadius
import com.tesseraui.TesseraRound
import com.tesseraui.TesseraText
import com.tesseraui.components.TesseraIconButton
import com.tesseraui.components.TesseraList
import com.tesseraui.components.TesseraSearchField
import com.tesseraui.foundation.flowRipple
import com.tesseraui.foundation.pressSink
import com.tesseraui.foundation.shapeOf
import com.tesseraui.foundation.tilePosition
import com.tesseraui.icons.TesseraIcon
import com.tesseraui.icons.TesseraIcons
import java.util.Locale

private data class DirectoryPage(val category: ToolCategory?, val searching: Boolean)

private val words = Regex("\\s+")
private fun String.searchKey() = lowercase(Locale.ROOT).filterNot { it.isWhitespace() || it in "-‑" }

@Composable
internal fun ToolDirectory(
    groups: Map<ToolCategory, List<ToolNavigator.Tool>>,
    category: ToolCategory?,
    onSelect: (ToolCategory?) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpen: (ToolNavigator.Tool) -> Unit,
    modifier: Modifier = Modifier
) {
    val search = query.trim()
    val page = DirectoryPage(if (search.isEmpty()) category else null, search.isNotEmpty())
    val focus = LocalFocusManager.current
    val resultGroups = remember(groups, page, search) {
        if (page.searching) {
            val terms = search.split(words).map { it.searchKey() }.filter { it.isNotEmpty() }
            groups.mapValues { (group, tools) ->
                tools.filter { tool ->
                    val searchable = listOf(group.title, tool.title, tool.detail, tool.keywords).joinToString(" ").searchKey()
                    terms.all { searchable.contains(it) }
                }.sortedByDescending { it.title.searchKey() == search.searchKey() }
            }.filterValues { it.isNotEmpty() }
        } else {
            groups.filterKeys { it == page.category }
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(page, search) { listState.requestScrollToItem(0) }

    Column(modifier.fillMaxWidth()) {
        TesseraSearchField(
            query = query,
            onQueryChange = { onQueryChange(it.take(100)) },
            onSearch = { focus.clearFocus() },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            placeholder = "搜索工具 · 文件、USB、进程"
        )
        WorkspaceTransition(
            page,
            modifier = Modifier.fillMaxWidth().weight(1f),
            direction = { from, to -> if (from.searching || (!to.searching && to.category == null)) -1 else 1 }
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 620.dp && LocalDensity.current.fontScale <= 1.35f
                val overview = !page.searching && page.category == null
                val columns = when {
                    maxWidth < 326.dp || LocalDensity.current.fontScale > 1.35f -> 1
                    maxWidth >= 750.dp -> 4
                    else -> 2
                }
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val selected = page.category
                    if (wide && selected != null) {
                        CategorySidebar(groups.keys, selected, onSelect)
                    }
                    LazyColumn(
                        Modifier.weight(1f).fillMaxHeight(),
                        state = listState,
                        contentPadding = PaddingValues(top = 4.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (overview) {
                            groups.keys.chunked(columns).forEach { row ->
                                item(key = row.first().name) {
                                    Row(
                                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        row.forEach { group ->
                                            CategoryCard(group, Modifier.weight(1f).fillMaxHeight()) { onSelect(group) }
                                        }
                                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        } else {
                            if (selected != null && !wide) {
                                item(key = "category-header") { CategoryHeader(selected) { onSelect(null) } }
                            }
                            if (resultGroups.isEmpty()) {
                                item(key = "empty") { EmptyNote("没有匹配的工具，请换个关键词。") }
                            }
                            resultGroups.forEach { (group, tools) ->
                                item(key = group.name) {
                                    if (page.searching || wide) {
                                        SectionLabel(group.title, Modifier.padding(start = 8.dp, top = 6.dp, bottom = 7.dp)
                                            .semantics { heading() })
                                    }
                                    TesseraList(Modifier.fillMaxWidth()) {
                                        tools.forEachIndexed { index, tool ->
                                            RowItem(tool.title, tool.detail, leadingIcon = tool.icon,
                                                position = tilePosition(index, tools.size)) {
                                                focus.clearFocus()
                                                onOpen(tool)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryHeader(category: ToolCategory, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TesseraIconButton(TesseraIcons.ChevronLeft, "返回工具分类", onBack, filled = true)
        TesseraText(category.title, Modifier.weight(1f).semantics { heading() }, style = Tessera.type.title3)
    }
}

@Composable
private fun CategoryCard(category: ToolCategory, modifier: Modifier, onClick: () -> Unit) {
    val colors = Tessera.colors
    val shape = shapeOf(TesseraRadius.lg, TesseraRound.card)
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier.heightIn(min = 88.dp).pressSink(interaction).clip(shape)
            .background(colors.bgSurface).border(1.dp, colors.borderSubtle, shape)
            .flowRipple(interaction, colors.accentControl.copy(alpha = .20f))
            .clickable(interaction, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconTile(category.icon, size = 29.dp)
            Spacer(Modifier.weight(1f))
            TesseraIcon(TesseraIcons.ChevronRight, null, tint = colors.textTertiary, size = 15.dp)
        }
        TesseraText(category.title, style = Tessera.type.label)
        TesseraText(category.examples, style = Tessera.type.caption, color = colors.textSecondary)
    }
}

@Composable
private fun CategorySidebar(
    categories: Set<ToolCategory>,
    selected: ToolCategory,
    onSelect: (ToolCategory?) -> Unit
) {
    Column(Modifier.width(164.dp).fillMaxHeight().verticalScroll(rememberScrollState()).selectableGroup()) {
        CategoryLink("分类总览", TesseraIcons.Grid, false) { onSelect(null) }
        categories.forEach { category ->
            CategoryLink(category.title, category.icon, category == selected) { onSelect(category) }
        }
    }
}

@Composable
private fun CategoryLink(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val colors = Tessera.colors
    val background by animateColorAsState(
        if (selected) colors.accentSubtle else colors.bgCanvas,
        if (Tessera.reduceMotion) snap() else tween(TesseraMotion.DURATION_FAST, easing = TesseraMotion.EaseStandard),
        label = "category color"
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(shapeOf(TesseraRadius.md, TesseraRound.row))
            .background(background).selectable(selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val tint = if (selected) colors.accentText else colors.textPrimary
        TesseraIcon(icon, null, tint = tint, size = 17.dp)
        TesseraText(label, style = Tessera.type.bodySm, color = tint)
    }
}
