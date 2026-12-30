package com.aicode.lancmd

import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/** 获取/查看电脑接收端的管理员权限，并进入需要高权限的操作页。 */
class PrivilegeActivity : WorkspaceActivity() {
    internal var busy by mutableStateOf(false)
    internal var admin by mutableStateOf(false)
    internal var system by mutableStateOf(false)
    internal var debug by mutableStateOf(false)
    internal var message by mutableStateOf("")
    internal var failed by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content {
            Page("高权限") {
                SectionCard("接收端权限") {
                    Note(when {
                        system -> "当前为 SYSTEM 最高权限"
                        admin -> "当前为管理员权限"
                        else -> "当前为标准用户权限，高级操作需要管理员接收端"
                    })
                    if (message.isNotBlank()) StatusNote(message, failed)
                    Action(if (busy) "正在读取…" else "刷新权限", enabled = !busy) { refresh() }
                    if (!admin) Action("如何获取管理员权限", enabled = !busy, primary = true) { elevate() }
                    if (admin && !debug) Note("调试特权未启用：结束系统进程可能受限。")
                }
                SectionCard("可以强制停止的操作") {
                    Note("管理员接收端下可：强制断开 U 盘/移动设备、停用或恢复摄像头与麦克风、结束系统进程（Windows 关键/受保护进程除外）。" +
                        "电脑端不会弹出任何窗口：需要管理员权限时，请在电脑上打开 Start.exe 点「管理员启动 / 重启」一次，然后回这里刷新。")
                    Action("U 盘与移动设备") { startActivity(Intent(this@PrivilegeActivity, DevicesActivity::class.java)) }
                    Action("摄像头与麦克风") { startActivity(Intent(this@PrivilegeActivity, PrivacyDevicesActivity::class.java)) }
                    Action("任务管理器") { startActivity(Intent(this@PrivilegeActivity, TaskManagerActivity::class.java)) }
                }
            }
        }
        refresh()
    }

    internal fun refresh() {
        if (busy) return
        busy = true
        task {
            try {
                val result = pinnedCall(origin, "privilege", JSONObject().put("action", "status"))
                admin = result.optBoolean("admin")
                system = result.optBoolean("system")
                debug = result.optBoolean("debug")
                message = if (admin) "接收端具有管理员权限" else "接收端为标准用户权限"
                failed = false
            } catch (e: Exception) {
                failed = true
                message = e.message ?: "读取权限失败"
            } finally {
                busy = false
            }
        }
    }

    internal fun elevate() {
        if (busy) return
        busy = true
        task {
            try {
                val result = pinnedCall(origin, "privilege", JSONObject().put("action", "elevate"))
                admin = result.optBoolean("admin", admin)
                failed = false
                message = result.optString("message", "已请求管理员权限")
            } catch (e: Exception) {
                failed = true
                message = e.message ?: "请求管理员权限失败"
            } finally {
                busy = false
            }
        }
    }
}
