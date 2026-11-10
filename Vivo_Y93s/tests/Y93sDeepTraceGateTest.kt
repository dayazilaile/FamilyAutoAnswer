package com.familyautoanswer.app

fun main() {
    val gate = Y93sDeepTraceGate()
    check(gate.allow("root", 1_000L, 1_700L))
    check(!gate.allow("root", 1_400L, 1_700L))
    check(gate.allow("root", 2_701L, 1_700L))
    check(gate.allow("event", 1_400L, 1_700L))
    check(gate.allow("high", 100L, 0L))
    check(gate.allow("high", 100L, 0L))
    check(gate.allow("root", 2L, 1_700L)) // uptime reset/restart
    println("PASS: Y93s diagnostic trace gate")
}
