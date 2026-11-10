package com.familyautoanswer.app

/**
 * A genuine call invitation starts one independent tracking session.
 * Ordinary chat-message notifications never reset or clear this session.
 * No Android dependency: testable with the command-line Kotlin compiler.
 */
internal class CallSignalTracker(
    private val timeoutMs: Long = 65_000L,
    private val clickCooldownMs: Long = 1_600L,
    private val maxAttempts: Int = 5
) {
    private var incomingAt: Long = -1L
    private var lastAttemptAt: Long = -1L
    private var attempts = 0
    var answerSent = false
        private set
    val hasAttempted: Boolean get() = attempts > 0
    val attemptCount: Int get() = attempts
    fun elapsedMs(now: Long): Long = if (incomingAt < 0L || now < incomingAt) -1L else now - incomingAt

    fun onInvitation(now: Long): Boolean {
        val isNewCall = !isActive(now)
        if (isNewCall) {
            incomingAt = now
            lastAttemptAt = -1L
            attempts = 0
            answerSent = false
        }
        return isNewCall
    }

    /** Ordinary chat messages or unrelated notifications are deliberately ignored. */
    fun onOrdinaryMessage() = Unit

    fun isActive(now: Long): Boolean = incomingAt >= 0L && now >= incomingAt && now - incomingAt <= timeoutMs && !answerSent

    fun canAttempt(now: Long): Boolean = isActive(now) && attempts < maxAttempts &&
        (lastAttemptAt < 0L || now - lastAttemptAt >= clickCooldownMs)

    fun recordAttempt(now: Long) { lastAttemptAt = now; attempts++ }
    fun markAnswerSent() { answerSent = true }
    fun clear() { incomingAt = -1L; lastAttemptAt = -1L; attempts = 0; answerSent = false }
}
