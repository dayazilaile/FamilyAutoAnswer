package com.familyautoanswer.app

fun main() {
    fun allowed(keyguard: Boolean = true, interactive: Boolean = true,
                paired: Boolean = true, age: Long = 100,
                l: Int = 525, t: Int = 1182, r: Int = 678, b: Int = 1334) =
        Y93sLockscreenTouchPolicy.allow(true, keyguard, interactive, paired, age, l,t,r,b,720,1520)
    check(allowed())
    check(!allowed(keyguard=false))
    check(!allowed(interactive=false))
    check(!allowed(paired=false))
    check(!allowed(age=3000))
    check(!allowed(l=0,t=0,r=720,b=1436))
    check(!allowed(l=0,t=1100,r=150,b=1300))
    check(!allowed(l=525,t=120,r=678,b=250))
    check(!Y93sLockscreenTouchPolicy.allow(false,true,true,true,100,525,1182,678,1334,720,1520))
    println("Y93sLockscreenTouchPolicy: 9 tests passed")
}
