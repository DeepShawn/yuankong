package com.aicode.lancmd

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText

internal class ProcessPanel(
    private val ctx: Context,
    private val search: (String) -> Unit,
    private val sort: () -> Unit,
    private val refresh: () -> Unit,
    private val help: () -> Unit,
    private val select: (ProcessDialog.Proc) -> Unit,
    private val singleAction: (ProcessDialog.Proc) -> Unit
) {
    private var rows = ProcessRows()
    val body: View = LayoutInflater.from(ctx).inflate(R.layout.dialog_process, null)
    private val adapter: Adapter
    private val tvCount: TextView
    private val pbLoading: ProgressBar
    private val tvEmpty: TextView
    private val btnSort: MaterialButton
    private val btnRefresh: MaterialButton
    private val etSearch: TextInputEditText
    private val tvPrivilege: TextView

    init {
        val rv = body.findViewById<RecyclerView>(R.id.rvProcess)
        tvCount = body.findViewById(R.id.tvCount)
        pbLoading = body.findViewById(R.id.pbLoading)
        tvEmpty = body.findViewById(R.id.tvEmpty)
        btnSort = body.findViewById(R.id.btnSortMem)
        etSearch = body.findViewById(R.id.etSearch)
        tvPrivilege = body.findViewById(R.id.tvPrivilege)
        tvPrivilege.setOnClickListener { help() }

        adapter = Adapter()
        rv.layoutManager = LinearLayoutManager(ctx)
        rv.adapter = adapter

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                search(s?.toString().orEmpty())
            }
        })

        btnRefresh = body.findViewById(R.id.btnRefresh)
        btnRefresh.setOnClickListener { refresh() }
        btnSort.setOnClickListener { sort() }
    }

    fun display(data: ProcessRows) {
        val refreshList = rows.items != data.items || rows.selected != data.selected || rows.selfPid != data.selfPid
        rows = data
        tvPrivilege.text = rows.privilege
        tvCount.text = rows.count
        tvEmpty.text = rows.empty
        tvEmpty.visibility = if (rows.empty.isEmpty()) View.GONE else View.VISIBLE
        pbLoading.visibility = if (rows.busy) View.VISIBLE else View.GONE
        btnRefresh.isEnabled = !rows.busy
        btnSort.text = rows.sorting
        btnSort.isEnabled = rows.filterEnabled
        etSearch.isEnabled = rows.filterEnabled
        if (refreshList) adapter.notifyDataSetChanged()
    }

    private inner class Adapter : RecyclerView.Adapter<Adapter.VH>() {

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val mark: View = v.findViewById(R.id.vMark)
            val name: TextView = v.findViewById(R.id.tvName)
            val meta: TextView = v.findViewById(R.id.tvMeta)
            val kill: ImageView = v.findViewById(R.id.ivKill)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_process, parent, false))

        override fun getItemCount(): Int = rows.items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val p = rows.items[position]
            val isSelf = p.pid == rows.selfPid
            val isProtected = rows.isProtected(p)
            val isSelected = rows.selected.contains(p.pid)

            holder.name.text = p.name
            holder.meta.text = rows.detail(p)

            holder.name.setTextColor(
                Themes.color(ctx, if (isSelf) R.color.warn else R.color.text)
            )
            holder.name.setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            holder.mark.visibility = if (isSelected) View.VISIBLE else View.INVISIBLE
            holder.kill.visibility = if (isProtected) View.INVISIBLE else View.VISIBLE
            holder.itemView.setBackgroundColor(
                if (isSelected) Themes.color(ctx, R.color.surface_variant)
                else android.graphics.Color.TRANSPARENT
            )

            holder.itemView.setOnClickListener { select(p) }
            holder.kill.setOnClickListener { if (!isProtected) singleAction(p) }
        }
    }
}
