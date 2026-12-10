package com.example.notificationhistory

import android.app.Notification
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class HistoryDbTest {
    private lateinit var context: Context
    private lateinit var db: HistoryDb
    private lateinit var filename: String
    private fun snapshot(text: String = "第一条", time: Long = 100, key: String = "app|1", ongoing: Boolean = false) =
        NotificationSnapshot(key, "example.app", "测试应用", "耳诵测试", text, time, time + 1, ongoing)
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        filename = "test-${UUID.randomUUID()}.db"
        db = HistoryDb(context, filename)
    }
    @After fun cleanup() {
        db.close()
        for (suffix in listOf("", "-wal", "-shm")) File(context.noBackupFilesDir, filename + suffix).delete()
    }
    @Test fun burstUpdatesKeepEveryReceivedVersion() {
        for (i in 1..120) assertTrue(db.insert(snapshot("消息 $i", 100L + i)))
        val page1 = db.page(limit = 60)
        val page2 = db.page(beforeId = page1.records.last().id, limit = 60)
        assertEquals(120L, page1.total); assertTrue(page1.hasMore); assertFalse(page2.hasMore)
        assertEquals(120, (page1.records + page2.records).map { it.id }.distinct().size)
        assertEquals("消息 120", page1.records.first().snapshot.body)
        assertEquals("消息 1", page2.records.last().snapshot.body)
    }
    @Test fun replayAfterReopeningDoesNotDuplicateHistory() {
        val event = snapshot()
        db.insert(event); db.close(); db = HistoryDb(context, filename)
        assertFalse(db.insert(event.copy(receivedAt = 800, recovered = true)))
        assertEquals(1L, db.page().total)
    }
    @Test fun notificationRemovalKeepsTextAcrossDatabaseReopen() {
        db.insert(snapshot()); db.markRemoved("app|1", 100)
        db.close(); db = HistoryDb(context, filename)
        val record = db.page().records.single()
        assertTrue(record.dismissed); assertEquals("第一条", record.snapshot.body)
    }
    @Test fun deletingARecordCannotBeUndoneByActiveScan() {
        val event = snapshot(); db.insert(event)
        db.delete(db.page().records.single().id)
        db.close(); db = HistoryDb(context, filename)
        assertFalse(db.insert(event.copy(recovered = true))); assertEquals(0L, db.page().total)
    }
    @Test fun normalRepeatedTextIsStillANewNotification() {
        db.insert(snapshot("好的", 100)); db.insert(snapshot("好的", 101))
        assertEquals(2L, db.page().total)
    }
    @Test fun ongoingHeartbeatIsSuppressedButContentChangesAreKept() {
        db.insert(snapshot("下载中", 100, ongoing = true))
        assertFalse(db.insert(snapshot("下载中", 101, ongoing = true)))
        assertTrue(db.insert(snapshot("完成", 102, ongoing = true)))
        assertTrue(db.insert(snapshot("下载中", 103, ongoing = true)))
        assertEquals(3L, db.page().total)
        db.markRemoved("app|1", 103)
        assertTrue(db.insert(snapshot("下载中", 104, ongoing = true)))
    }
    @Test fun literalSearchAndAppFilterAreIndependent() {
        db.insert(snapshot("进度 50%_\\done", key = "first"))
        db.insert(snapshot("另一条").copy(packageName = "other.app", notificationKey = "second"))
        assertEquals(1, db.page(query = "50%_\\").records.size)
        assertEquals(0, db.page(query = "50%_\\", packageName = "other.app").records.size)
        assertEquals(1, db.page(packageName = "other.app").records.size)
        assertEquals(2, db.page().apps.size)
    }
    @Test fun clearRemovesAllRecordsAndFilters() {
        db.insert(snapshot()); db.clear()
        assertEquals(0L, db.page().total); assertTrue(db.page().apps.isEmpty())
        assertTrue(db.insert(snapshot("新的", 200)))
    }
    @Test fun messagingStylePreservesAllTextsInTheSnapshot() {
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("我").build())
            .addMessage("一", 100, Person.Builder().setName("小明").build())
            .addMessage("二", 101, Person.Builder().setName("小明").build())
            .addMessage("三", 102, Person.Builder().setName("小红").build())
        val notification = NotificationCompat.Builder(context, "test").setSmallIcon(android.R.drawable.ic_dialog_info).setStyle(style).build()
        assertEquals("小明：一\n小明：二\n小红：三", NotificationContent.body(notification))
    }
    @Test fun textLinesTakePriorityOverDuplicatePlainText() {
        val notification = Notification.Builder(context, "test").setContentText("第二条").build()
        notification.extras.putCharSequenceArray(Notification.EXTRA_TEXT_LINES, arrayOf("第一条", "第二条"))
        assertEquals("第一条\n第二条", NotificationContent.body(notification))
    }
}
