package com.aicode.lancmd

import android.content.DialogInterface
import android.content.Context
import androidx.lifecycle.LifecycleCoroutineScope
import com.aicode.lancmd.net.ConnectionManager
import com.aicode.lancmd.net.ConnectionManager.LogKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 进程管理 GUI：列表 + 搜索 + 排序 + 单个结束 + 批量结束。
 * 接收端回传自身 PID，界面禁止结束它，避免“点一下就自断连接”。
 */
class ProcessDialog(
    private val ctx: Context,
    private val scope: LifecycleCoroutineScope,
    private val onLog: (String, LogKind) -> Unit
) {
    data class Proc(
        val name: String,
        val pid: Int,
        val memBytes: Long,
        val memText: String,
        val session: String
    )

    private val all = ArrayList<Proc>()
    private val source=runCatching{ConnectionManager.sessionClient()}.getOrNull()
    private val shown = ArrayList<Proc>()
    private val selected = LinkedHashSet<Int>()
    private var selfPid = -1
    private var query = ""
    private var sortByMemory = true
    private var loading = false
    private var killing = false
    private var loadSequence = 0
    private var loadJob: Job? = null
    private var killJob: Job? = null

    private lateinit var dialog: WorkspaceDialog
    private lateinit var panel: ProcessPanel
    private var privilege = "电脑权限：正在读取…"
    private var empty = ""

    fun show() {
        panel = ProcessPanel(ctx,
            search = { query = it.trim().lowercase(); applyFilter() },
            sort = { sortByMemory = !sortByMemory; applyFilter() },
            refresh = ::load, help = ::showPrivilegeHelp,
            select = ::select, singleAction = ::killOne
        )
        dialog = WorkspaceDialog.Builder(ctx)
            .setTitle(R.string.process_title)
            .setView(panel.body)
            .setPositiveButton(R.string.end_process, null)
            .setNeutralButton("全选", null)
            .setNegativeButton("关闭", null)
            .create()

        dialog.setOnShowListener {
            dialog.markDestructive(DialogInterface.BUTTON_POSITIVE)
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener { killSelected() }
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener { toggleSelectAll() }
            updateCount()
        }
        dialog.setOnDismissListener { loadJob?.cancel(); killJob?.cancel() }
        dialog.show()
        load()
    }

    // ------------------------------------------------------------ 数据

    private fun load() {
        if (killing) return
        val sequence = ++loadSequence
        loadJob?.cancel()
        loading = true
        empty = ""
        updateCount()
        loadJob = scope.launch {
            try {
                val r = pinnedCall(source,"ps", JSONObject(), timeout = 25_000)
                if (sequence != loadSequence || !dialog.isShowing) return@launch
                if (!r.optBoolean("ok")) {
                    fail(r.optString("error", "获取进程失败"))
                    return@launch
                }
                selfPid = r.optInt("self_pid", -1)
                privilege = when (r.opt("admin") as? Boolean) {
                    true -> "电脑权限：管理员 · 点击查看权限说明"
                    false -> "电脑权限：标准用户 · 点击查看管理员启动说明"
                    null -> "电脑权限：未知 · 请更新接收端后刷新"
                }
                val items = r.optJSONArray("items")
                all.clear()
                if (items != null) {
                    for (i in 0 until items.length()) {
                        val o = items.getJSONObject(i)
                        all.add(
                            Proc(
                                name = o.optString("name", "?"),
                                pid = o.optInt("pid", -1),
                                memBytes = o.optLong("mem_bytes", 0),
                                memText = o.optString("mem", ""),
                                session = o.optString("session", "")
                            )
                        )
                    }
                }
                applyFilter()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (sequence == loadSequence && dialog.isShowing) fail(e.message ?: "获取进程失败")
            } finally {
                if (sequence == loadSequence) {
                    loading = false
                    if (dialog.isShowing) updateCount()
                }
            }
        }
    }

    private fun fail(msg: String) {
        all.clear(); shown.clear(); selected.clear()
        empty = msg
        privilege = "电脑权限：未能读取 · 点击查看说明"
        updateCount()
    }

    private fun applyFilter() {
        shown.clear()
        val list = all.filter {
            query.isEmpty() || it.name.lowercase().contains(query) || it.pid.toString() == query
        }
        val sorted = if (sortByMemory) {
            list.sortedByDescending { it.memBytes }
        } else {
            list.sortedBy { it.name.lowercase() }
        }
        shown.addAll(sorted)
        selected.retainAll(shown.filter { selectable(it) }.map { it.pid }.toSet())
        empty = if (shown.isEmpty()) ctx.getString(R.string.no_process) else ""
        updateCount()
    }

    private fun updateCount() {
        val sel = selected.count { pid -> shown.any { it.pid == pid } }
        val count = buildString {
            append("${shown.size} 个进程")
            if (all.size != shown.size) append(" / 共 ${all.size}")
            if (sel > 0) append("  ·  已选 $sel")
        }
        val targets = shown.filter { selectable(it) }
        val busy = loading || killing
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = !busy && sel > 0
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).apply {
            isEnabled = !busy && targets.isNotEmpty()
            text = if (targets.isNotEmpty() && targets.all { it.pid in selected }) "取消全选" else "全选"
        }
        panel.display(ProcessRows(
            items = shown.toList(), selected = selected.toSet(), selfPid = selfPid, privilege = privilege,
            count = count, empty = empty, sorting = ctx.getString(if (sortByMemory) R.string.sort_memory else R.string.sort_name),
            busy = busy, filterEnabled = !killing
        ))
    }

    private fun selectable(p: Proc) = p.pid > 1 && p.pid != selfPid

    private fun showPrivilegeHelp() {
        WorkspaceDialog.Builder(ctx)
            .setTitle("电脑接收端权限")
            .setMessage("在电脑打开新版 Start.exe，点击「管理员启动 / 重启」，并在 Windows UAC 中允许。\n\n如果已运行普通权限接收端，需要重启后权限才会改变，手机会短暂断开并自动重连。完成后刷新进程列表查看实际权限。\n\n管理员权限不等于系统最高权限；受保护的系统进程仍可能拒绝操作。")
            .setPositiveButton("知道了", null).show()
    }

    private fun toggleSelectAll() {
        if (loading || killing) return
        val targets = shown.filter { selectable(it) }
        if (targets.isEmpty()) return
        val allSelected = targets.all { selected.contains(it.pid) }
        if (allSelected) selected.removeAll(targets.map { it.pid }.toSet())
        else targets.forEach { selected.add(it.pid) }
        updateCount()
    }

    private fun killSelected() {
        if (loading || killing) return
        val targets = shown.filter { it.pid in selected && selectable(it) }
        if (targets.isEmpty()) return
        val names = targets.take(4).joinToString("、") { "${it.name}(${it.pid})" }
        val more = if (targets.size > 4) " 等 ${targets.size} 个进程" else ""

        WorkspaceDialog.Builder(ctx)
            .setTitle("结束 ${targets.size} 个进程")
            .setMessage("$names$more\n\n强制结束可能丢失未保存数据。")
            .setPositiveButton("结束") { _, _ ->
                doKill(targets)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun doKill(targets: List<Proc>) {
        if (loading || killing || targets.isEmpty()) return
        killing = true
        selected.removeAll(targets.map { it.pid }.toSet())
        updateCount()
        killJob = scope.launch {
            try {
                var ok = 0
                val failed = ArrayList<String>()
                for (p in targets) {
                    try {
                        val r = pinnedCall(
                            source,"kill",
                            JSONObject().put("pid", p.pid).put("force", true),
                            timeout = 15_000
                        )
                        if (r.optBoolean("ok")) {
                            ok++
                            onLog("已结束 ${p.name} (PID ${p.pid})", LogKind.OK)
                        } else {
                            failed.add("${p.name}: ${r.optString("error", "失败")}")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed.add("${p.name}: ${e.message}")
                    }
                }
                for (f in failed) onLog("结束失败 $f", LogKind.ERROR)
                if (failed.isEmpty()) onLog("已结束 $ok 个进程", LogKind.OK)
            } finally {
                killing = false
                if (dialog.isShowing) load()
            }
        }
    }

    private fun killOne(p: Proc) {
        if (loading || killing || !selectable(p)) return
        WorkspaceDialog.Builder(ctx)
            .setTitle("结束进程")
            .setMessage("${p.name}\nPID ${p.pid}  ·  ${p.memText}\n\n强制结束可能丢失未保存数据。")
            .setPositiveButton("结束") { _, _ -> doKill(listOf(p)) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun select(p: Proc) {
        if (loading || killing || p !in shown) return
        if (!selectable(p)) {
            onLog(if (p.pid == selfPid) "不能结束接收端自身，否则会断开连接" else "不能结束系统保留进程", LogKind.ERROR)
            return
        }
        if (!selected.remove(p.pid)) selected.add(p.pid)
        updateCount()
    }
}

internal data class ProcessRows(
    val items: List<ProcessDialog.Proc> = emptyList(),
    val selected: Set<Int> = emptySet(),
    val selfPid: Int = -1,
    val privilege: String = "",
    val count: String = "",
    val empty: String = "",
    val sorting: String = "",
    val busy: Boolean = true,
    val filterEnabled: Boolean = true
) {
    fun isProtected(p: ProcessDialog.Proc) = p.pid <= 1 || p.pid == selfPid

    fun detail(p: ProcessDialog.Proc) = buildString {
        append("PID ").append(p.pid)
        if (p.memText.isNotEmpty()) append("  ·  ").append(p.memText)
        if (p.session.isNotEmpty()) append("  ·  ").append(p.session)
        if (p.pid == selfPid) append("  ·  接收端自身")
        else if (isProtected(p)) append("  ·  系统保留进程")
    }
}
