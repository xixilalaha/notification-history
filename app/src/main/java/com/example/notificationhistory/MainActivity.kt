package com.example.notificationhistory

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.addTextChangedListener
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private val main = Handler(Looper.getMainLooper())
    private val repo by lazy { HistoryRepository.get(this) }
    private lateinit var adapter: HistoryAdapter
    private lateinit var list: RecyclerView
    private lateinit var search: TextInputEditText
    private var selectedPackage: String? = null
    private var apps = emptyList<AppFilter>()
    private var generation = 0
    private var loading = false
    private var hasMore = false
    private var active = false
    private val reload = Runnable { load(false) }
    private val changed: () -> Unit = {
        updateStatus()
        if (list.canScrollVertically(-1)) findViewById<View>(R.id.refreshButton).visibility = View.VISIBLE
        else { main.removeCallbacks(reload); main.postDelayed(reload, 300) }
    }
    private val statusPoll = object : Runnable {
        override fun run() { if (active) { updateStatus(); main.postDelayed(this, 2000) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        selectedPackage = savedInstanceState?.getString("package_filter")
        adapter = HistoryAdapter(::showRecord)
        list = findViewById(R.id.historyList)
        list.layoutManager = LinearLayoutManager(this); list.adapter = adapter
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val layout = recyclerView.layoutManager as LinearLayoutManager
                if (dy > 0 && !loading && hasMore && layout.findLastVisibleItemPosition() >= adapter.itemCount - 8) load(true)
            }
        })
        search = findViewById(R.id.searchInput)
        search.addTextChangedListener { main.removeCallbacks(reload); main.postDelayed(reload, 250) }
        findViewById<SwitchMaterial>(R.id.recordSwitch).apply {
            isChecked = repo.prefs.recording
            setOnCheckedChangeListener { _, checked ->
                repo.prefs.setRecording(checked)
                if (checked && hasAccess()) runCatching { NotificationListenerService.requestRebind(ComponentName(this@MainActivity, NotificationHistoryService::class.java)) }
                updateStatus()
            }
        }
        findViewById<MaterialButton>(R.id.accessButton).setOnClickListener { openAccess() }
        findViewById<MaterialButton>(R.id.filterButton).setOnClickListener { chooseApp() }
        findViewById<MaterialButton>(R.id.manageButton).setOnClickListener { manage() }
        findViewById<MaterialButton>(R.id.refreshButton).setOnClickListener { list.scrollToPosition(0); load(false) }
    }
    override fun onStart() {
        super.onStart(); active = true
        repo.observers.add(changed); main.post(statusPoll); load(false)
    }
    override fun onStop() {
        active = false; generation++; loading = false
        repo.observers.remove(changed); main.removeCallbacksAndMessages(null)
        super.onStop()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("package_filter", selectedPackage); super.onSaveInstanceState(outState)
    }
    private fun hasAccess(): Boolean {
        val component = ComponentName(this, NotificationHistoryService::class.java)
        return Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.split(':')?.any { ComponentName.unflattenFromString(it) == component } == true
    }
    private fun updateStatus() {
        val granted = hasAccess()
        findViewById<View>(R.id.accessButton).visibility = if (granted) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.statusText).text = repo.failure ?: when {
            !granted -> "尚未授权，暂时无法接收通知"
            !repo.prefs.recording -> "记录已暂停，已有历史继续保留"
            NotificationHistoryService.connected -> "正在记录新通知"
            else -> "已授权，等待系统连接"
        }
    }
    private fun openAccess() {
        runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .onFailure { Toast.makeText(this, "请在系统设置中搜索“通知使用权”并开启本应用", Toast.LENGTH_LONG).show() }
    }
    private fun load(more: Boolean) {
        if (!active || more && (loading || !hasMore)) return
        val request = if (more) generation else ++generation
        loading = true
        findViewById<View>(R.id.progress).visibility = View.VISIBLE
        if (!more) findViewById<View>(R.id.refreshButton).visibility = View.GONE
        repo.query(search.text?.toString().orEmpty(), selectedPackage, if (more) adapter.lastId else null) { result ->
            if (!active || request != generation) return@query
            loading = false; findViewById<View>(R.id.progress).visibility = View.GONE
            result.onSuccess { page ->
                apps = page.apps; hasMore = page.hasMore
                if (more) adapter.append(page.records) else adapter.replace(page.records)
                findViewById<TextView>(R.id.countText).text = getString(R.string.count, page.total, adapter.itemCount)
                findViewById<MaterialButton>(R.id.filterButton).text = apps.firstOrNull { it.packageName == selectedPackage }?.label
                    ?: selectedPackage ?: getString(R.string.all_apps)
                findViewById<View>(R.id.emptyState).visibility = if (adapter.itemCount == 0) View.VISIBLE else View.GONE
                val filtered = !search.text.isNullOrBlank() || selectedPackage != null
                findViewById<TextView>(R.id.emptyTitle).setText(if (filtered) R.string.no_matches else R.string.empty)
                findViewById<TextView>(R.id.emptyHint).setText(if (filtered) R.string.no_matches_hint else R.string.empty_hint)
            }.onFailure {
                Toast.makeText(this, "历史记录读取失败，请检查手机剩余空间", Toast.LENGTH_LONG).show()
            }
        }
    }
    private fun chooseApp() {
        val choices = apps.toList()
        val labels = listOf(getString(R.string.all_apps)) + choices.map { "${it.label}（${it.count}）" }
        val checked = if (selectedPackage == null) 0 else choices.indexOfFirst { it.packageName == selectedPackage } + 1
        MaterialAlertDialogBuilder(this).setTitle("按应用筛选")
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                selectedPackage = if (which == 0) null else choices[which - 1].packageName
                list.scrollToPosition(0); load(false); dialog.dismiss()
            }.setNegativeButton("取消", null).show()
    }
    private fun showRecord(record: HistoryRecord) {
        val s = record.snapshot
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val text = buildString {
            append(s.title.ifBlank { getString(R.string.no_title) }); append("\n\n")
            append(s.body.ifBlank { getString(R.string.no_body) }); append("\n\n")
            append("应用：${s.appLabel}\n${s.packageName}\n通知时间：${date.format(Date(s.postedAt))}\n记录时间：${date.format(Date(s.receivedAt))}")
            if (record.dismissed) append("\n这条通知已从通知栏移除，历史记录仍会保留。")
        }
        val content = TextView(this).apply {
            this.text = text; textSize = 15f; setTextIsSelectable(true)
            val pad = (24 * resources.displayMetrics.density).toInt(); setPadding(pad, pad / 2, pad, pad)
        }
        MaterialAlertDialogBuilder(this).setTitle("通知详情").setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("关闭", null).setNeutralButton("复制") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("通知内容", listOf(s.title, s.body).filter { it.isNotBlank() }.joinToString("\n")))
                Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("删除") { _, _ ->
                MaterialAlertDialogBuilder(this).setTitle("删除这条记录？").setMessage("删除后无法恢复，不影响原应用中的消息。")
                    .setPositiveButton("删除") { _, _ -> repo.delete(record.id); main.postDelayed(reload, 200) }
                    .setNegativeButton("取消", null).show()
            }.show()
    }
    private fun manage() {
        MaterialAlertDialogBuilder(this).setTitle("管理通知记录")
            .setItems(arrayOf("通知使用权设置", "记录与保存说明", "清空全部记录")) { _, which ->
                when (which) {
                    0 -> openAccess()
                    1 -> MaterialAlertDialogBuilder(this).setTitle("一直保留，手动删除")
                        .setMessage("记录仅保存在本机，不上传，也不参与云备份。关闭记录开关后，已有记录仍保留。\n\n仅能记录授权后系统送达的通知，无法恢复之前未收到的通知或读取被系统隐藏的正文。重连时会补录启用期间仍留在通知栏的通知。\n\n相同通知的重复回调会去重，内容更新会保留各版快照。常驻通知文字未变化时不会重复记录。\n\n卸载应用或清除应用数据也会删除记录。请留意手机存储空间。")
                        .setPositiveButton("知道了", null).show()
                    2 -> MaterialAlertDialogBuilder(this).setTitle("清空全部记录？")
                        .setMessage("所有历史记录将被永久删除。记录开关保持原状态，之后的新通知仍可继续记录。")
                        .setPositiveButton("全部删除") { _, _ -> repo.clear(); main.postDelayed(reload, 200) }
                        .setNegativeButton("取消", null).show()
                }
            }.show()
    }
}
