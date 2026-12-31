package com.aicode.lancmd

import android.content.DialogInterface
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.aicode.lancmd.net.ConnectionManager
import com.aicode.lancmd.net.AgentClient
import com.aicode.lancmd.net.joinPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

/** A directory must be successfully listed before it can be selected. */
class RemoteDirectoryPicker(private val activity: AppCompatActivity,private val expectedClient:AgentClient?=null) {
    fun show(initial: String, selected: (String) -> Unit) {
        val client = expectedClient ?: runCatching { ConnectionManager.sessionClient() }.getOrElse { return }
        if(client.closed || runCatching { ConnectionManager.sessionClient() }.getOrNull()!==client)return
        val panel = DirectoryPanel(activity)
        val dialog = WorkspaceDialog.Builder(activity).setTitle("选择电脑目标文件夹").setView(panel.body)
            .setPositiveButton("选择此文件夹", null).setNegativeButton("取消", null).create()
        var job: Job? = null
        var current = ""
        var parent = ""
        var sequence = 0
        suspend fun call(cmd: String, params: JSONObject = JSONObject()): JSONObject {
            check(ConnectionManager.sessionClient() === client) { "连接已切换，请重新选择目标电脑" }
            val result = client.call(cmd, params)
            check(ConnectionManager.sessionClient() === client) { "连接已切换，请重新选择目标电脑" }
            check(result.optBoolean("ok")) { result.optString("error", "读取目录失败") }
            return result
        }
        fun load(path: String, discover: Boolean = false) {
            job?.cancel()
            val request = ++sequence
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = false
            panel.listEnabled = false; panel.upEnabled = false
            panel.message = "正在读取文件夹…"
            job = activity.lifecycleScope.launch {
                try {
                    if (discover) {
                        val storage = call("storage").getJSONArray("drives")
                        for (i in 0 until storage.length()) {
                            val root = storage.getJSONObject(i).getString("path")
                            panel.addDrive(root) { load(root) }
                        }
                    }
                    val result = call("ls", JSONObject().put("path", path))
                    if (request != sequence || !dialog.isShowing) return@launch
                    current = result.getString("path")
                    parent = result.optString("parent", current)
                    panel.path = current
                    val items = result.getJSONArray("items")
                    val folders = (0 until items.length()).map { items.getJSONObject(it) }
                        .filter { it.optBoolean("dir") }.map { it.getString("name") }.sortedBy { it.lowercase() }
                    panel.display(folders) { name -> load(joinPath(current, name)) }
                    panel.listEnabled = true; panel.upEnabled = parent.isNotBlank() && parent != current
                    dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = true
                    panel.message = if (folders.isEmpty()) "此目录没有子文件夹，可直接选择当前文件夹" else "${folders.size} 个文件夹 · 选择当前文件夹作为接收位置"
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (request == sequence) {
                        panel.message = "${e.message ?: "无法读取目录"}。请选择磁盘重试。"
                        panel.upEnabled = current.isNotBlank() && parent != current
                    }
                }
            }
        }
        panel.onParent { load(parent) }
        dialog.setOnDismissListener { sequence++; job?.cancel() }
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                if (current.isNotBlank() && ConnectionManager.isConnected() &&
                    runCatching { ConnectionManager.sessionClient() === client }.getOrDefault(false)) {
                    dialog.dismiss(); selected(current)
                } else panel.message = "连接已切换，请关闭后重新选择目标电脑"
            }
            load(initial, discover = true)
        }
        dialog.show()
    }
}
