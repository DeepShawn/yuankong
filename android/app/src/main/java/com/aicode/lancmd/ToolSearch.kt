package com.aicode.lancmd

import java.util.Locale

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
