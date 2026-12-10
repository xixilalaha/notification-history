package com.example.notificationhistory

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryAdapter(private val select: (HistoryRecord) -> Unit) : RecyclerView.Adapter<HistoryAdapter.Holder>() {
    private val records = mutableListOf<HistoryRecord>()
    private val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    val lastId get() = records.lastOrNull()?.id
    init { setHasStableIds(true) }
    fun replace(items: List<HistoryRecord>) { records.clear(); records.addAll(items); notifyDataSetChanged() }
    fun append(items: List<HistoryRecord>) {
        val oldSize = records.size
        val ids = records.mapTo(hashSetOf()) { it.id }
        records.addAll(items.filter { ids.add(it.id) })
        notifyItemRangeInserted(oldSize, records.size - oldSize)
    }
    override fun getItemCount() = records.size
    override fun getItemId(position: Int) = records[position].id
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_notification, parent, false))
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val record = records[position]; val s = record.snapshot
        holder.app.text = s.appLabel
        holder.time.text = time.format(Date(s.receivedAt))
        holder.title.text = s.title.ifBlank { holder.itemView.context.getString(R.string.no_title) }
        holder.body.text = s.body.ifBlank { holder.itemView.context.getString(R.string.no_body) }
        holder.state.text = buildList {
            if (s.ongoing) add("常驻通知")
            if (s.summary) add("通知摘要")
            if (s.recovered) add("重连补录")
            if (record.dismissed) add("已从通知栏移除")
        }.joinToString(" · ")
        holder.state.visibility = if (holder.state.text.isEmpty()) View.GONE else View.VISIBLE
        holder.itemView.setOnClickListener { select(record) }
    }
    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val app: TextView = view.findViewById(R.id.rowApp)
        val time: TextView = view.findViewById(R.id.rowTime)
        val title: TextView = view.findViewById(R.id.rowTitle)
        val body: TextView = view.findViewById(R.id.rowBody)
        val state: TextView = view.findViewById(R.id.rowState)
    }
}
