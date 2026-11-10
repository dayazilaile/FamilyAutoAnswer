package com.familyautoanswer.app

fun main() {
    val p = Y93sIncomingScreenPolicy
    val root = Y93sIncomingScreenPolicy.Bounds(0, 0, 720, 1436)
    val answer = Y93sIncomingScreenPolicy.Control(Y93sIncomingScreenPolicy.Bounds(525,1182,678,1334), answer=true, reject=false, actionable=true)
    val reject = Y93sIncomingScreenPolicy.Control(Y93sIncomingScreenPolicy.Bounds(43,1182,196,1334), answer=false, reject=true, actionable=true)
    val pair = listOf(answer,reject)
    fun ok(r:Y93sIncomingScreenPolicy.Bounds=root, controls:List<Y93sIncomingScreenPolicy.Control> = pair, w:Int=720, h:Int=1520) = p.isVerifiedIncomingFullScreen(w,h,r,controls)
    check(ok())
    check(!ok(controls=listOf(answer)))
    check(!ok(controls=listOf(reject)))
    check(!ok(r=Y93sIncomingScreenPolicy.Bounds(0,98,720,386), controls=listOf(
        Y93sIncomingScreenPolicy.Control(Y93sIncomingScreenPolicy.Bounds(573,266,653,346),true,false,true),
        Y93sIncomingScreenPolicy.Control(Y93sIncomingScreenPolicy.Bounds(445,266,525,346),false,true,true)))) // top banner
    check(!ok(controls=listOf(answer.copy(actionable=false),reject)))
    check(!ok(controls=listOf(answer,reject.copy(actionable=false))))
    check(!ok(controls=listOf(answer.copy(bounds=Y93sIncomingScreenPolicy.Bounds(43,1182,196,1334)),reject)))
    check(!ok(controls=listOf(answer,reject.copy(bounds=Y93sIncomingScreenPolicy.Bounds(525,1182,678,1334)))))
    check(!ok(controls=listOf(answer.copy(bounds=Y93sIncomingScreenPolicy.Bounds(525,800,678,952)),reject)))
    check(!ok(w=1080,h=2400))
    check(!ok(controls=listOf(answer.copy(bounds=Y93sIncomingScreenPolicy.Bounds(525,100,678,252)),reject)))
    check(!ok(r=Y93sIncomingScreenPolicy.Bounds(0,0,720,250)))
    check(p.safeCoordinateWhileLocked(true,false,-1))
    check(p.safeCoordinateWhileLocked(true,true,200))
    check(p.safeCoordinateWhileLocked(true,true,8_000))
    check(!p.safeCoordinateWhileLocked(true,true,-1))
    check(!p.safeCoordinateWhileLocked(true,true,8_001))
    check(!p.safeCoordinateWhileLocked(false,true,100))
    check(!p.safeCoordinateWhileLocked(false,false,100))
    // Locked or unlocked does not alter evidence that the *visible* WeChat
    // fullscreen buttons are genuine; actual interaction checks screen on.
    println("PASS: Y93s verified full-screen control geometry and lockscreen guard (19 checks)")
}
