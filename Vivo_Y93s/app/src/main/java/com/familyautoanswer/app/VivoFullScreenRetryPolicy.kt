package com.familyautoanswer.app

/** Pure decision rules for vivo fullscreen retries. Never authorizes unverified taps. */
internal object VivoFullScreenRetryPolicy {
    fun waitForStableUi(firstSeenAt: Long, now: Long, settlingMs: Long = 650L): Boolean =
        firstSeenAt < 0L || now - firstSeenAt < settlingMs

    fun canDispatchFallback(
        activeCall: Boolean,
        connected: Boolean,
        liveVoipWindow: Boolean,
        liveAnswerControl: Boolean,
        isBanner: Boolean,
        attemptAllowed: Boolean
    ): Boolean = activeCall && !connected && liveVoipWindow && liveAnswerControl && !isBanner && attemptAllowed
}
