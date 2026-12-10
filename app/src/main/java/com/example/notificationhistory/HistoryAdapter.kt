package com.example.notificationhistory

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.DiffUtil
import androidx.paging.PagingDataAdapter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryAdapter(private val select: (HistoryRecord) -> Unit) : PagingDataAdapter<HistoryRecord, HistoryAdapter.Holder>(DIFF) {
    private val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_notification, parent, false))
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val record = getItem(position) ?: return
        val s = record.snapshot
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
    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<HistoryRecord>() {
            override fun areItemsTheSame(oldItem: HistoryRecord, newItem: HistoryRecord) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: HistoryRecord, newItem: HistoryRecord) = oldItem == newItem
        }
    }
}
