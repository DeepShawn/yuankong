package com.aicode.lancmd

import android.content.Context
import androidx.core.content.edit

/** Miuix 版的工具目录：把共用工具表重新归类并合并相近入口，另存常用与最近使用。 */
internal object HomeCatalog {
    const val MAX_PINS = 6
    private const val MAX_RECENT = 3
    private const val FILE = "miuix_home"
    private const val PINS = "pins"
    private const val RECENT = "recent"
    private val defaultPins = listOf("远程桌面", "文件管理", "剪贴板", "电脑音量")

    /** 一个入口可以覆盖几个相近工具；[choose] 表示点开后先让用户选。 */
    class Entry(
        val title: String, val detail: String,
        val tools: List<ToolNavigator.Tool>, val choose: Boolean = false
    ) {
        val icon get() = tools.first().icon
        val requiresConnection = tools.all { it.requiresConnection }

        /** 默认打开第一个；离线时改用不需要连接的那个（全景录制可离线进入）。 */
        fun target(connected: Boolean) =
            tools.firstOrNull { connected || !it.requiresConnection } ?: tools.first()
    }

    val groups: Map<String, List<Entry>> by lazy {
        val shared = ToolNavigator.groups.values.flatten().associateBy { it.title }
        fun tool(title: String) = shared.getValue(title)
        fun one(title: String) = Entry(title, tool(title).detail, listOf(tool(title)))
        fun several(vararg titles: String) = titles.map { one(it) }
        linkedMapOf(
            "控制" to several("远程桌面", "虚拟键盘", "剪贴板", "发送消息", "滚动公告", "浏览器",
                "应用快捷控制", "手势回放", "桌面背景"),
            "音视频" to several("电脑音量", "摄像头共享") +
                Entry("录音与录屏", "麦克风、屏幕、摄像头和全景录制", listOf(tool("录音与录屏"), tool("全景录制"))) +
                several("摄像头与麦克风", "摄像头访问提醒"),
            "文件" to listOf(
                Entry("文件管理", "浏览、传输、编辑和全盘搜索", listOf(tool("文件管理"), tool("文件搜索")))
            ) + several("文件密码锁", "U 盘与移动设备"),
            "应用与系统" to several("任务管理器", "应用中心", "运行中的窗口", "应用锁") +
                Entry("定时任务", "延迟命令与全局延迟", listOf(tool("延迟命令"), tool("全局延迟")), choose = true) +
                several("高权限", "Windows 内核工具", "开机与热点启动", "本地升级", "注册表编辑器", "接收端自我维护"),
            "网络" to several("网络管理", "局域网电脑", "AdGuard Home 网站守护", "公网联机")
        )
    }

    private val entries by lazy { groups.values.flatten().associateBy { it.title } }

    fun find(title: String) = entries[title]

    /** 沿用共用搜索的匹配与排序，合并入口里任一工具命中即算命中。 */
    fun search(query: String): Map<String, List<Entry>> {
        val ranked = searchTools(ToolNavigator.groups, query).values.flatten()
        val text = query.trim()
        fun rank(entry: Entry): Int = if (entry.title.equals(text, ignoreCase = true)) -1 else
            entry.tools.mapNotNull { tool -> ranked.indexOf(tool).takeIf { it >= 0 } }.minOrNull()
                ?: if (entry.title.contains(text, ignoreCase = true)) ranked.size else Int.MAX_VALUE
        return groups.map { (group, list) ->
            group to list.filter { rank(it) != Int.MAX_VALUE }.sortedBy { rank(it) }
        }.filter { it.second.isNotEmpty() }.sortedBy { rank(it.second.first()) }.toMap()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun read(context: Context, key: String, fallback: List<String>): List<String> {
        val stored = prefs(context).getString(key, null) ?: return fallback
        return stored.split('\n').filter { it in entries }
    }

    private fun write(context: Context, key: String, titles: List<String>): List<String> {
        prefs(context).edit { putString(key, titles.joinToString("\n")) }
        return titles
    }

    fun pins(context: Context) = read(context, PINS, defaultPins)

    /** 返回新的常用列表；已满时返回 null，列表不变。 */
    fun togglePin(context: Context, title: String): List<String>? {
        val current = pins(context)
        if (title in current) return write(context, PINS, current - title)
        if (current.size >= MAX_PINS) return null
        return write(context, PINS, current + title)
    }

    fun recent(context: Context) = read(context, RECENT, emptyList())

    fun opened(context: Context, title: String) =
        write(context, RECENT, (listOf(title) + (recent(context) - title)).take(MAX_RECENT))
}
