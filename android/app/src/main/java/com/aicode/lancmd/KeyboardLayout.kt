package com.aicode.lancmd

import java.util.Locale

/** Both keyboard renderers send the same labels and physical keys. */
internal data class KeyRow(
    val labels: List<String>,
    val inset: Float = 0f,
    val special: Boolean = false,
    val weights: List<Float> = labels.map { 1f }
)

internal object KeyboardLayout {
    val tabs = listOf("字母", "符号", "功能")
    val modifiers = KeyRow(listOf("Ctrl", "Alt", "Shift", "Win"), special = true)
    val pages = listOf(
        listOf(
            KeyRow("1234567890".map { it.toString() }),
            KeyRow("QWERTYUIOP".map { it.toString() }),
            KeyRow("ASDFGHJKL".map { it.toString() }, inset = 0.5f),
            KeyRow("ZXCVBNM".map { it.toString() }, inset = 1.5f)
        ),
        listOf(
            KeyRow("!@#$%^&*()".map { it.toString() }),
            KeyRow(listOf("`", "-", "=", "[", "]", "\\", ";", "'")),
            KeyRow(listOf("~", "_", "+", "{", "}", "|", ":", "\"")),
            KeyRow(listOf(",", ".", "/", "<", ">", "?"))
        ),
        (1..12).chunked(4).map { group -> KeyRow(group.map { "F$it" }) } +
            KeyRow(listOf("Home", "End", "PageUp", "PageDown"), special = true)
    )
    val editing = listOf(
        KeyRow(listOf("Esc", "Tab", "空格", "退格", "Enter"), special = true,
            weights = listOf(1f, 1f, 2.2f, 1.3f, 1.4f)),
        KeyRow(listOf("←", "↑", "↓", "→", "删除"), special = true)
    )

    fun description(label: String) = "虚拟键盘 " + when (label) {
        "←" -> "向左"
        "↑" -> "向上"
        "↓" -> "向下"
        "→" -> "向右"
        "Enter" -> "回车"
        else -> label
    }

    fun chord(modifiers: Collection<String>, label: String): List<String> {
        val shifted = SHIFTED[label]
        return (modifiers.toList() + if (shifted != null) listOf("SHIFT", shifted) else listOf(keyName(label))).distinct()
    }

    fun keyName(label: String) = when (label) {
        "空格" -> "SPACE"; "退格" -> "BACKSPACE"; "删除" -> "DELETE"; "←" -> "LEFT"; "↑" -> "UP"; "↓" -> "DOWN"; "→" -> "RIGHT"
        "-" -> "OEM_MINUS"; "=" -> "OEM_PLUS"; "[" -> "OEM_4"; "]" -> "OEM_6"
        ";" -> "OEM_1"; "'" -> "OEM_7"; "," -> "OEM_COMMA"; "." -> "OEM_PERIOD"
        "/" -> "OEM_2"; "\\" -> "OEM_5"; "`" -> "OEM_3"
        else -> label.uppercase(Locale.ROOT)
    }

    val MODIFIERS = setOf("CTRL", "ALT", "SHIFT", "WIN")
    // Standard US Windows keyboard symbols; use the same physical OEM key protocol.
    val SHIFTED = "!@#$%^&*()".mapIndexed { index, char -> char.toString() to ((index + 1) % 10).toString() }.toMap() + mapOf(
            "~" to "OEM_3", "_" to "OEM_MINUS", "+" to "OEM_PLUS", "{" to "OEM_4", "}" to "OEM_6",
            "|" to "OEM_5", ":" to "OEM_1", "\"" to "OEM_7", "<" to "OEM_COMMA", ">" to "OEM_PERIOD", "?" to "OEM_2")
}
