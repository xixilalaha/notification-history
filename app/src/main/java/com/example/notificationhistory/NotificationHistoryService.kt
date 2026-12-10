package com.example.notificationhistory

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.LruCache
import androidx.core.app.NotificationCompat

object NotificationContent {
    fun body(notification: Notification): String {
        val messages = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)?.messages.orEmpty()
        val messageLines = messages.mapNotNull { message ->
            val text = message.text?.toString()?.trim().orEmpty()
            if (text.isBlank()) null else listOfNotNull(message.person?.name?.toString()?.takeIf { it.isNotBlank() }, text).joinToString("：")
        }
        if (messageLines.isNotEmpty()) return messageLines.joinToString("\n")
        val extras = notification.extras
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES).orEmpty().mapNotNull { it?.toString()?.takeIf(String::isNotBlank) }
        if (lines.isNotEmpty()) return lines.joinToString("\n")
        return (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
    }
}

class NotificationHistoryService : NotificationListenerService() {
    private val labels = LruCache<String, String>(100)
    private val repo by lazy { HistoryRepository.get(this) }
    override fun onListenerConnected() {
        connected = true
        // Recover only currently visible notifications posted since recording was enabled.
        runCatching { activeNotifications?.sortedBy { it.postTime }?.forEach { capture(it, true) } }
    }
    override fun onListenerDisconnected() {
        connected = false
        runCatching { requestRebind(ComponentName(this, NotificationHistoryService::class.java)) }
    }
    override fun onDestroy() { connected = false; super.onDestroy() }
    override fun onNotificationPosted(sbn: StatusBarNotification) = capture(sbn, false)
    override fun onNotificationRemoved(sbn: StatusBarNotification) { repo.removed(sbn.key, sbn.postTime) }
    private fun capture(sbn: StatusBarNotification, recovered: Boolean) {
        if (sbn.packageName == packageName || !repo.prefs.recording || sbn.postTime < repo.prefs.since) return
        val notification = sbn.notification ?: return
        try {
            val label = labels[sbn.packageName] ?: runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
            }.getOrDefault(sbn.packageName).also { labels.put(sbn.packageName, it) }
            val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val body = NotificationContent.body(notification)
            repo.record(NotificationSnapshot(sbn.key, sbn.packageName, label, title, body, sbn.postTime,
                System.currentTimeMillis(), sbn.isOngoing || notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
                notification.flags and Notification.FLAG_GROUP_SUMMARY != 0, recovered))
        } catch (_: RuntimeException) {
            // A malformed parcel must not stop the listener or leak its contents into logs.
            android.util.Log.w("NotificationHistory", "Could not decode one notification")
        }
    }
    companion object { @Volatile var connected = false; private set }
}
