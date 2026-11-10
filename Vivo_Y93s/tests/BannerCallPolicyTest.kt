package com.familyautoanswer.app

fun main() {
    val positives = listOf(
        "邀请你进行语音通话", "邀请你进行视频通话", "微信语音来电", "微信视频来电",
        "对方正在呼叫你", "视频通话邀请", "Incoming voice call"
    )
    val negatives = listOf(
        "收到一条普通微信消息", "你好，今天吃什么", "有人聊天提到语音通话",
        "接听", "拒绝", "普通语音消息", "微信群有人发来消息"
    )
    positives.forEach { check(BannerCallPolicy.isStrongInvitation(it)) { "missed invitation: $it" } }
    negatives.forEach { check(!BannerCallPolicy.isStrongInvitation(it)) { "message false positive: $it" } }
    println("BannerCallPolicy: ${positives.size + negatives.size} checks passed")
}
