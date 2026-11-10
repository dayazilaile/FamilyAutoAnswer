package com.familyautoanswer.app

import java.util.Locale

/**
 * Strict, pure-JVM incoming-call recognition. Ordinary chat messages are NOT
 * call signals just because they contain the words "语音" or "通话".
 */
internal object CallInvitationClassifier {
    fun isIncomingInvitation(raw: String): Boolean {
        val s = raw.lowercase(Locale.ROOT).replace(Regex("\\s+"), "")
        if (s.isBlank()) return false
        val chinese = listOf(
            "邀请你进行语音通话", "邀请你进行视频通话", "邀请你语音通话", "邀请你视频通话",
            "邀请你通话", "邀请你加入语音通话", "邀请你加入视频通话",
            "向你发起语音通话", "向你发起视频通话",
            "正在呼叫你", "语音来电", "视频来电", "微信来电", "语音通话邀请", "视频通话邀请"
        )
        val english = listOf("incomingcall", "incomingvideocall", "incomingvoicecall", "invitedyoutoavideocall", "invitedyoutoavoicecall")
        return chinese.any { it in s } || english.any { it in s }
    }

    fun isAnswerLabel(label: String): Boolean {
        val s = label.lowercase(Locale.ROOT).replace(Regex("\\s+"), "")
        if (s.isEmpty()) return false
        if (listOf("拒绝", "挂断", "取消", "结束", "decline", "reject", "hangup", "endcall", "接听失败").any { it in s }) return false
        return s in setOf("接听", "接听电话", "接听通话", "接听视频", "接听语音", "接听视频通话", "接听语音通话", "answer", "answercall", "acceptcall") ||
            s.startsWith("接听视频") || s.startsWith("接听语音")
    }

    /** For callback and overlay contexts, use positive AND negative buttons. */
    fun hasAnswerAndReject(labels: Iterable<String>): Boolean {
        val l = labels.toList()
        return l.any(::isAnswerLabel) && l.any { text ->
            val t = text.lowercase(Locale.ROOT)
            t.contains("拒绝") || t.contains("挂断") || t.contains("decline") || t.contains("reject")
        }
    }

    fun isCallNotification(summary: String, actionLabels: Iterable<String>): Boolean =
        isIncomingInvitation(summary) || actionLabels.any(::isAnswerLabel)
}
