package com.familyautoanswer.app

/** Relative position from a real Y93s full-screen WeChat video incoming screenshot.
 *  The policy runs ONLY after Android-side verification of a live incoming call.
 */
internal object Y93sFullScreenTapPolicy {
    private const val MIN_SETTLED_MS = 1_100L
    private const val ANSWER_X = 0.835f
    private const val ANSWER_Y = 0.828f

    /** Bound trusting an incoming-call confirmation to the current ringing window. */
    fun freshEvidence(now: Long, verifiedAt: Long): Boolean =
        verifiedAt >= 0L && now >= verifiedAt && now - verifiedAt <= 25_000L

    /** A verified *live* full-screen Answer node should be used immediately:
     *  waiting can discard the only accessible frame on an older Funtouch UI.
     *  Never apply to a banner or to an unconfirmed outgoing/regular screen.
     */
    fun shouldClickVerifiedLiveNode(
        confirmedIncoming: Boolean,
        voipContext: Boolean,
        liveAnswerNode: Boolean,
        banner: Boolean
    ): Boolean = confirmedIncoming && voipContext && liveAnswerNode && !banner

    /** SystemUI may be active above the top WeChat app on Funtouch 8.1. */
    fun foregroundAccepted(
        activePackage: String,
        topApplicationIsWeChat: Boolean,
        recentVoipActivity: Boolean
    ): Boolean = recentVoipActivity && (
        activePackage == "com.tencent.mm" ||
        (topApplicationIsWeChat && (
            activePackage.isBlank() ||
            activePackage == "com.android.systemui" ||
            activePackage == "com.vivo.systemui" ||
            activePackage == "com.bbk.systemui"
        ))
    )

    fun screenShapeAllowed(width: Int, height: Int): Boolean =
        width in 680..780 && height in 1400..1630 &&
        width < height && width.toDouble() / height in 0.45..0.50

    fun shouldTap(
        confirmedIncoming: Boolean,
        tracking: Boolean,
        wechatForeground: Boolean,
        sparseWindow: Boolean,
        stableMs: Long,
        screenWidth: Int,
        screenHeight: Int,
        alreadyTapped: Boolean,
        canAttempt: Boolean
    ): Boolean = confirmedIncoming && tracking && wechatForeground && sparseWindow &&
        stableMs >= MIN_SETTLED_MS && screenShapeAllowed(screenWidth, screenHeight) &&
        !alreadyTapped && canAttempt

    fun target(screenWidth: Int, screenHeight: Int): Pair<Float, Float> =
        Pair(screenWidth * ANSWER_X, screenHeight * ANSWER_Y)
}
