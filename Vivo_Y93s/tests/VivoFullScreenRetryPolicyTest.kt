package com.familyautoanswer.app

fun main() {
    var passed = 0
    fun checkCase(v: Boolean, text: String) { check(v) { text }; passed++ }
    checkCase(VivoFullScreenRetryPolicy.waitForStableUi(-1, 100), "first encounter waits")
    checkCase(VivoFullScreenRetryPolicy.waitForStableUi(100, 749), "wait 649ms")
    checkCase(!VivoFullScreenRetryPolicy.waitForStableUi(100, 750), "settling done at 650ms")
    checkCase(!VivoFullScreenRetryPolicy.waitForStableUi(100, 900), "settled")
    fun eligible(active: Boolean, connected: Boolean, voip: Boolean, answer: Boolean, banner: Boolean, attempts: Boolean) =
        VivoFullScreenRetryPolicy.canDispatchFallback(active, connected, voip, answer, banner, attempts)
    checkCase(eligible(true, false, true, true, false, true), "fresh fullscreen target")
    checkCase(!eligible(false, false, true, true, false, true), "stale call")
    checkCase(!eligible(true, true, true, true, false, true), "connected")
    checkCase(!eligible(true, false, false, true, false, true), "not VoIP screen")
    checkCase(!eligible(true, false, true, false, false, true), "no verified Answer")
    checkCase(!eligible(true, false, true, true, true, true), "don't modify successful banner")
    checkCase(!eligible(true, false, true, true, false, false), "retry quota exceeded")
    println("VivoFullScreenRetryPolicy: $passed checks passed")
}
