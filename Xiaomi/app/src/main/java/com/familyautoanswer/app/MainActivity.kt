package com.familyautoanswer.app

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var logView: TextView
    private val pad by lazy { (18 * resources.displayMetrics.density).toInt() }
    private val createLogDocument = 7404

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply {
            text = "亲情接听 · V0.6 悬浮来电适配版"
            textSize = 22f
        }, match())
        root.addView(TextView(this).apply {
            text = "本版保留微信语音/视频自动接听及开机恢复检测，并增加 Android/MIUI 顶部悬浮来电窗口扫描。Android 会在开机后恢复已授权的无障碍服务；本 APP 不会绕过系统限制擅自开启无障碍权限。小米手机还需在系统设置中允许本 APP 自启动。无白名单：任何微信来电都可能被自动接听。"
            textSize = 14f
            setPadding(0, pad, 0, pad)
        }, match())
        status = TextView(this).apply { textSize = 14f; setPadding(0, pad / 2, 0, pad) }
        root.addView(status, match())
        root.addView(Button(this).apply {
            text = "打开无障碍设置（选择一种服务）"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }, match())
        root.addView(Button(this).apply {
            text = "打开应用信息（检查小米自启动权限）"
            setOnClickListener {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            }
        }, match())
        root.addView(Button(this).apply { text = "刷新日志"; setOnClickListener { refreshLogs() } }, match())
        root.addView(Button(this).apply { text = "导出诊断日志 TXT"; setOnClickListener { exportLogs() } }, match())
        root.addView(Button(this).apply {
            text = "清空日志"
            setOnClickListener {
                openFileOutput(WeChatCallAccessibilityService.LOG_FILE, MODE_PRIVATE).use { it.write(byteArrayOf()) }
                refreshLogs()
            }
        }, match())
        logView = TextView(this).apply {
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, pad, 0, pad)
        }
        root.addView(ScrollView(this).apply { addView(logView) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        updateStatus()
        refreshLogs()
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
        refreshLogs()
    }

    private fun updateStatus() {
        val standard = isServiceEnabled(WeChatCallAccessibilityService::class.java)
        val special = isServiceEnabled(com.google.android.accessibility.selecttospeak.SelectToSpeakService::class.java)
        status.text = buildString {
            append("标准诊断服务：").append(if (standard) "已开启" else "未开启")
            append("\n特殊兼容诊断服务：").append(if (special) "已开启" else "未开启")
            append("\n开机恢复：已注册 BOOT_COMPLETED 检测；系统负责恢复已授权的无障碍服务。")
            append("\n小米手机：请在应用信息/手机管家中允许自启动，并将电池限制设为不限制（如系统提供该选项）。")
            append("\n悬浮来电：新增 SystemUI/MIUI 通知窗口扫描；没有明确可访问的接听语义时不会盲点。")
            append("\n注意：一次只开启其中一种无障碍服务。")
        }
    }

    private fun isServiceEnabled(serviceClass: Class<*>): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val component = ComponentName(this, serviceClass).flattenToString()
        return enabled.split(':').any { it.equals(component, ignoreCase = true) }
    }

    private fun refreshLogs() {
        val content = runCatching {
            openFileInput(WeChatCallAccessibilityService.LOG_FILE).bufferedReader().use { it.readText() }
        }.getOrDefault("")
        logView.text = content.takeLast(100_000).ifBlank {
            "尚无日志。\n\n测试步骤：\n1. 只开启一种无障碍服务（先标准服务）。\n2. 分别测试微信全屏来电和顶部悬浮来电。\n3. B 手机停留在微信聊天列表或抖音，A 手机拨打微信语音/视频。\n4. 如果悬浮通知没有自动接听，再导出日志。\n5. 关闭标准服务后，才单独测试特殊兼容服务。"
        }
    }

    private fun exportLogs() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, "FamilyAutoAnswer_V0.6_diagnostic.txt")
        }
        startActivityForResult(intent, createLogDocument)
    }

    @Deprecated("Retained for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == createLogDocument && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            runCatching {
                val content = openFileInput(WeChatCallAccessibilityService.LOG_FILE).bufferedReader().use { it.readText() }
                contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
            }.onSuccess { refreshLogs(); logView.text = "日志已导出。\n" + logView.text }
                .onFailure { logView.text = "导出失败：${it.message}\n" + logView.text }
        }
    }

    private fun match() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = pad / 2 }
}
