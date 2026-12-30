package com.aicode.lancmd

import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.tesseraui.icons.TesseraIcons

internal enum class ToolCategory(val title: String, val examples: String, val icon: ImageVector) {
    DESKTOP("桌面控制", "远程桌面 · 键盘 · 壁纸", TesseraIcons.Sidebar),
    FILES("文件与存储", "搜索 · 文件锁 · U 盘", TesseraIcons.Folder),
    APPS("应用与进程", "应用 · 窗口 · 任务管理", TesseraIcons.Layers),
    NETWORK("连接与网络", "热点 · 蓝牙 · 网站守护", TesseraIcons.Wifi),
    MEDIA("音视频与录制", "摄像头 · 录屏 · 音量", TesseraIcons.Video),
    MESSAGES("消息与浏览", "公告 · 网页 · 剪贴板", TesseraIcons.MessageCircle),
    AUTOMATION("定时与手势", "延迟命令 · 手势回放", TesseraIcons.Clock),
    SYSTEM("系统与维护", "开机 · 升级 · 注册表", TesseraIcons.Settings);

    companion object {
        fun restore(value: String?): ToolCategory? = entries.firstOrNull { it.name == value } ?: when (value) {
            "共享与控制" -> DESKTOP
            "文件与设备" -> FILES
            "系统与应用" -> APPS
            "录制与自动化" -> AUTOMATION
            "连接与记录" -> NETWORK
            else -> null
        }
    }
}

internal object ToolNavigator {
    val shortcutTitles = listOf("远程桌面", "文件管理", "网络管理")

    sealed interface Destination {
        data class Screen(val type: Class<out WorkspaceActivity>, val kind: String = "") : Destination {
            fun intent(activity: AppCompatActivity) = Intent(activity, type).putExtra("kind", kind)
        }
        enum class Dialog : Destination { CLIPBOARD, VOLUME }
    }

    data class Tool(
        val title: String,
        val detail: String,
        val icon: ImageVector,
        val destination: Destination,
        val keywords: String = "",
        val requiresConnection: Boolean = true
    )

    private fun page(
        title: String, detail: String, icon: ImageVector, type: Class<out WorkspaceActivity>,
        keywords: String = "", kind: String = "", requiresConnection: Boolean = true
    ) = Tool(title, detail, icon, Destination.Screen(type, kind), keywords, requiresConnection)

    val groups = linkedMapOf(
        ToolCategory.DESKTOP to listOf(
            page("远程桌面", "共享电脑画面，使用触控、鼠标或键盘", TesseraIcons.Sidebar, DesktopActivity::class.java, "电脑屏幕 屏幕共享 远控"),
            page("虚拟键盘", "发送组合键、Win 键和文字", TesseraIcons.Key, ControlActivity::class.java, "按键 输入", kind = "input"),
            page("应用快捷控制", "希沃白板、WPS 和 QQ 的常用操作", TesseraIcons.Terminal, AppControlActivity::class.java, "翻页 演示"),
            page("桌面背景", "更换电脑壁纸和图片显示方式", TesseraIcons.Sidebar, WallpaperActivity::class.java, "桌面壁纸 换背景")
        ),
        ToolCategory.FILES to listOf(
            page("文件管理", "浏览、传输、预览、编辑和批量操作", TesseraIcons.Folder, StorageActivity::class.java, "电脑存储 WPS 文档 最后修改日期 占位文件"),
            page("文件搜索", "按照名称、路径或通配符查找文件", TesseraIcons.Search, FileSearchActivity::class.java, "索引 Everything 全盘搜索"),
            page("文件密码锁", "给文件加密码，支持按电脑时间解锁", TesseraIcons.Lock, FileLocksActivity::class.java, "加密 文件锁定"),
            page("U 盘与移动设备", "管理访问策略、安全弹出、断开和恢复", TesseraIcons.Package, DevicesActivity::class.java, "USB U盘 移动硬盘 手机 MTP")
        ),
        ToolCategory.APPS to listOf(
            page("应用中心", "浏览电脑软件，管理运行状态", TesseraIcons.Grid, ApplicationsActivity::class.java, "应用列表 软件列表 冻结 解冻"),
            page("任务管理器", "查看进程、CPU 和内存，支持多选结束", TesseraIcons.Layers, TaskManagerActivity::class.java, "进程列表 结束进程"),
            page("运行中的窗口", "切换、最小化或关闭桌面上打开的窗口", TesseraIcons.Sidebar, AppsActivity::class.java,
                "桌面窗口 运行中的桌面程序 窗口列表", requiresConnection = false),
            page("应用锁", "管理应用的启动限制", TesseraIcons.Lock, AppLocksActivity::class.java, "禁止应用 启动规则")
        ),
        ToolCategory.NETWORK to listOf(
            page("局域网电脑", "查看在线电脑、备注名和连接历史", TesseraIcons.Sidebar, ComputersActivity::class.java,
                "发现设备 切换电脑 机名", requiresConnection = false),
            page("网络管理", "移动热点、Wi-Fi、蓝牙、网卡和 DNS", TesseraIcons.Wifi, NetworkManagementActivity::class.java,
                "网络与蓝牙 无线 WiFi DHCP 热点客户端", requiresConnection = false),
            page("AdGuard Home 网站守护", "用手机浏览器打开已配置的 HTTPS 管理页", TesseraIcons.Globe,
                NetworkManagementActivity::class.java, "DNS 网站过滤 网站规则", kind = NetworkManagementActivity.WEBSITE_KIND,
                requiresConnection = false),
            page("公网联机", "使用 frpc 内网穿透连接电脑", TesseraIcons.Globe, TunnelActivity::class.java, "外网 FRP")
        ),
        ToolCategory.MEDIA to listOf(
            page("摄像头访问提醒", "指定摄像头开始使用时通知手机", TesseraIcons.Camera,
                CameraAlertsActivity::class.java, "隐私 相机 占用 监测 弹窗 通知"),
            page("摄像头共享", "查看电脑摄像头画面", TesseraIcons.Camera, MediaActivity::class.java, "相机 视频预览", kind = "camera"),
            page("录音与录屏", "录制麦克风、系统声音、屏幕和摄像头", TesseraIcons.Video, RecordingsActivity::class.java, "环境音 屏幕录制 摄像头录像"),
            page("全景录制", "桌面主画面、摄像头小窗和声音一起录制", TesseraIcons.Video, RecordingsActivity::class.java,
                "画中画 MP4", kind = "panorama", requiresConnection = false),
            page("摄像头与麦克风", "查看设备状态，开关设备或静音麦克风", TesseraIcons.Camera, PrivacyDevicesActivity::class.java, "隐私设备 禁用 恢复"),
            Tool("电脑音量", "调节输出音量和静音", TesseraIcons.Volume, Destination.Dialog.VOLUME, "系统音量 扬声器")
        ),
        ToolCategory.MESSAGES to listOf(
            page("发送消息", "向电脑发送带标题的消息", TesseraIcons.MessageCircle, ControlActivity::class.java, "文字通知", kind = "message"),
            page("滚动公告", "预览和设置公告的位置、样式与播放", TesseraIcons.MessageCircle, AnnouncementsActivity::class.java, "跑马灯 滚动消息"),
            page("浏览器", "把网址发到电脑浏览器打开", TesseraIcons.Globe, BrowserActivity::class.java, "打开网页 链接 WWW"),
            Tool("剪贴板", "读取或写回电脑剪贴板内容", TesseraIcons.Paste, Destination.Dialog.CLIPBOARD, "复制 粘贴")
        ),
        ToolCategory.AUTOMATION to listOf(
            page("全局延迟", "设置命令和操作的默认延迟，查看待执行任务", TesseraIcons.Clock, DelaysActivity::class.java,
                "计划 定时 全局命令延迟 全局操作延迟"),
            page("延迟命令", "按顺序执行命令列表", TesseraIcons.History, CommandsActivity::class.java, "定时执行 CMD PowerShell"),
            page("手势回放", "记录、保存和定时播放手势", TesseraIcons.Key, GesturesActivity::class.java, "手势记录 回放")
        ),
        ToolCategory.SYSTEM to listOf(
            page("高权限", "获取管理员权限，强制断开设备与结束系统进程", TesseraIcons.Lock,
                PrivilegeActivity::class.java, "管理员 提权 UAC 强制停止 U盘 摄像头 系统进程"),
            page("Windows 内核工具", "查看运行时间、内存池、提交量和句柄统计", TesseraIcons.Terminal,
                KernelStatsActivity::class.java, "内核版本 性能 诊断 内存 进程 线程 kernel"),
            page("开机与热点启动", "设置接收端自启、启动时开启热点与接收端端口", TesseraIcons.Settings,
                StartupNetworkActivity::class.java, "启动与网络 自动启动 启动项"),
            page("本地升级", "选择 ZIP 并更新 Windows 接收端", TesseraIcons.Download, UpgradeActivity::class.java, "本地更新 安装包 upgrade"),
            page("注册表编辑器", "浏览注册表，编辑并恢复备份", TesseraIcons.Terminal, RegistryActivity::class.java, "注册表 regedit"),
            page("接收端自我维护", "查看接收端状态和安装目录管理", TesseraIcons.Settings, SelfManageActivity::class.java, "接收端维护")
        )
    )

    // The standalone picker opens feature Activities directly; the two local dialogs belong to the console.
    val activityGroups = groups.mapValues { (_, tools) -> tools.filter { it.destination is Destination.Screen } }

    fun show(activity: AppCompatActivity) {
        activity.startActivity(Intent(activity, ToolLibraryActivity::class.java))
    }
}

class ToolLibraryActivity : WorkspaceActivity() {
    private var category by mutableStateOf<ToolCategory?>(null)
    private var query by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        category = ToolCategory.restore(savedInstanceState?.getString("category"))
        query = savedInstanceState?.getString("query").orEmpty()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = onBack()
        })
        content { Screen() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("category", category?.name)
        outState.putString("query", query)
        super.onSaveInstanceState(outState)
    }

    override fun onBack() {
        when {
            query.isNotEmpty() -> query = ""
            category != null -> category = null
            else -> super.onBack()
        }
    }

    @Composable
    private fun Screen() = FixedPage("工具库") {
        var fileDelay by remember { mutableStateOf(FileDelay.label(this@ToolLibraryActivity)) }
        ToolDirectory(
            groups = ToolNavigator.activityGroups,
            category = category,
            onSelect = { category = it },
            query = query,
            onQueryChange = { query = it },
            onOpen = { tool ->
                val screen = tool.destination as ToolNavigator.Destination.Screen
                startActivity(screen.intent(this@ToolLibraryActivity))
                finish()
            },
            modifier = Modifier.weight(1f)
        )
        Action("文件操作延迟 · $fileDelay", modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            FileDelay.choose(this@ToolLibraryActivity) { fileDelay = FileDelay.label(this@ToolLibraryActivity) }
        }
    }
}
