package com.familyautoanswer.app

import android.app.Notification
import java.lang.ref.WeakReference

/** Same-process, ephemeral bridge. No chat notifications are stored or logged. */
internal object CallSignalBridge {
    private var current: WeakReference<WeChatCallAccessibilityService>? = null

    @Synchronized fun attach(service: WeChatCallAccessibilityService) {
        current = WeakReference(service)
    }

    @Synchronized fun detach(service: WeChatCallAccessibilityService) {
        if (current?.get() === service) current = null
    }

    @Synchronized fun onWechatCall(notification: Notification) {
        current?.get()?.onNotificationListenerCall(notification)
    }

    @Synchronized fun onWechatMessage() {
        current?.get()?.onOrdinaryWechatNotification()
    }

    @Synchronized fun onListenerStatus(connected: Boolean) {
        current?.get()?.onNotificationListenerStatus(connected)
    }

    @Synchronized fun onWechatNotificationMetadata(notification: Notification, ageMs: Long, snapshot: Boolean) {
        current?.get()?.onNotificationListenerMetadata(notification, ageMs, snapshot)
    }
}
