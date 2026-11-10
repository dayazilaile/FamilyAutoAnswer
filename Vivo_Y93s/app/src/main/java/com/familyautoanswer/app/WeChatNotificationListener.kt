package com.familyautoanswer.app

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Optional backup for Funtouch OS 8.1 notification replacement.
 * Reads ONLY com.tencent.mm notifications. Never stores the message body.
 * Requires explicit user approval of Notification Access in Android Settings.
 */
class WeChatNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        ServiceRuntimeState.notificationService(true)
        CallSignalBridge.onListenerStatus(true)
        // Historical active notifications are NOT new events. Observe their
        // metadata for diagnostics but do not promote a stale post to a call.
        runCatching { activeNotifications?.forEach { inspectNotification(it, true) } }
    }

    override fun onListenerDisconnected() {
        ServiceRuntimeState.notificationService(false)
        CallSignalBridge.onListenerStatus(false)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        inspectNotification(sbn, false)
    }

    private fun inspectNotification(sbn: StatusBarNotification?, snapshot: Boolean) {
        if (sbn?.packageName != "com.tencent.mm") return
        // Do not react to a stale invitation left in the notification tray.
        if (System.currentTimeMillis() - sbn.postTime > 70_000L) return
        val n = sbn.notification ?: return
        val age = (System.currentTimeMillis() - sbn.postTime).coerceAtLeast(0L)
        // Notification Access is explicit user consent; the bridge forwards
        // only the original Notification to our in-process classifier and
        // never writes sender identity or message content to diagnostics.
        CallSignalBridge.onWechatNotificationMetadata(n, age, snapshot)
    }
}
