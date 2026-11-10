package com.familyautoanswer.app

fun main() {
    val good = Y93sFullScreenTapPolicy.shouldTap(
        confirmedIncoming = true, tracking = true, wechatForeground = true,
        sparseWindow = true, stableMs = 1200, screenWidth = 720,
        screenHeight = 1520, alreadyTapped = false, canAttempt = true)
    check(good)
    var checks = 1
    val defaults = listOf(true, true, true, true, true)
    for (i in defaults.indices) {
        val values = defaults.toMutableList(); values[i] = false
        check(!Y93sFullScreenTapPolicy.shouldTap(values[0], values[1], values[2], values[3],
            1200, 720, 1520, false, values[4])); checks++
    }
    check(!Y93sFullScreenTapPolicy.shouldTap(true,true,true,true,1099,720,1520,false,true)); checks++
    check(!Y93sFullScreenTapPolicy.shouldTap(true,true,true,true,1200,720,1520,true,true)); checks++
    check(!Y93sFullScreenTapPolicy.screenShapeAllowed(1520,720)); checks++
    check(!Y93sFullScreenTapPolicy.screenShapeAllowed(1080,2340)); checks++ // not this Y93s aspect
    check(Y93sFullScreenTapPolicy.screenShapeAllowed(728,1536)); checks++
    check(Y93sFullScreenTapPolicy.screenShapeAllowed(720,1520)); checks++
    val p = Y93sFullScreenTapPolicy.target(720,1520)
    check(p.first in 598f..604f && p.second in 1255f..1264f); checks++
    check(Y93sFullScreenTapPolicy.target(728,1536).first in 605f..613f); checks++
    // Regression: vivo screenshot/fullscreen is not WeChat's 'active' root
    // when SystemUI owns the status/navigation window.
    check(Y93sFullScreenTapPolicy.foregroundAccepted("com.android.systemui", true, true)); checks++
    check(Y93sFullScreenTapPolicy.foregroundAccepted("com.vivo.systemui", true, true)); checks++
    check(Y93sFullScreenTapPolicy.foregroundAccepted("com.tencent.mm", true, true)); checks++
    check(Y93sFullScreenTapPolicy.foregroundAccepted("com.tencent.mm", false, true)); checks++
    check(!Y93sFullScreenTapPolicy.foregroundAccepted("com.ss.android.ugc.aweme", true, true)); checks++
    check(!Y93sFullScreenTapPolicy.foregroundAccepted("com.android.systemui", false, true)); checks++
    check(!Y93sFullScreenTapPolicy.foregroundAccepted("com.android.systemui", true, false)); checks++
    check(Y93sFullScreenTapPolicy.freshEvidence(18_000L, 1_000L)); checks++
    check(!Y93sFullScreenTapPolicy.freshEvidence(30_000L, 1_000L)); checks++
    check(!Y93sFullScreenTapPolicy.freshEvidence(1_000L, -1L)); checks++
    println("Y93s screenshot-tap pure JVM checks PASSED: $checks")
}
