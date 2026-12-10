package com.example.notificationhistory

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/** Persistent snapshots, separate replay fingerprints, and no automatic retention deletion. */
class HistoryDb(context: Context, filename: String = "notifications.db") :
    SQLiteOpenHelper(context, File(context.noBackupFilesDir, filename).absolutePath, null, 1) {
    init { setWriteAheadLoggingEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE records (
            id INTEGER PRIMARY KEY AUTOINCREMENT, notification_key TEXT NOT NULL,
            package_name TEXT NOT NULL, app_label TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL,
            posted_at INTEGER NOT NULL, received_at INTEGER NOT NULL,
            ongoing INTEGER NOT NULL, summary INTEGER NOT NULL, recovered INTEGER NOT NULL,
            dismissed INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("CREATE INDEX records_package_id ON records(package_name, id DESC)")
        db.execSQL("CREATE INDEX records_key_post ON records(notification_key, posted_at)")
        db.execSQL("CREATE TABLE seen (event_hash TEXT PRIMARY KEY NOT NULL)")
        db.execSQL("CREATE TABLE ongoing_state (notification_key TEXT PRIMARY KEY NOT NULL, content_hash TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Database migration required: $oldVersion to $newVersion")
    }

    fun insert(snapshot: NotificationSnapshot): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val hash = snapshot.eventHash
            val exists = db.rawQuery("SELECT 1 FROM seen WHERE event_hash=?", arrayOf(hash)).use { it.moveToFirst() }
            if (exists) { db.setTransactionSuccessful(); return false }
            // Ongoing services often refresh their timestamp every second with identical text.
            if (snapshot.ongoing) {
                val previous = db.rawQuery("SELECT content_hash FROM ongoing_state WHERE notification_key=?", arrayOf(snapshot.notificationKey))
                    .use { if (it.moveToFirst()) it.getString(0) else null }
                if (previous == snapshot.contentHash) { db.setTransactionSuccessful(); return false }
            }
            db.insertOrThrow("seen", null, ContentValues().apply { put("event_hash", hash) })
            db.insertOrThrow("records", null, ContentValues().apply {
                put("notification_key", snapshot.notificationKey); put("package_name", snapshot.packageName)
                put("app_label", snapshot.appLabel); put("title", snapshot.title); put("body", snapshot.body)
                put("posted_at", snapshot.postedAt); put("received_at", snapshot.receivedAt)
                put("ongoing", if (snapshot.ongoing) 1 else 0); put("summary", if (snapshot.summary) 1 else 0)
                put("recovered", if (snapshot.recovered) 1 else 0)
            })
            if (snapshot.ongoing) db.insertWithOnConflict("ongoing_state", null, ContentValues().apply {
                put("notification_key", snapshot.notificationKey); put("content_hash", snapshot.contentHash)
            }, SQLiteDatabase.CONFLICT_REPLACE)
            else db.delete("ongoing_state", "notification_key=?", arrayOf(snapshot.notificationKey))
            db.setTransactionSuccessful()
            return true
        } finally { db.endTransaction() }
    }

    fun markRemoved(key: String, postedAt: Long) {
        writableDatabase.update("records", ContentValues().apply { put("dismissed", 1) },
            "notification_key=? AND posted_at<=? AND dismissed=0", arrayOf(key, postedAt.toString()))
        writableDatabase.delete("ongoing_state", "notification_key=?", arrayOf(key))
    }
    fun delete(id: Long) {
        // Keep only a one-way fingerprint, preventing a reconnect from resurrecting a deleted event.
        writableDatabase.delete("records", "id=?", arrayOf(id.toString()))
    }
    fun clear() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("records", null, null); db.delete("seen", null, null); db.delete("ongoing_state", null, null)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun page(query: String = "", packageName: String? = null, beforeId: Long? = null, limit: Int = 60): HistoryPage {
        val window = window(query, packageName, beforeId, PageDirection.OLDER, limit, preview = false)
        val stats = summary()
        return HistoryPage(window.records, stats.total, stats.apps, window.hasOlder)
    }
    fun window(query: String, packageName: String?, key: Long?, direction: PageDirection, limit: Int, preview: Boolean = true): HistoryWindow {
        val where = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (packageName != null) { where += "package_name=?"; args += packageName }
        if (query.isNotBlank()) {
            where += "(title LIKE ? ESCAPE '\\' OR body LIKE ? ESCAPE '\\' OR app_label LIKE ? ESCAPE '\\' OR package_name LIKE ? ESCAPE '\\')"
            repeat(4) { args += HistorySearch.pattern(query) }
        }
        val newer = direction == PageDirection.NEWER
        if (key != null) {
            where += when (direction) { PageDirection.NEWER -> "id>?"; PageDirection.OLDER -> "id<?"; PageDirection.REFRESH -> "id<=?" }
            args += key.toString()
        }
        // Fetch bounded previews for the list; read the complete body only when opening details.
        val columns = if (preview) arrayOf("id", "notification_key", "package_name", "app_label", "substr(title,1,180) AS title",
            "substr(body,1,600) AS body", "posted_at", "received_at", "ongoing", "summary", "recovered", "dismissed") else null
        val rows = readableDatabase.query("records", columns, where.takeIf { it.isNotEmpty() }?.joinToString(" AND "),
            args.toTypedArray(), null, null, if (newer) "id ASC" else "id DESC", (limit.coerceIn(1, 240) + 1).toString()).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.toRecord()) }
        }
        val selected = rows.take(limit.coerceIn(1, 240))
        return HistoryWindow(if (newer) selected.asReversed() else selected,
            if (newer) rows.size > selected.size else key != null,
            if (newer) key != null else rows.size > selected.size)
    }
    fun summary(): HistorySummary {
        // Group using the package/id covering index; look up only one label per application.
        val apps = readableDatabase.rawQuery("""SELECT r.package_name, r.app_label, grouped.amount FROM
            (SELECT package_name, MAX(id) AS last_id, COUNT(*) AS amount FROM records GROUP BY package_name) grouped
            JOIN records r ON r.id=grouped.last_id ORDER BY r.app_label COLLATE NOCASE""", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(AppFilter(cursor.getString(0), cursor.getString(1), cursor.getLong(2))) }
        }
        return HistorySummary(apps.sumOf { it.count }, apps)
    }
    fun find(id: Long): HistoryRecord? = readableDatabase.query("records", null, "id=?", arrayOf(id.toString()), null, null, null)
        .use { if (it.moveToFirst()) it.toRecord() else null }
    private fun Cursor.toRecord(): HistoryRecord {
        fun text(column: String) = getString(getColumnIndexOrThrow(column))
        fun number(column: String) = getLong(getColumnIndexOrThrow(column))
        return HistoryRecord(number("id"), NotificationSnapshot(text("notification_key"), text("package_name"),
            text("app_label"), text("title"), text("body"), number("posted_at"), number("received_at"),
            number("ongoing") != 0L, number("summary") != 0L, number("recovered") != 0L), number("dismissed") != 0L)
    }
}
