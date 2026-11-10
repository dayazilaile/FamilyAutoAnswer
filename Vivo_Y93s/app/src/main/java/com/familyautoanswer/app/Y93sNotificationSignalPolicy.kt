package com.familyautoanswer.app

/** Testable conservative metadata gate for Android 8.1's opaque notifications.
 * A plain WeChat message may have a contentIntent but that is NOT a call.
 * This policy never opens notifications or clicks the screen by itself.
 */
internal object Y93sNotificationSignalPolicy {
    data class Decision(val confirmed: Boolean, val reason: String)
    fun classify(
        fullScreenIntent: Boolean,
        categoryCall: Boolean,
        explicitInvitation: Boolean,
        ongoing: Boolean,
        ageMs: Long,
        fromSnapshot: Boolean
    ): Decision {
        if (fromSnapshot) return Decision(false, "historical_snapshot_unverified")
        if (explicitInvitation) return Decision(true, "explicit_invitation")
        if (ageMs < 0L || ageMs > 30_000L) return Decision(false, "stale_notification")
        // Android reserves fullScreenIntent for urgent call/alarm-type alerts.
        // Sender is separately restricted to WeChat by the calling service.
        if (fullScreenIntent) return Decision(true, "fresh_fullscreen_intent")
        // CATEGORY_CALL may also describe an *ongoing* call; don't auto-answer
        // ongoing calls without an explicit incoming invitation.
        if (categoryCall && !ongoing) return Decision(true, "fresh_call_category")
        if (categoryCall) return Decision(false, "ongoing_call_category_unverified")
        return Decision(false, "opaque_message_or_unknown")
    }
}
