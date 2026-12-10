package com.example.notificationhistory

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import androidx.paging.Pager
import androidx.paging.PagingConfig

class HistoryRepository private constructor(context: Context) {
    private val app = context.applicationContext
    private val db = HistoryDb(app)
    val prefs = HistoryPrefs(app)
    private val writer = Executors.newSingleThreadExecutor()
    private val reader = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    val observers = CopyOnWriteArraySet<() -> Unit>()
    @Volatile var failure: String? = null; private set
    @Volatile private var cachedSummary: Pair<Long, HistorySummary>? = null
    private val revision = AtomicLong()

    fun record(snapshot: NotificationSnapshot) = write {
        if (prefs.recording && snapshot.postedAt >= prefs.since && db.insert(snapshot)) { invalidateSummary(); notifyChanged() }
    }
    fun removed(key: String, postedAt: Long) = write { db.markRemoved(key, postedAt); notifyChanged() }
    fun delete(id: Long) = write { db.delete(id); invalidateSummary(); notifyChanged() }
    fun clear() {
        // Advance immediately, so callbacks already in flight cannot restore cleared history.
        prefs.advanceSince(System.currentTimeMillis())
        write { db.clear(); invalidateSummary(); notifyChanged() }
    }
    fun pages(query: String, pkg: String?) = Pager(
        PagingConfig(pageSize = 60, initialLoadSize = 60, prefetchDistance = 15, maxSize = 240, enablePlaceholders = false)
    ) { HistoryPagingSource(db, query, pkg) }.flow

    fun summary(callback: (Result<HistorySummary>) -> Unit) {
        reader.execute {
            val currentRevision = revision.get()
            val result = runCatching { cachedSummary?.takeIf { it.first == currentRevision }?.second ?: db.summary().also {
                cachedSummary = currentRevision to it
            } }
            main.post { callback(result) }
        }
    }
    fun find(id: Long, callback: (Result<HistoryRecord?>) -> Unit) {
        reader.execute { val result = runCatching { db.find(id) }; main.post { callback(result) } }
    }
    private fun invalidateSummary() { revision.incrementAndGet(); cachedSummary = null }
    private fun write(block: () -> Unit) {
        writer.execute {
            try { block(); failure = null }
            catch (error: Exception) {
                failure = "记录未能保存，请检查手机剩余空间"
                // Exception messages can contain SQL values. Do not log notification content.
                Log.e("NotificationHistory", "Storage failure: ${error.javaClass.simpleName}")
                notifyChanged()
            }
        }
    }
    private fun notifyChanged() { main.post { observers.forEach { it() } } }
    companion object {
        @Volatile private var instance: HistoryRepository? = null
        fun get(context: Context): HistoryRepository = instance ?: synchronized(this) {
            instance ?: HistoryRepository(context).also { instance = it }
        }
    }
}
