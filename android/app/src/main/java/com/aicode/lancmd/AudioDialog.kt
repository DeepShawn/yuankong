package com.aicode.lancmd

import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.aicode.lancmd.net.ConnectionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

class AudioDialog(private val activity: AppCompatActivity) {
    fun show() {
        val client = runCatching { ConnectionManager.sessionClient() }.getOrElse { return }
        val panel = AudioPanel(activity)
        var volume = 0
        var muted = false
        var loaded = false
        var job: Job? = null
        val dialog = WorkspaceDialog.Builder(activity).setTitle("电脑音量").setView(panel.body).setNegativeButton("关闭", null).create()
        fun update(params: JSONObject = JSONObject().put("action", "get")) {
            if (job?.isActive == true) return
            panel.busy()
            job = activity.lifecycleScope.launch {
                try {
                    check(ConnectionManager.sessionClient() === client) { "连接已切换，请重新打开音量面板" }
                    val result = client.call("audio", params)
                    check(ConnectionManager.sessionClient() === client) { "连接已切换，请重新打开音量面板" }
                    check(result.optBoolean("ok")) {
                        val error = result.optString("error", "读取音量失败")
                        if (error.contains("未知命令")) "$error，请更新 Windows 接收端至 1.7.0" else error
                    }
                    volume = result.getInt("volume"); muted = result.getBoolean("muted"); loaded = true
                    panel.display(volume, muted)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { loaded = false; panel.message = e.message ?: "读取音量失败" }
                finally { panel.ready(loaded) }
            }
        }
        panel.bind(
            change = { percent -> update(JSONObject().put("action", "set").put("volume", percent.coerceIn(0, 100))) },
            toggle = { update(JSONObject().put("action", "set").put("muted", !muted)) },
            refresh = { update() }
        )
        dialog.setOnDismissListener { job?.cancel() }
        dialog.setOnShowListener { update() }
        dialog.show()
    }
}
