package com.familyautoanswer.app

import java.util.Locale

/** Only explicit incoming-invitation text can authorize opening a banner. */
internal object BannerCallPolicy {
    fun isStrongInvitation(raw: String): Boolean {
        val value = raw.lowercase(Locale.ROOT).replace(Regex("\\s+"), "")
        return CallInvitationClassifier.isIncomingInvitation(value) || listOf(
            "微信语音来电", "微信视频来电", "邀请你进行语音", "邀请你进行视频",
            "语音通话邀请", "视频通话邀请", "正在呼叫", "来电邀请"
        ).any { value.contains(it) }
    }
}
