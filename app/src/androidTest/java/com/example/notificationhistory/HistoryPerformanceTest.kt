package com.example.notificationhistory

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.paging.PagingSource
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.system.measureNanoTime

@RunWith(AndroidJUnit4::class)
class HistoryPerformanceTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun seed(db: HistoryDb, count: Int) {
        val sql = db.writableDatabase
        sql.beginTransaction()
        try {
            sql.compileStatement("""INSERT INTO records(notification_key,package_name,app_label,title,body,posted_at,received_at,ongoing,summary,recovered)
                VALUES(?,?,?,?,?,?,?,0,0,0)""").use { statement ->
                for (i in 1..count) {
                    statement.bindString(1, "synthetic|$i"); statement.bindString(2, "example.app${i % 10}")
                    statement.bindString(3, "模拟应用 ${i % 10}"); statement.bindString(4, "模拟通知 $i")
                    statement.bindString(5, "synthetic $i " + "这是用于性能测试的长通知正文。".repeat(70))
                    statement.bindLong(6, 1_700_000_000_000L + i); statement.bindLong(7, 1_700_000_000_000L + i)
                    statement.executeInsert()
                }
            }
            sql.setTransactionSuccessful()
        } finally { sql.endTransaction() }
    }
    @Test fun tenThousandRowsSupportDeepAndReversePagingAndCompleteDetails() = runBlocking<Unit> {
        val name = "performance-${UUID.randomUUID()}.db"
        val db = HistoryDb(context, name)
        try {
            seed(db, 10_000)
            val source = HistoryPagingSource(db, "", null)
            val first = source.load(PagingSource.LoadParams.Refresh(null, 60, false)) as PagingSource.LoadResult.Page<Long, HistoryRecord>
            val next = source.load(PagingSource.LoadParams.Append(first.nextKey!!, 60, false)) as PagingSource.LoadResult.Page<Long, HistoryRecord>
            val back = source.load(PagingSource.LoadParams.Prepend(next.prevKey!!, 60, false)) as PagingSource.LoadResult.Page<Long, HistoryRecord>
            assertEquals(first.data.map { it.id }, back.data.map { it.id })
            assertTrue(first.data.none { row -> next.data.any { it.id == row.id } })
            assertTrue(first.data.first().snapshot.body.length <= 600)
            assertTrue(db.find(first.data.first().id)!!.snapshot.body.length > 600)
            val samples = mutableListOf<Double>()
            repeat(40) { index ->
                val elapsed = measureNanoTime {
                    val page = db.window("", null, 10_000L - index * 240, PageDirection.OLDER, 60)
                    assertEquals(60, page.records.size)
                }
                samples += elapsed / 1_000_000.0
            }
            var stats: HistorySummary? = null
            val summaryMs = measureNanoTime { stats = db.summary() } / 1_000_000.0
            assertEquals(10_000L, stats!!.total); assertEquals(10, stats!!.apps.size)
            android.util.Log.i("HistoryPerf", "rows=10000 page_query_p95_ms=${samples.sorted()[37]} summary_ms=$summaryMs")
        } finally {
            db.close(); for (suffix in listOf("", "-wal", "-shm")) File(context.noBackupFilesDir, name + suffix).delete()
        }
    }
    private fun <T> onMain(block: () -> T): T {
        val task = FutureTask(block)
        Handler(Looper.getMainLooper()).post(task)
        return task.get(5, TimeUnit.SECONDS)
    }

    private fun awaitCondition(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(50)
        }
        fail(message)
    }

    @Test(timeout = 60_000) fun longScrollDropsOldPagesAndReloadsThemWithoutGrowingTheWholeList() {
        // This is the isolated .debug application, never the user's production database.
        assertTrue(context.packageName.endsWith(".debug"))
        HistoryDb(context).use { db -> db.clear(); seed(db, 10_000) }
        val frames = ConcurrentLinkedQueue<Double>()
        val thread = HandlerThread("frame-metrics").apply { start() }
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, _ ->
            if (frame.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L)
                frames.add(frame.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000.0)
        }
        var maxCached = 0
        var smallestLoaded = Long.MAX_VALUE
        var activity: MainActivity? = null
        try {
            // Launch from the shell on devices that restrict instrumentation background launches.
            // Explicit deadlines avoid waiting indefinitely for instrumentation's global idle state.
            val command = "am start -n ${context.packageName}/${MainActivity::class.java.name}"
            ParcelFileDescriptor.AutoCloseInputStream(
                InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
            ).use { it.readBytes() }
            awaitCondition("Test activity did not resume") {
                activity = onMain {
                    ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                        .filterIsInstance<MainActivity>().firstOrNull()
                }
                activity != null
            }
            val screen = activity!!
            awaitCondition("First page did not load") {
                onMain { (screen.findViewById<RecyclerView>(R.id.historyList).adapter?.itemCount ?: 0) > 0 }
            }
            val initialTop = onMain {
                screen.window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
                (screen.findViewById<RecyclerView>(R.id.historyList).adapter as HistoryAdapter).snapshot().items.first().id
            }
            for (direction in listOf(1, -1)) repeat(30) {
                onMain {
                    val list = screen.findViewById<RecyclerView>(R.id.historyList)
                    list.scrollBy(0, direction * list.height * 4)
                    val adapter = list.adapter as HistoryAdapter
                    maxCached = maxOf(maxCached, adapter.itemCount)
                    smallestLoaded = minOf(smallestLoaded, adapter.snapshot().items.lastOrNull()?.id ?: Long.MAX_VALUE)
                }
                Thread.sleep(130)
            }
            assertTrue("Did not scroll beyond initial cache", smallestLoaded < initialTop - 300)
            assertTrue("Unbounded cached list: $maxCached", maxCached <= 360)
            awaitCondition("Dropped newest pages did not reload on reverse scroll") {
                onMain {
                    (screen.findViewById<RecyclerView>(R.id.historyList).adapter as HistoryAdapter)
                        .snapshot().items.firstOrNull()?.id == initialTop
                }
            }
            assertTrue("No rendered frames captured", frames.isNotEmpty())
        } finally {
            onMain { activity?.let { it.window.removeOnFrameMetricsAvailableListener(listener); it.finish() } }
            thread.quitSafely()
        }
        val sorted = frames.sorted()
        android.util.Log.i("HistoryPerf", "rows=10000 max_cached=$maxCached smallest_id=$smallestLoaded frames=${sorted.size} frame_p95_ms=${sorted.getOrNull((sorted.size * 0.95).toInt())}")
    }
}
