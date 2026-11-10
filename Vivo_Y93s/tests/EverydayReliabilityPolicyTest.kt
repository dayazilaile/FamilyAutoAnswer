package com.familyautoanswer.app

/** 10 successive, independent calls must not share an attempt budget. */
fun main() {
    var checks = 0
    fun verify(ok: Boolean) { check(ok); checks++ }
    val tracker = CallSignalTracker()
    val session = RepeatCallSessionPolicy()
    var clock = 10_000L
    repeat(10) { i ->
        session.beginSession()
        verify(tracker.onInvitation(clock))
        verify(tracker.isActive(clock))
        verify(tracker.canAttempt(clock))
        session.noteAnswerOffer(101 + i, if (i % 2 == 0) "fullscreen" else "banner")
        tracker.recordAttempt(clock + 300)
        session.recordAttempt(clock + 300)
        verify(tracker.attemptCount == 1)
        verify(session.noteDeparture(clock + 900, "wechat_normal_activity"))
        verify(!session.shouldRestartFromFreshAnswer(clock + 1100, 102 + i, "banner"))
        verify(session.shouldRestartFromFreshAnswer(clock + 1_600,
            102 + i, if (i % 2 == 0) "banner" else "fullscreen"))
        tracker.clear()
        clock += 4_000L
    }
    // An occasional call after several hours has a fresh timer and budget.
    clock += 4 * 60 * 60 * 1_000L
    session.beginSession()
    verify(tracker.onInvitation(clock))
    verify(tracker.canAttempt(clock))
    verify(tracker.attemptCount == 0)

    // A delayed stale click after the previous call left the call screen MUST
    // NOT erase the observed departure before a genuinely new offer arrives.
    session.beginSession()
    session.noteAnswerOffer(201, "fullscreen")
    session.recordAttempt(clock + 300L)
    verify(session.noteDeparture(clock + 800L, "wechat_normal_activity"))
    session.recordAttempt(clock + 1_100L) // buggy old code cleared departure
    verify(session.hasObservedDeparture)
    verify(session.shouldRestartFromFreshAnswer(clock + 2_000L, 202, "banner"))
    // Duplicate same-window offer while still ringing cannot endlessly rearm.
    session.beginSession()
    session.noteAnswerOffer(301, "fullscreen")
    session.recordAttempt(clock + 3_000L)
    verify(!session.shouldRestartFromFreshAnswer(clock + 5_000L, 301, "fullscreen"))
    verify(!session.shouldRestart(clock + 5_000L, "wechat_voip_activity"))
    // No automatic click at all: e.g. elderly user rejects while the phone
    // is still rendering. A new legitimate call must nevertheless rearm.
    session.beginSession()
    session.recordVerifiedIncoming(clock + 10_000L)
    verify(session.noteDeparture(clock + 11_000L, "wechat_normal_activity"))
    verify(session.shouldRestart(clock + 11_800L, "wechat_voip_activity"))
    verify(session.shouldRestartFromFreshAnswer(clock + 11_800L, 500, "fullscreen"))
    // Do not reset on duplicated notifications with no intervening UI departure.
    session.beginSession()
    session.recordVerifiedIncoming(clock + 12_000L)
    verify(!session.shouldRestart(clock + 20_000L, "wechat_voip_activity"))
    verify(!session.shouldRestartFromFreshAnswer(clock + 20_000L, 501, "fullscreen"))
    println("EverydayReliabilityPolicy: $checks checks PASSED")
}
