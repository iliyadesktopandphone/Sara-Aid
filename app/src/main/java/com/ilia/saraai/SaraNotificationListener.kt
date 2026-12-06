package com.ilia.saraai

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArrayList

/** اعلان‌های تازه (واتساپ، تلگرام، بله و...) را در حافظه نگه می‌دارد تا سارا بخواند. چیزی ذخیره یا ارسال نمی‌شود. */
class SaraNotificationListener : NotificationListenerService() {

    data class Item(val pkg: String, val app: String, val title: String, val text: String)

    companion object {
        private val items = CopyOnWriteArrayList<Item>()

        /** جدیدترین اعلان اول */
        fun recent(): List<Item> = items.toList().asReversed()
    }

    override fun onListenerConnected() {
        activeNotifications?.forEach { add(it) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        add(sbn)
    }

    private fun add(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val app = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (_: Exception) {
            sbn.packageName
        }
        items.add(Item(sbn.packageName, app, title, text))
        while (items.size > 30) items.removeAt(0)
    }
}
