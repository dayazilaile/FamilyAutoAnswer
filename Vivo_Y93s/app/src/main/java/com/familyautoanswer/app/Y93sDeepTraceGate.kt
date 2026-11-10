package com.familyautoanswer.app

/**
 * Monotonic per-category rate gate for anonymous diagnostic telemetry.
 * Sampling avoids overwhelming a slow Android 8.1 UI thread with duplicate traces.
 */
internal class Y93sDeepTraceGate {
    private val previous = HashMap<String, Long>()

    fun allow(key: String, nowMs: Long, minimumIntervalMs: Long): Boolean {
        val previousAt = previous[key]
        if (previousAt != null && nowMs >= previousAt &&
            nowMs - previousAt < minimumIntervalMs) return false
        previous[key] = nowMs
        if (previous.size > 120) previous.clear()
        return true
    }
}
