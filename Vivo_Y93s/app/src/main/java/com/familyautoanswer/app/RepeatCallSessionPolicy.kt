package com.familyautoanswer.app

/**
 * Prevent stale ring tracking from swallowing a second call, while keeping
 * duplicate notifications in the SAME call from resetting its click quota.
 * No Android dependencies: this is exercised by a standalone JVM test.
 */
internal class RepeatCallSessionPolicy {
    private var lastAttemptAt = -1L
    private var firstVerifiedIncomingAt = -1L
    private var departedAt = -1L
    var departureSource = "none"
        private set
    private var lastOfferWindowId = -1
    private var lastOfferKind = "none"

    fun beginSession() {
        lastAttemptAt = -1L
        firstVerifiedIncomingAt = -1L
        departedAt = -1L
        departureSource = "none"
        lastOfferWindowId = -1
        lastOfferKind = "none"
    }

    fun recordAttempt(now: Long) {
        // Important: a delayed retry can arrive AFTER Android already showed a
        // post-call / other-app window. Clearing the departure here previously
        // made every later incoming call look like the SAME 65-second session.
        // Only beginSession() (called on a verified new session) may clear it.
        lastAttemptAt = now
    }

    /** A call may be manually declined before the service can make any click. */
    fun recordVerifiedIncoming(now: Long) {
        if (firstVerifiedIncomingAt < 0L) firstVerifiedIncomingAt = now
    }
    private fun lastEvidenceAt(): Long = maxOf(firstVerifiedIncomingAt, lastAttemptAt)

    val hasObservedDeparture: Boolean get() = departedAt >= 0L
    val hasVerifiedIncoming: Boolean get() = firstVerifiedIncomingAt >= 0L
    fun timeSinceDeparture(now: Long): Long =
        if (departedAt < 0L || now < departedAt) -1L else now - departedAt

    fun noteDeparture(now: Long, source: String): Boolean {
        if (lastEvidenceAt() < 0L || now < lastEvidenceAt() || departedAt >= 0L) return false
        departedAt = now
        departureSource = source
        return true
    }

    companion object {
        /** Classify a *live labelled Answer node* after the service has already
         * verified a call-specific WeChat context. A VoIP-marked heads-up
         * banner may omit the invitation text on older Funtouch builds. */
        fun verifiedOfferKind(
            voipContext: Boolean,
            hasIncomingBanner: Boolean,
            answerIsTopBanner: Boolean
        ): String? = when {
            answerIsTopBanner && (hasIncomingBanner || voipContext) -> "banner"
            !answerIsTopBanner && voipContext && !hasIncomingBanner -> "fullscreen"
            else -> null
        }
    }

    /** Store ONLY a confirmed live Answer UI's identity, never a chat message. */
    fun noteAnswerOffer(windowId: Int, kind: String) {
        if (windowId >= 0 && (kind == "fullscreen" || kind == "banner")) {
            lastOfferWindowId = windowId
            lastOfferKind = kind
        }
    }

    /** Recover a new call even when Funtouch did not produce a new notification.
     * A prior attempt must have left the call UI first. Require a live Answer
     * candidate in a distinct window/kind; same-window return after a long
     * enough visible departure is also supported for recycled Android window IDs.
     */
    fun shouldRestartFromFreshAnswer(now: Long, windowId: Int, kind: String): Boolean {
        if (kind != "fullscreen" && kind != "banner") return false
        // A retry of the OLD session after departure must not erase evidence
        // that a NEW call can legitimately arrive. Requiring departedAt >
        // lastAttemptAt was the failure on the user's Funtouch 8.1 sequence.
        if (lastEvidenceAt() < 0L || departedAt < 0 || now < departedAt) return false
        if (now - departedAt < 400L || now - lastEvidenceAt() < 700L) return false
        val newOffer = (windowId >= 0 && lastOfferWindowId >= 0 && windowId != lastOfferWindowId) ||
            (lastOfferKind != "none" && kind != lastOfferKind)
        // Some Android 8.1 windows recycle IDs. Accept an identical candidate
        // only after the call UI was visibly away for several seconds.
        // If a call was verified but was never accessible enough to record
        // an Answer-node identity, a subsequent real node after the observed
        // departure can still begin a new session.
        return newOffer || (lastOfferKind == "none" && now - departedAt >= 700L) ||
            now - departedAt >= 4_000L
    }

    fun timeSinceAttempt(now: Long): Long = if (lastAttemptAt < 0) -1 else now - lastAttemptAt

    fun shouldRestart(now: Long, source: String): Boolean {
        val freshSignal = source == "wechat_voip_activity" ||
            source == "wechat_event" || source == "accessibility_notification" ||
            source == "funtouch_notification_listener" ||
            source == "funtouch_systemui_call_banner"
        // A VoIP activity alone can be recreated while the SAME call changes
        // UI; require slightly longer separation than a genuine invitation.
        val minSinceEvidence = if (source == "wechat_voip_activity") 1_500L else 700L
        return freshSignal && lastEvidenceAt() >= 0L && departedAt >= 0L &&
            now >= departedAt && now - departedAt >= 350L &&
            now - lastEvidenceAt() >= minSinceEvidence
    }
}
