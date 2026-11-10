package com.familyautoanswer.app

/** Pure geometry check: Y93s WeChat incoming full-screen has two separately
 * clickable controls, Reject in lower-left and Answer in lower-right.
 * A top heads-up banner, random notification, call already connected, or
 * an ordinary chat cannot pass the full-screen geometry test.
 */
internal object Y93sIncomingScreenPolicy {
    data class Bounds(val l: Int, val t: Int, val r: Int, val b: Int) {
        val cx: Int get() = (l + r) / 2
        val cy: Int get() = (t + b) / 2
        val width: Int get() = r - l
        val height: Int get() = b - t
    }
    data class Control(val bounds: Bounds, val answer: Boolean, val reject: Boolean, val actionable: Boolean)

    /** No keyguard dismissal; a coordinate tap over a PIN is never allowed. */
    fun safeCoordinateWhileLocked(screenInteractive: Boolean, keyguardShowing: Boolean, pairedUiAgeMs: Long): Boolean =
        screenInteractive && (!keyguardShowing || pairedUiAgeMs in 0L..8_000L)

    fun isVerifiedIncomingFullScreen(
        width: Int,
        height: Int,
        root: Bounds,
        controls: List<Control>
    ): Boolean {
        if (!Y93sFullScreenTapPolicy.screenShapeAllowed(width, height)) return false
        // Root covers most of the app surface. A heads-up banner is much shorter.
        if (root.width < width * 0.85 || root.height < height * 0.63 ||
            root.t > height * 0.25 || root.b < height * 0.74) return false
        fun valid(b: Bounds) = b.width in 28..240 && b.height in 28..240 &&
            b.cx in 0 until width && b.cy > height * 0.56 && b.cy < height * 0.95
        val accepts = controls.filter { it.answer && it.actionable && valid(it.bounds) &&
            it.bounds.cx > width * 0.60 }
        val declines = controls.filter { it.reject && it.actionable && valid(it.bounds) &&
            it.bounds.cx < width * 0.43 }
        return accepts.any { a -> declines.any { d ->
            kotlin.math.abs(a.bounds.cy - d.bounds.cy) < height * 0.16 &&
                a.bounds.l > d.bounds.r
        } }
    }
}
