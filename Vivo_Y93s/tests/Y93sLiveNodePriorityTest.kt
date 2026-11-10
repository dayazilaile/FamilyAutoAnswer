package com.familyautoanswer.app

fun main() {
    var checks = 0
    fun verify(value: Boolean) { check(value); checks++ }
    verify(Y93sFullScreenTapPolicy.shouldClickVerifiedLiveNode(true, true, true, false))
    verify(!Y93sFullScreenTapPolicy.shouldClickVerifiedLiveNode(false, true, true, false))
    verify(!Y93sFullScreenTapPolicy.shouldClickVerifiedLiveNode(true, false, true, false))
    verify(!Y93sFullScreenTapPolicy.shouldClickVerifiedLiveNode(true, true, false, false))
    verify(!Y93sFullScreenTapPolicy.shouldClickVerifiedLiveNode(true, true, true, true))
    // A cancelled screenshot gesture must never authorize an unverified
    // second screenshot touch; only a freshly verified Answer node can retry.
    verify(!Y93sFullScreenTapPolicy.shouldClickVerifiedLiveNode(false, true, false, false))
    println("Y93s live node priority checks PASSED: $checks")
}
