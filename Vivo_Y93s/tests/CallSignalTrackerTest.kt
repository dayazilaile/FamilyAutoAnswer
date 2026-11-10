package com.familyautoanswer.app

fun main() {
    val t = CallSignalTracker(timeoutMs = 60_000, clickCooldownMs = 1600, maxAttempts = 5)
    check(!t.isActive(1000))
    check(t.onInvitation(1000))
    check(t.isActive(1050))
    t.onOrdinaryMessage()
    check(t.isActive(1100)) { "ordinary message must not cancel ongoing call" }
    check(t.canAttempt(1100))
    t.recordAttempt(1100)
    check(!t.canAttempt(1200))
    check(t.canAttempt(2700))
    check(!t.onInvitation(2800)) { "same incoming call must not reset the retry quota" }
    check(!t.onInvitation(22_000)) { "repeat notification 20s later still same ringing call" }
    check(t.hasAttempted) { "repeat notification must preserve previous click history" }
    check(t.isActive(60_000))
    check(!t.isActive(61_100)) { "stale incoming call must expire" }
    check(t.onInvitation(62_000))
    t.markAnswerSent()
    check(!t.isActive(62_100))
    t.clear()
    check(!t.isActive(62_300))
    println("CallSignalTracker: 13 checks passed (message overlay, cooldown, expiry, answer)")
}
