package com.familyautoanswer.app

/** Replays the user's vivo Y93s full-screen / banner / desktop / Douyin sequence. */
fun main() {
    val p = RepeatCallSessionPolicy()
    var checks = 0
    fun verify(ok: Boolean) { check(ok); checks++ }
    verify(RepeatCallSessionPolicy.verifiedOfferKind(true, false, false) == "fullscreen")
    verify(RepeatCallSessionPolicy.verifiedOfferKind(true, false, true) == "banner")
    verify(RepeatCallSessionPolicy.verifiedOfferKind(false, true, true) == "banner")
    verify(RepeatCallSessionPolicy.verifiedOfferKind(false, false, true) == null)
    verify(RepeatCallSessionPolicy.verifiedOfferKind(false, false, false) == null)
    p.beginSession()
    p.noteAnswerOffer(169, "fullscreen")
    p.recordAttempt(1000L)
    verify(!p.shouldRestartFromFreshAnswer(1600L, 169, "fullscreen"))
    verify(!p.shouldRestartFromFreshAnswer(4500L, 169, "fullscreen"))
    verify(p.noteDeparture(14500L, "y93s_wechat_post_call_transition"))
    verify(!p.shouldRestartFromFreshAnswer(14600L, 161, "banner"))
    verify(p.shouldRestartFromFreshAnswer(19600L, 161, "banner"))
    p.beginSession() // new banner call
    p.noteAnswerOffer(161, "banner")
    p.recordAttempt(20000L)
    verify(!p.shouldRestartFromFreshAnswer(21000L, 161, "banner"))
    verify(p.noteDeparture(28000L, "other_foreground_app"))
    verify(p.shouldRestartFromFreshAnswer(33000L, 172, "fullscreen"))
    p.beginSession() // desktop full-screen call
    p.noteAnswerOffer(172, "fullscreen")
    p.recordAttempt(33500L)
    verify(p.noteDeparture(39000L, "other_foreground_app"))
    verify(!p.shouldRestartFromFreshAnswer(39700L, 172, "fullscreen"))
    verify(p.shouldRestartFromFreshAnswer(43200L, 172, "fullscreen")) // window id recycled
    p.beginSession()
    verify(!p.shouldRestartFromFreshAnswer(50000L, 173, "fullscreen"))
    p.noteAnswerOffer(174, "fullscreen")
    p.recordAttempt(51000L)
    verify(p.noteDeparture(58000L, "wechat_normal_activity"))
    verify(!p.shouldRestartFromFreshAnswer(59000L, 174, "message"))
    verify(!p.shouldRestartFromFreshAnswer(59100L, 174, "fullscreen"))
    verify(p.shouldRestartFromFreshAnswer(62000L, 174, "fullscreen"))
    println("Y93s consecutive call session checks PASSED: $checks")
}
