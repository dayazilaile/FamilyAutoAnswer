package com.familyautoanswer.app

fun main() {
    var n = 0
    fun expect(value: Boolean, text: String) { check(value) { text }; n++ }

    expect(!CallInvitationClassifier.isIncomingInvitation("好友：下午好"), "ordinary chat not call")
    expect(!CallInvitationClassifier.isIncomingInvitation("他说语音通话挺方便"), "ordinary mention isn't a call")
    expect(CallInvitationClassifier.isIncomingInvitation("对方邀请你进行视频通话"), "video invitation")
    expect(CallInvitationClassifier.isIncomingInvitation("邀请你语音通话"), "voice invitation")
    expect(CallInvitationClassifier.isIncomingInvitation("微信语音来电"), "Funtouch call text")
    expect(CallInvitationClassifier.isIncomingInvitation("Incoming voice call"), "English incoming call")
    expect(!CallInvitationClassifier.isAnswerLabel("有人说接听电话"), "chat isn't answer control")
    expect(CallInvitationClassifier.isAnswerLabel("接听视频"), "video answer label")
    expect(!CallInvitationClassifier.isAnswerLabel("拒绝"), "reject isn't answer")
    expect(CallInvitationClassifier.hasAnswerAndReject(listOf("接听", "拒绝")), "call button pair")
    expect(!CallInvitationClassifier.hasAnswerAndReject(listOf("接听", "普通消息")), "no reject => not enough")
    expect(!CallInvitationClassifier.isCallNotification("普通消息：早上好", emptyList()), "message notification")
    expect(CallInvitationClassifier.isCallNotification("普通消息", listOf("拒绝", "接听")), "call notification action")
    val tracker = CallSignalTracker()
    tracker.onOrdinaryMessage() // *message first*
    expect(!tracker.isActive(1000), "message should not start a call")
    expect(tracker.onInvitation(1200), "later call must create session")
    expect(tracker.isActive(1500), "call tracked after earlier message")
    tracker.onOrdinaryMessage()
    expect(tracker.isActive(1700), "later message must not clear call")
    println("CallInvitationClassifier: $n checks passed (message-first, call-first, controls)")
}
