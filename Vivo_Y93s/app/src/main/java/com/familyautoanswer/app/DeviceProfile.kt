package com.familyautoanswer.app

import android.os.Build
import java.util.Locale

/** Vendor differences are isolated here rather than changing core call semantics. */
internal object DeviceProfile {
    private val manufacturer = Build.MANUFACTURER.orEmpty().lowercase(Locale.ROOT)
    private val model = Build.MODEL.orEmpty().lowercase(Locale.ROOT)
    val isVivoFuntouch: Boolean = manufacturer.contains("vivo") || manufacturer.contains("bbk") || model.contains("v1818")
    val isY93sAndroid81: Boolean = isVivoFuntouch &&
        (model.contains("1818") || model.contains("y93s")) && Build.VERSION.SDK_INT == 27
    val isXiaomi: Boolean = manufacturer.contains("xiaomi") || manufacturer.contains("redmi")
    val name: String = when {
        isVivoFuntouch -> "VIVO_FUNTOUCH"
        isXiaomi -> "XIAOMI_MIUI"
        else -> "ANDROID_GENERIC"
    }

    fun isSystemOverlay(packageName: String): Boolean = when {
        packageName == "com.android.systemui" -> true
        isVivoFuntouch -> packageName == "com.vivo.systemui" || packageName == "com.bbk.systemui"
        isXiaomi -> packageName == "com.miui.notification" || packageName.startsWith("com.miui.systemui")
        else -> false
    }
}
