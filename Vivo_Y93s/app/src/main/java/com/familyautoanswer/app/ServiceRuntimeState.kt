package com.familyautoanswer.app

/** Process-local diagnostics, never claims a disabled or killed service is connected. */
internal object ServiceRuntimeState {
    @Volatile var connectedMode: String? = null
        private set
    @Volatile var notificationConnected = false
        private set
    @Volatile var lastState: String = "未测试"
        private set

    fun connected(mode: String) { connectedMode = mode; lastState = "无障碍服务已连接" }
    fun disconnected(mode: String) {
        if (connectedMode == mode) connectedMode = null
        lastState = "无障碍服务已断开"
    }
    fun notificationService(value: Boolean) { notificationConnected = value }
    fun event(state: String) { lastState = state }
}
