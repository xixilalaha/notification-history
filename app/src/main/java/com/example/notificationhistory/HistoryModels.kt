package com.example.notificationhistory

import java.security.MessageDigest

data class NotificationSnapshot(
    val notificationKey: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val body: String,
    val postedAt: Long,
    val receivedAt: Long,
    val ongoing: Boolean = false,
    val summary: Boolean = false,
    val recovered: Boolean = false,
) {
    // Length-prefix every component so embedded delimiters cannot produce false duplicates.
    val contentHash: String get() = digest(title, body, ongoing.toString(), summary.toString())
    val eventHash: String get() = digest(notificationKey, postedAt.toString(), contentHash)
    private fun digest(vararg values: String): String {
        val sha = MessageDigest.getInstance("SHA-256")
        values.forEach { value ->
            val bytes = value.toByteArray(Charsets.UTF_8)
            sha.update(bytes.size.toString().toByteArray(Charsets.US_ASCII)); sha.update(0.toByte()); sha.update(bytes)
        }
        return sha.digest().joinToString("") { "%02x".format(it) }
    }
}

data class HistoryRecord(val id: Long, val snapshot: NotificationSnapshot, val dismissed: Boolean)
data class AppFilter(val packageName: String, val label: String, val count: Long)
data class HistoryPage(val records: List<HistoryRecord>, val total: Long, val apps: List<AppFilter>, val hasMore: Boolean)
data class HistorySummary(val total: Long, val apps: List<AppFilter>)
data class HistoryWindow(val records: List<HistoryRecord>, val hasNewer: Boolean, val hasOlder: Boolean)
enum class PageDirection { REFRESH, OLDER, NEWER }

object HistorySearch {
    fun pattern(query: String): String = "%" + query.trim().take(200)
        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
}
