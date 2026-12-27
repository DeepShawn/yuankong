package com.aicode.lancmd

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** The console and the tools page render the same read-only snapshot. */
internal object KernelDiagnostics {
    const val EXAMPLE = "ver\nuptime\nmemory\npool"
    const val COMMANDS = "ver、uptime、memory、pool、commit、counts、date /t、time /t、echo 文本"
    val titles = linkedMapOf(
        "ver" to "内核版本", "uptime" to "运行时间", "memory" to "物理内存",
        "pool" to "内核内存池", "commit" to "系统提交量", "counts" to "系统对象"
    )

    fun parse(input: String): List<String> {
        val commands = mutableListOf<String>()
        input.lineSequence().forEachIndexed { index, line ->
            val text = line.trim()
            val key = text.lowercase(Locale.ROOT)
            if (key.isNotEmpty()) {
                val echo = key.startsWith("echo ")
                require(key in titles || key == "date /t" || key == "time /t" || echo) {
                    "第 ${index + 1} 行无法识别。可用命令有 $COMMANDS，请每行输入一条。"
                }
                require(commands.size < 32) { "每次最多执行 32 行诊断命令" }
                commands.add(if (echo) "echo " + text.drop(5) else key)
            }
        }
        require(commands.isNotEmpty()) { "请先输入诊断命令" }
        return commands
    }

    fun format(key: String, stats: JSONObject): String {
        fun bytes(field: String): String {
            val n = stats.getLong("${field}_bytes")
            return when {
                n >= (1L shl 30) -> String.format(Locale.ROOT, "%.2f GiB", n / 1073741824.0)
                n >= (1L shl 20) -> String.format(Locale.ROOT, "%.1f MiB", n / 1048576.0)
                else -> "${n / 1024} KiB"
            }
        }
        return when (key) {
            "date /t" -> stats.getString("local_time").substringBefore('T')
            "time /t" -> stats.getString("local_time").substringAfter('T')
            "ver" -> "Windows NT ${stats.getString("version")} · 页大小 ${bytes("page")}"
            "uptime" -> stats.getLong("uptime_s").let {
                "${it / 86400} 天 ${it / 3600 % 24} 小时 ${it / 60 % 60} 分 ${it % 60} 秒"
            }
            "memory" -> "可用 ${bytes("available")} / 共 ${bytes("physical")}\n系统缓存 ${bytes("cache")}"
            "pool" -> "共 ${bytes("kernel")} · 分页池 ${bytes("paged")}\n非分页池 ${bytes("nonpaged")}"
            "commit" -> "当前 ${bytes("commit")} / 上限 ${bytes("limit")}\n峰值 ${bytes("peak")}"
            "counts" -> "${stats.getLong("processes")} 个进程 · ${stats.getLong("threads")} 个线程 · ${stats.getLong("handles")} 个句柄"
            else -> error("未知诊断命令")
        }
    }

    fun render(commands: List<String>, stats: JSONObject) = commands.joinToString("\n") { key ->
        if (key.startsWith("echo ")) key.drop(5)
        else {
            val label = titles[key]?.let { " · $it" }.orEmpty()
            "> $key$label\n${format(key, stats)}"
        }
    }
}

class KernelStatsActivity : WorkspaceActivity() {
    private var busy by mutableStateOf(false)
    private var rows by mutableStateOf<Map<String, String>>(emptyMap())
    private var ratios by mutableStateOf<Map<String, Float>>(emptyMap())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content {
            Page("Windows 内核工具") {
                SectionCard {
                    Note("读取当前电脑的性能计数器，无需管理员权限。")
                    Action(if (busy) "正在读取…" else "刷新统计", enabled = !busy, primary = true) { refresh() }
                }
                if (rows.isNotEmpty()) SectionCard("系统快照") {
                    rows.forEach { (key, value) ->
                        val ratio = ratios[key]
                        val percent = ratio?.let { " · 已用 ${(it * 100).roundToInt()}%" }.orEmpty()
                        InfoItem("${KernelDiagnostics.titles[key]} · $key$percent", value)
                        if (ratio != null) Progress(ratio)
                    }
                    Note("在首页控制台选择「多行诊断」，每行输入一条英文命令即可一起查询。")
                }
            }
        }
        refresh()
    }

    private fun refresh() {
        if (busy) return
        busy = true
        task {
            try {
                status("正在读取内核统计…")
                rows = emptyMap()
                val stats = pinnedCall(origin, "kernel_stats").getJSONObject("stats")
                ratios = buildMap {
                    val physical = stats.getLong("physical_bytes")
                    val limit = stats.getLong("limit_bytes")
                    if (physical > 0) put("memory", (1f - stats.getLong("available_bytes").toFloat() / physical).coerceIn(0f, 1f))
                    if (limit > 0) put("commit", (stats.getLong("commit_bytes").toFloat() / limit).coerceIn(0f, 1f))
                }
                rows = KernelDiagnostics.titles.keys.associateWith { KernelDiagnostics.format(it, stats) }
                status("更新于 ${DateFormat.getTimeInstance().format(Date())}")
            } finally {
                busy = false
            }
        }
    }
}
