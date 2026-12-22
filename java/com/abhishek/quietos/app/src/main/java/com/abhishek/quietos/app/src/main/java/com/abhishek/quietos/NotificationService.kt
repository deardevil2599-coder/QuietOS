package com.abhishek.quietos

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class SimpleNotification(
    val key: String,
    val appName: String,
    val title: String,
    val text: String
)

class NotificationService : NotificationListenerService() {

    companion object {
        private val _notifications = MutableStateFlow<List<SimpleNotification>>(emptyList())
        val notifications: StateFlow<List<SimpleNotification>> = _notifications

        var instance: NotificationService? = null
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        refreshNotifications()
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshNotifications()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshNotifications()
    }

    fun clearAll() {
        try {
            cancelAllNotifications()
            _notifications.value = emptyList()
        } catch (_: Exception) {}
    }

    fun refreshNotifications() {
        val pm = packageManager
        val list = activeNotifications
            ?.filter { !it.isOngoing && it.packageName != packageName }
            ?.mapNotNull { sbn ->
                val extras = sbn.notification.extras
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
                if (title.isEmpty() && text.isEmpty()) return@mapNotNull null

                val appLabel = try {
                    val info = pm.getApplicationInfo(sbn.packageName, 0)
                    pm.getApplicationLabel(info).toString()
                } catch (_: Exception) {
                    sbn.packageName
                }

                SimpleNotification(
                    key = sbn.key,
                    appName = appLabel,
                    title = title,
                    text = text
                )
            }
            ?.distinctBy { "${it.appName}-${it.title}-${it.text}" }
            ?: emptyList()

        _notifications.value = list
    }
}
