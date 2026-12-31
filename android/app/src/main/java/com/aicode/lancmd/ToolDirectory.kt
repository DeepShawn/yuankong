package com.aicode.lancmd

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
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
import com.tesseraui.components.TesseraButton
import com.tesseraui.components.TesseraButtonSize
import com.tesseraui.components.TesseraButtonVariant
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

internal fun searchTools(groups: Map<ToolCategory, List<ToolNavigator.Tool>>, query: String): Map<ToolCategory, List<ToolNavigator.Tool>> {
    val terms = query.split(words).map { it.searchKey() }.filter { it.isNotEmpty() }
    if (terms.isEmpty()) return emptyMap()
    val exact = query.searchKey()
    return groups.mapNotNull { (category, tools) ->
        val label = category.title.searchKey()
        val matches = tools.mapNotNull { tool ->
            val title = tool.title.searchKey()
            val keywords = tool.keywords.searchKey()
            val detail = tool.detail.searchKey()
            val score = when {
                title == exact -> 5
                terms.all { title.contains(it) } -> 4
                terms.all { title.contains(it) || keywords.contains(it) } -> 3
                terms.all { title.contains(it) || keywords.contains(it) || detail.contains(it) } -> 2
                terms.all { title.contains(it) || keywords.contains(it) || detail.contains(it) || label.contains(it) } -> 1
                else -> 0
            }
            if (score > 0) tool to score else null
        }.sortedByDescending { it.second }
        if (matches.isEmpty()) null else category to matches
    }.sortedByDescending { it.second.first().second }
        .associate { (category, matches) -> category to matches.map { it.first } }
}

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
    val overview = !page.searching && page.category == null
    val reduceMotion = Tessera.reduceMotion
    val arrival = remember(overview, reduceMotion) { Animatable(if (overview && !reduceMotion) 0f else 1f) }
    LaunchedEffect(arrival) {
        if (arrival.value < 1f) arrival.animateTo(1f, tween(330, easing = LinearEasing))
    }
    val focus = LocalFocusManager.current
    val resultGroups = remember(groups, page, search) {
        if (page.searching) searchTools(groups, search) else groups.filterKeys { it == page.category }
    }
    val shortcuts = remember(groups) {
        val byName = groups.values.flatten().associateBy { it.title }
        ToolNavigator.shortcutTitles.mapNotNull(byName::get)
    }
    val overviewState = rememberLazyListState()
    val listState = rememberLazyListState()
    LaunchedEffect(page, search) { listState.requestScrollToItem(0) }

    Column(modifier.fillMaxWidth()) {
        TesseraSearchField(
            query = query,
            onQueryChange = { onQueryChange(it.take(100)) },
            onSearch = { focus.clearFocus() },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            placeholder = "搜索工具、功能或设备"
        )
        WorkspaceTransition(
            page,
            modifier = Modifier.fillMaxWidth().weight(1f),
            direction = { from, to -> if (from.searching || (!to.searching && to.category == null)) -1 else 1 }
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 620.dp && LocalDensity.current.fontScale <= 1.35f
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
                        state = if (overview) overviewState else listState,
                        contentPadding = PaddingValues(top = 4.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (overview) {
                            if (shortcuts.isNotEmpty()) item(key = "shortcuts") {
                                Box(Modifier.toolArrival(reduceMotion, 0) { arrival.value }) {
                                    ToolShortcuts(shortcuts) { tool ->
                                        focus.clearFocus()
                                        onOpen(tool)
                                    }
                                }
                            }
                            item(key = "categories") {
                                SectionLabel("按用途浏览", Modifier.padding(start = 8.dp, top = 2.dp).semantics { heading() })
                            }
                            groups.keys.chunked(columns).forEachIndexed { index, row ->
                                item(key = "categories:${row.first().name}") {
                                    Row(
                                        Modifier.fillMaxWidth().height(IntrinsicSize.Min)
                                            .toolArrival(reduceMotion, index + 1) { arrival.value },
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
                                item(key = "results:${group.name}") {
                                    val movement = if (page.searching && !reduceMotion) Modifier.animateItem(
                                        fadeInSpec = tween(160), placementSpec = TesseraMotion.snappy(), fadeOutSpec = null
                                    ) else Modifier
                                    Column(movement.fillMaxWidth()) {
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
}

private fun Modifier.toolArrival(reduceMotion: Boolean, index: Int, progress: () -> Float): Modifier {
    if (reduceMotion) return this
    return graphicsLayer {
        val delayed = ((progress() * 330f - index.coerceAtMost(4) * 22f) / 242f).coerceIn(0f, 1f)
        val remaining = 1f - TesseraMotion.EaseStandard.transform(delayed)
        compositingStrategy = CompositingStrategy.ModulateAlpha
        val shrink = .05f * remaining
        // Keep every frame within the lazy item's bounds, including the rounded corners.
        scaleX = 1f - shrink
        scaleY = 1f - shrink
        translationY = size.height * shrink * .4f
        alpha = 1f - .22f * remaining
    }
}

@Composable
private fun ToolShortcuts(tools: List<ToolNavigator.Tool>, onOpen: (ToolNavigator.Tool) -> Unit) {
    Column {
        SectionLabel("快捷入口", Modifier.padding(start = 8.dp, bottom = 6.dp).semantics { heading() })
        ActionRow {
            tools.forEach { tool ->
                TesseraButton(
                    tool.title,
                    onClick = { onOpen(tool) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    variant = TesseraButtonVariant.Secondary,
                    size = TesseraButtonSize.Md,
                    icon = tool.icon,
                    maxLines = 2,
                    horizontalPadding = 6.dp
                )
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
        modifier.heightIn(min = 73.dp).pressSink(interaction).clip(shape)
            .background(colors.bgSurface).border(1.dp, colors.borderSubtle, shape)
            .flowRipple(interaction, colors.accentControl.copy(alpha = .20f))
            .clickable(interaction, null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconTile(category.icon, size = 27.dp)
            TesseraText(category.title, Modifier.weight(1f), style = Tessera.type.label, maxLines = 2)
            TesseraIcon(TesseraIcons.ChevronRight, null, tint = colors.textTertiary, size = 14.dp)
        }
        TesseraText(category.examples, Modifier.padding(start = 3.dp), style = Tessera.type.caption, color = colors.textSecondary, maxLines = 2)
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
