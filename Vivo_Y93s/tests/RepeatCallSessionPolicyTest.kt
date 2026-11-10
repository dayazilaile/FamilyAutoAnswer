package com.familyautoanswer.app

fun main() {
    val p = RepeatCallSessionPolicy()
    p.beginSession()
    check(!p.shouldRestart(1_000, "wechat_voip_activity"))
    check(!p.noteDeparture(1_000, "other_foreground_app"))
    p.recordAttempt(2_000)
    check(!p.shouldRestart(2_500, "wechat_event"))
    check(p.noteDeparture(5_000, "other_foreground_app"))
    check(!p.noteDeparture(5_200, "wechat_normal_activity"))
    check(!p.shouldRestart(5_200, "wechat_event")) // debounce UI transitions
    check(!p.shouldRestart(6_000, "live_call_ui_after_message")) // not a fresh signal
    check(p.shouldRestart(6_000, "wechat_voip_activity")) // redial before 65s
    check(p.shouldRestart(6_000, "wechat_event"))
    p.beginSession()
    check(!p.shouldRestart(7_000, "wechat_voip_activity")) // clear old evidence
    p.recordAttempt(9_000)
    check(!p.shouldRestart(10_000, "funtouch_notification_listener")) // duplicate invitation
    check(p.noteDeparture(12_000, "wechat_normal_activity"))
    check(p.shouldRestart(13_000, "funtouch_notification_listener"))
    p.recordAttempt(15_000)
    // Even a delayed old-session attempt must not wipe the evidence of departure.
    check(p.hasObservedDeparture)
    check(p.shouldRestart(17_000, "wechat_voip_activity"))
    p.beginSession()
    p.recordAttempt(20_000)
    check(p.timeSinceAttempt(21_111) == 1_111L)
    check(p.noteDeparture(25_000, "other_foreground_app"))
    check(p.shouldRestart(25_400, "wechat_voip_activity"))
    println("RepeatCallSessionPolicy: 18 checks passed")
}
