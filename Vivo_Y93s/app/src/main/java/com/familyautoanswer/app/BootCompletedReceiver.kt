package com.familyautoanswer.app

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records that Android completed boot and checks whether one of our accessibility
 * services is still enabled. Android itself is responsible for rebinding an enabled
 * AccessibilityService. This receiver intentionally does not try to enable the service
 * or launch an Activity from the background.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()

        val standardEnabled = isEnabled(
            context,
            WeChatCallAccessibilityService::class.java,
            enabled
        )
        val compatibilityEnabled = isEnabled(
            context,
            com.google.android.accessibility.selecttospeak.SelectToSpeakService::class.java,
            enabled
        )

        val state = when {
            standardEnabled && compatibilityEnabled -> "both_enabled_check_configuration"
            standardEnabled -> "standard_enabled_system_rebind_expected"
            compatibilityEnabled -> "compatibility_enabled_system_rebind_expected"
            else -> "no_accessibility_service_enabled_user_action_required"
        }
        val line = "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())} BOOT_COMPLETED state=$state standard=$standardEnabled compatibility=$compatibilityEnabled\n"

        Log.i(TAG, line.trim())
        synchronized(LOG_LOCK) {
            runCatching {
                val file = java.io.File(context.filesDir, WeChatCallAccessibilityService.LOG_FILE)
                if (file.exists() && file.length() + line.toByteArray().size > MAX_LOG_BYTES) {
                    val retained = file.readLines().takeLast(250).joinToString("\n", postfix = "\n")
                    file.writeText("[LOG ROTATED boot]\n$retained")
                }
                context.openFileOutput(WeChatCallAccessibilityService.LOG_FILE, Context.MODE_APPEND)
                    .bufferedWriter()
                    .use { it.write(line) }
            }.onFailure { Log.e(TAG, "Unable to write boot diagnostic", it) }
        }
    }

    private fun isEnabled(context: Context, serviceClass: Class<*>, enabled: String): Boolean {
        val component = ComponentName(context, serviceClass).flattenToString()
        return enabled.split(':').any { it.equals(component, ignoreCase = true) }
    }

    companion object {
        private const val TAG = "FamilyAutoAnswerBoot"
        private const val MAX_LOG_BYTES = 512 * 1024L
        private val LOG_LOCK = Any()
    }
}
