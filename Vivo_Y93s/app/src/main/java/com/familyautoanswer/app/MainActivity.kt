package com.familyautoanswer.app

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Compact Android 8.1 UI: every control is inside a single scrollable page. */
class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var logView: TextView
    private lateinit var logBox: ScrollView
    private lateinit var toggleLogs: Button
    private val gap by lazy { (8 * resources.displayMetrics.density).toInt() }
    private val logHeight by lazy { (180 * resources.displayMetrics.density).toInt() }
    private val createLogDocument = 7404
    private var logsVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(gap * 2, gap, gap * 2, gap)
        }
        content.addView(TextView(this).apply {
            text = "亲情接听  V0.8.4 · vivo Y93s"
            textSize = 19f
        }, row())
        status = TextView(this).apply { textSize = 13f }
        content.addView(status, row())
        if (DeviceProfile.isY93sAndroid81) {
            val settings = getSharedPreferences("call_settings", MODE_PRIVATE)
            content.addView(CheckBox(this).apply {
                text = "Y93s 全屏绿色按钮辅助接听"
                textSize = 13f
                isChecked = settings.getBoolean("y93s_fullscreen_touch", true)
                setOnCheckedChangeListener { _, enabled ->
                    settings.edit().putBoolean("y93s_fullscreen_touch", enabled).apply()
                }
            }, row())
        }
        content.addView(action("无障碍权限设置") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, row())
        content.addView(action("微信通知辅助授权（推荐）") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }, row())
        content.addView(action("后台运行设置") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            })
        }, row())
        content.addView(action("刷新权限与服务状态") { updateStatus(); refreshLogs() }, row())
        toggleLogs = action("展开诊断日志") {
            logsVisible = !logsVisible
            logBox.visibility = if (logsVisible) View.VISIBLE else View.GONE
            toggleLogs.text = if (logsVisible) "收起诊断日志" else "展开诊断日志"
            if (logsVisible) refreshLogs()
        }
        content.addView(toggleLogs, row())
        content.addView(action("导出诊断日志 TXT") { exportLogs() }, row())
        content.addView(action("清空诊断日志") {
            openFileOutput(WeChatCallAccessibilityService.LOG_FILE, MODE_PRIVATE).use { it.write(byteArrayOf()) }
            refreshLogs()
        }, row())

        logView = TextView(this).apply {
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        logBox = ScrollView(this).apply {
            visibility = View.GONE
            addView(logView)
        }
        content.addView(logBox, LinearLayout.LayoutParams(-1, logHeight).apply { bottomMargin = gap })

        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        })
        updateStatus()
        refreshLogs()
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
        if (logsVisible) refreshLogs()
    }

    private fun updateStatus() {
        val standard = isServiceEnabled(WeChatCallAccessibilityService::class.java)
        val compatible = isServiceEnabled(com.google.android.accessibility.selecttospeak.SelectToSpeakService::class.java)
        val notification = ComponentName(this, WeChatNotificationListener::class.java).flattenToString()
        val listeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        val notifyGranted = listeners.split(':').any { it.equals(notification, true) }
        val active = ServiceRuntimeState.connectedMode
        status.text = buildString {
            append("无障碍：").append(when {
                standard && compatible -> "两个同时开启（请关闭一个）"
                standard -> "标准已开启"
                compatible -> "兼容已开启"
                else -> "未开启"
            })
            append("  · 运行：").append(if (active == null) "未连接" else "已连接")
            append("\n通知辅助：").append(when {
                !notifyGranted -> "未授权"
                ServiceRuntimeState.notificationConnected -> "已连接"
                else -> "已授权（未连接）"
            })
            append("  · 系统：").append(DeviceProfile.name)
            append("\n最近事件：").append(ServiceRuntimeState.lastState)
        }
    }

    private fun isServiceEnabled(serviceClass: Class<*>): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val component = ComponentName(this, serviceClass).flattenToString()
        return enabled.split(':').any { it.equals(component, ignoreCase = true) }
    }

    private fun refreshLogs() {
        val value = runCatching {
            openFileInput(WeChatCallAccessibilityService.LOG_FILE).bufferedReader().use { it.readText() }
        }.getOrDefault("")
        logView.text = value.takeLast(18_000).ifBlank { "尚无日志。请先开启无障碍并测试一次来电。" }
    }

    private fun exportLogs() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, "FamilyAutoAnswer_V0.8.4_Y93s_fullscreen_diagnostic.txt")
        }
        startActivityForResult(intent, createLogDocument)
    }

    @Deprecated("Kept for Android 8.1 compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != createLogDocument || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        runCatching {
            val value = openFileInput(WeChatCallAccessibilityService.LOG_FILE).bufferedReader().use { it.readText() }
            val stream = contentResolver.openOutputStream(uri) ?: error("Cannot open output")
            stream.bufferedWriter().use {
                it.write("FamilyAutoAnswer version=0.8.4 sdk=${android.os.Build.VERSION.SDK_INT} profile=${DeviceProfile.name}\n")
                it.write("Privacy: no contact identifiers, message text, screenshots or notification titles are recorded.\n")
                it.write(value)
            }
        }.onFailure { logView.text = "导出失败：${it.javaClass.simpleName}" }
    }

    private fun action(label: String, callback: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { callback() }
    }

    private fun row() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = gap / 2 }
}
