package com.familyautoanswer.app

/** Pure safety gate for tapping a freshly verified Y93s fullscreen Answer node. */
internal object Y93sLockscreenTouchPolicy {
    fun allow(y93s: Boolean, keyguard: Boolean, interactive: Boolean,
              pairedWindow: Boolean, pairAgeMs: Long,
              left: Int, top: Int, right: Int, bottom: Int,
              screenWidth: Int, screenHeight: Int): Boolean {
        if (!y93s || !keyguard || !interactive || !pairedWindow || pairAgeMs !in 0L..2500L) return false
        if (screenWidth < 600 || screenHeight < 1100 || screenHeight <= screenWidth) return false
        if (left < 0 || top < 0 || right > screenWidth || bottom > screenHeight || right <= left || bottom <= top) return false
        val cx = (left + right) / 2.0 / screenWidth
        val cy = (top + bottom) / 2.0 / screenHeight
        return cx in 0.65..0.95 && cy in 0.65..0.94 &&
            (right - left) in 50..(screenWidth / 2) && (bottom - top) in 50..(screenHeight / 3)
    }
}
