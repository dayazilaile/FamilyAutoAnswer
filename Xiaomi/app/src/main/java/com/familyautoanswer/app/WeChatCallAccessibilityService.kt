package com.familyautoanswer.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * V0.6 floating-call-banner compatibility service.
 * Only attempts a click when a WeChat incoming-call signal is present and an
 * explicitly labelled positive answer control is exposed by the WeChat tree.
 * It never guesses fixed screen coordinates and never targets decline controls.
 */
open class WeChatCallAccessibilityService : AccessibilityService() {
    protected open val serviceMode: String = "STANDARD"

    private var lastIncomingSignalAt = 0L
    private var lastDumpFingerprint = ""
    private var lastDumpAt = 0L
    private var attemptsForCurrentCall = 0
    private var lastAttemptAt = 0L
    private var answerDispatchedForCurrentCall = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        appendLog("SERVICE_CONNECTED mode=$serviceMode sdk=${Build.VERSION.SDK_INT} manufacturer=${safe(Build.MANUFACTURER)} model=${safe(Build.MODEL)} autoAnswer=ON")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        val isSystemOverlayEvent = isSystemOverlayPackage(pkg)
        if (pkg != WECHAT_PACKAGE && !isSystemOverlayEvent) return

        val now = SystemClock.elapsedRealtime()
        val eventText = collectEventText(event)
        val className = event.className?.toString().orEmpty()

        if (pkg == WECHAT_PACKAGE) {
            appendLog("EVENT mode=$serviceMode pkg=$pkg type=${eventTypeName(event.eventType)} class=${safe(className)} text=${safe(redactContact(eventText))}")

            var notificationText = ""
            if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
                notificationText = readNotification(event)
                if (isIncomingInvite(notificationText)) {
                    markIncomingSignal(now, "notification")
                    tryNotificationAnswerAction(event)
                }
                if (isCallEndSignal(notificationText)) clearIncomingSignal("notification_terminal")
            }

            if (isIncomingInvite(eventText)) markIncomingSignal(now, "event_text")
            if (isCallEndSignal(eventText)) clearIncomingSignal("event_terminal")

            val isVoipWindow = className.contains("VideoActivity", ignoreCase = true) ||
                className.contains("Voip", ignoreCase = true) ||
                className.contains("VoiceActivity", ignoreCase = true)
            val activeCallSignal = lastIncomingSignalAt != 0L && now - lastIncomingSignalAt <= CALL_SIGNAL_WINDOW_MS
            val shouldInspect = isVoipWindow || activeCallSignal || isIncomingInvite(notificationText)

            if (shouldInspect && event.eventType != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
                inspectCallRoots(event, if (isVoipWindow) "voip_window:$className" else "recent_call_event", activeCallSignal)
            }
        } else {
            if (isIncomingInvite(eventText)) markIncomingSignal(now, "system_overlay_event")
            val activeSignal = lastIncomingSignalAt != 0L && now - lastIncomingSignalAt <= CALL_SIGNAL_WINDOW_MS
            if (activeSignal || eventText.contains("微信") || eventText.contains("来电") || eventText.contains("邀请你")) {
                appendLog("SYSTEM_OVERLAY_EVENT pkg=${safe(pkg)} type=${eventTypeName(event.eventType)} class=${safe(className)} text=${safe(redactContact(eventText))}")
            }
            // MIUI/Android may render the compact incoming-call banner in a SystemUI window,
            // not in WeChat's VideoActivity. Inspect those windows only while a fresh WeChat
            // incoming-call signal is active.
            if (activeSignal) {
                inspectCallRoots(event, "system_overlay_call_banner", true)
            }
        }
    }

    private fun markIncomingSignal(now: Long, source: String) {
        if (lastIncomingSignalAt == 0L || now - lastIncomingSignalAt > NEW_CALL_RESET_MS) {
            attemptsForCurrentCall = 0
            lastAttemptAt = 0L
            answerDispatchedForCurrentCall = false
        }
        lastIncomingSignalAt = now
        appendLog("CALL_SIGNAL mode=$serviceMode source=$source")
    }

    private fun clearIncomingSignal(reason: String) {
        lastIncomingSignalAt = 0L
        attemptsForCurrentCall = 0
        lastAttemptAt = 0L
        answerDispatchedForCurrentCall = false
        appendLog("CALL_SIGNAL_CLEARED mode=$serviceMode reason=$reason")
    }

    private fun readNotification(event: AccessibilityEvent): String {
        val notification = event.parcelableData as? Notification ?: run {
            appendLog("NOTIFICATION mode=$serviceMode parcelable=not_notification")
            return ""
        }
        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val combined = listOf(title, text, bigText, subText).filter { it.isNotBlank() }.joinToString(" | ")
        val actionTitles = notification.actions.orEmpty().mapNotNull { it.title?.toString() }.joinToString(",")
        appendLog("NOTIFICATION mode=$serviceMode title=${safe(redactContact(title))} text=${safe(redactContact(text))} bigText=${safe(redactContact(bigText))} actions=${notification.actions?.size ?: 0} actionTitles=${safe(actionTitles)}")
        return combined
    }

    /** Use a notification's explicit positive action when Android exposes one. */
    private fun tryNotificationAnswerAction(event: AccessibilityEvent) {
        val notification = event.parcelableData as? Notification ?: return
        val action = notification.actions.orEmpty().firstOrNull { candidate ->
            val title = candidate.title?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
            title.isNotBlank() &&
                NEGATIVE_LABELS.none { it in title } &&
                (POSITIVE_LABELS.any { it in title } || title in setOf("视频通话", "语音通话", "video call", "voice call"))
        } ?: return
        runCatching {
            action.actionIntent.send()
            answerDispatchedForCurrentCall = true
            appendLog("NOTIFICATION_ANSWER_ACTION_SENT title=${safe(action.title?.toString().orEmpty())}")
        }.onFailure {
            appendLog("NOTIFICATION_ANSWER_ACTION_FAILED error=${safe(it.javaClass.simpleName + ":" + it.message)}")
        }
    }

    private fun inspectCallRoots(event: AccessibilityEvent, reason: String, recentCallSignal: Boolean) {
        val candidates = mutableListOf<Pair<String, AccessibilityNodeInfo>>()
        runCatching { event.source?.let { candidates.add("event.source" to it) } }
        runCatching { rootInActiveWindow?.let { candidates.add("rootInActiveWindow" to it) } }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            runCatching {
                windows?.forEachIndexed { index, window ->
                    val root = window.root
                    if (root != null) candidates.add("windows[$index]:type=${window.type}:layer=${window.layer}" to root)
                }
            }.onFailure { appendLog("WINDOW_ENUMERATION_FAILED mode=$serviceMode error=${safe(it.javaClass.simpleName + ":" + it.message)}") }
        }

        if (candidates.isEmpty()) {
            appendLog("ROOT_UNAVAILABLE mode=$serviceMode reason=${safe(reason)}")
            return
        }

        val seen = HashSet<String>()
        for ((sourceName, root) in candidates) {
            val children = ArrayList<AccessibilityNodeInfo>()
            try {
                val rootPackage = root.packageName?.toString().orEmpty()
                val isWeChatRoot = rootPackage == WECHAT_PACKAGE
                val isSystemOverlayRoot = isSystemOverlayPackage(rootPackage)
                if (!isWeChatRoot && !(isSystemOverlayRoot && recentCallSignal)) continue
                collectChildNodes(root, 1, children)
                val allNodes = ArrayList<AccessibilityNodeInfo>(children.size + 1)
                allNodes.add(root)
                allNodes.addAll(children)
                val rootBounds = boundsOf(root)
                val key = "$rootPackage:${root.windowId}:${root.className}:$rootBounds"
                if (!seen.add(key)) continue

                val inviteInTree = allNodes.any { isIncomingInvite(nodeText(it)) }
                val terminalInTree = allNodes.any { isCallEndSignal(nodeText(it)) }
                if (terminalInTree) {
                    clearIncomingSignal("terminal_text_in_wechat_tree")
                }
                val activeIncomingContext = inviteInTree || (recentCallSignal && lastIncomingSignalAt != 0L)

                val fingerprint = buildString {
                    append(rootPackage).append('|').append(root.windowId).append('|').append(root.className).append('|').append(rootBounds)
                    allNodes.forEach { append('|').append(it.className).append(':').append(it.viewIdResourceName).append(':').append(nodeText(it)).append(':').append(boundsOf(it)) }
                }.hashCode().toString()

                if (fingerprint != lastDumpFingerprint || SystemClock.elapsedRealtime() - lastDumpAt >= DUMP_REPEAT_INTERVAL_MS) {
                    lastDumpFingerprint = fingerprint
                    lastDumpAt = SystemClock.elapsedRealtime()
                    appendLog("TREE mode=$serviceMode package=${safe(rootPackage)} kind=${if (isWeChatRoot) "WECHAT" else "SYSTEM_OVERLAY"} reason=${safe(reason)} source=${safe(sourceName)} rootClass=${safe(root.className?.toString().orEmpty())} nodes=${allNodes.size} incomingContext=$activeIncomingContext")
                    allNodes.take(MAX_NODES_PER_ROOT).forEachIndexed { index, node ->
                        appendLog("NODE mode=$serviceMode i=$index cls=${safe(node.className?.toString().orEmpty())} id=${safe(node.viewIdResourceName.orEmpty())} text=${safe(redactContact(node.text?.toString().orEmpty()))} desc=${safe(redactContact(node.contentDescription?.toString().orEmpty()))} click=${node.isClickable} enabled=${node.isEnabled} visible=${node.isVisibleToUser} bounds=${boundsOf(node)}")
                    }
                }

                if (!activeIncomingContext) continue
                if (answerDispatchedForCurrentCall) continue
                val now = SystemClock.elapsedRealtime()
                if (attemptsForCurrentCall >= MAX_ANSWER_ATTEMPTS || now - lastAttemptAt < ANSWER_RETRY_INTERVAL_MS) continue

                val answerNode = allNodes
                    .filter { isPositiveAnswerNode(it, isSystemOverlayRoot) && it.isEnabled && it.isVisibleToUser && isReasonableAnswerBounds(it) }
                    .minByOrNull { boundsOfRect(it).let { rect -> rect.width().toLong() * rect.height().toLong() } }
                if (answerNode == null) {
                    appendLog("ANSWER_CONTROL_NOT_FOUND mode=$serviceMode package=${safe(rootPackage)} kind=${if (isWeChatRoot) "WECHAT" else "SYSTEM_OVERLAY"} reason=${safe(reason)} incomingContext=true")
                    continue
                }

                attemptsForCurrentCall++
                lastAttemptAt = now
                appendLog("ANSWER_CONTROL_FOUND mode=$serviceMode cls=${safe(answerNode.className?.toString().orEmpty())} id=${safe(answerNode.viewIdResourceName.orEmpty())} text=${safe(redactContact(answerNode.text?.toString().orEmpty()))} desc=${safe(redactContact(answerNode.contentDescription?.toString().orEmpty()))} clickable=${answerNode.isClickable} bounds=${boundsOf(answerNode)}")

                val result = performSemanticAnswerClick(answerNode)
                if (result) {
                    answerDispatchedForCurrentCall = true
                    appendLog("ANSWER_ACTION_DISPATCHED mode=$serviceMode attempt=$attemptsForCurrentCall; verify on caller device whether call connected")
                } else {
                    appendLog("ANSWER_ACTION_FAILED mode=$serviceMode attempt=$attemptsForCurrentCall")
                }
            } catch (t: Throwable) {
                appendLog("TREE_READ_FAILED mode=$serviceMode source=${safe(sourceName)} error=${safe(t.javaClass.simpleName + ":" + t.message)}")
            } finally {
                children.forEach { runCatching { it.recycle() } }
                runCatching { root.recycle() }
            }
        }
    }

    private fun collectChildNodes(node: AccessibilityNodeInfo, depth: Int, out: MutableList<AccessibilityNodeInfo>) {
        if (depth > MAX_DEPTH || out.size >= MAX_NODES_PER_ROOT) return
        for (i in 0 until node.childCount) {
            if (out.size >= MAX_NODES_PER_ROOT) break
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            out.add(child)
            collectChildNodes(child, depth + 1, out)
        }
    }

    private fun nodeText(node: AccessibilityNodeInfo): String = buildString {
        node.text?.toString()?.let { append(it).append(' ') }
        node.contentDescription?.toString()?.let { append(it).append(' ') }
    }

    private fun isPositiveAnswerNode(node: AccessibilityNodeInfo, isSystemOverlay: Boolean): Boolean {
        val label = nodeText(node).trim().lowercase(Locale.ROOT)
        if (label.isBlank()) return false
        if (NEGATIVE_LABELS.any { it in label }) return false
        if (POSITIVE_LABELS.any { it in label }) return true

        // Xiaomi/Android compact call banners may expose the green camera/phone action
        // with a short accessibility description instead of the literal word "接听".
        // Accept only an exact, positive call-action label on a clickable control and only
        // while the event is being read from a SystemUI/MIUI overlay during a fresh call.
        if (isSystemOverlay) {
            val normalized = label.replace(Regex("\\s+"), "")
            val clickable = node.isClickable || runCatching {
                node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }
            }.getOrDefault(false)
            val className = node.className?.toString().orEmpty().lowercase(Locale.ROOT)
            val controlLike = className.contains("button") || className.contains("imageview") || clickable
            val compactAnswerLabels = setOf(
                "视频通话", "语音通话", "接听视频", "接听语音",
                "接听视频通话", "接听语音通话", "videocall", "voicecall"
            )
            return clickable && controlLike && normalized in compactAnswerLabels
        }
        return false
    }

    private fun isSystemOverlayPackage(packageName: String): Boolean =
        packageName == SYSTEM_UI_PACKAGE ||
            packageName == "com.miui.notification" ||
            packageName.startsWith("com.miui.systemui")

    /**
     * First tries ACTION_CLICK on the labelled node, then its nearest clickable
     * ancestor. As a last resort, dispatches a gesture at the centre of the
     * explicitly labelled answer node's current bounds (never a fixed coordinate).
     */
    private fun performSemanticAnswerClick(node: AccessibilityNodeInfo): Boolean {
        val hasClickAction = runCatching { node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } }.getOrDefault(false)
        if ((node.isClickable || hasClickAction) && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            appendLog("ANSWER_CLICK_METHOD=node_action")
            return true
        }

        var parent = runCatching { node.parent }.getOrNull()
        repeat(MAX_CLICKABLE_ANCESTORS) {
            val current = parent ?: return@repeat
            val clickable = current.isClickable || runCatching {
                current.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }
            }.getOrDefault(false)
            if (clickable && current.isEnabled && current.isVisibleToUser && isReasonableAnswerBounds(current)) {
                val clicked = current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                current.recycle()
                if (clicked) {
                    appendLog("ANSWER_CLICK_METHOD=clickable_parent")
                    return true
                }
            } else {
                val next = runCatching { current.parent }.getOrNull()
                current.recycle()
                parent = next
                return@repeat
            }
            parent = null
        }
        parent?.let { runCatching { it.recycle() } }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val rect = boundsOfRect(node)
            if (!rect.isEmpty && rect.width() >= 8 && rect.height() >= 8 && isReasonableAnswerBounds(node)) {
                val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 70))
                    .build()
                val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        appendLog("ANSWER_GESTURE_COMPLETED bounds=$rect")
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        appendLog("ANSWER_GESTURE_CANCELLED bounds=$rect")
                    }
                }, null)
                if (accepted) {
                    appendLog("ANSWER_CLICK_METHOD=semantic_bounds_gesture bounds=$rect")
                    return true
                }
            }
        }
        return false
    }

    private fun isReasonableAnswerBounds(node: AccessibilityNodeInfo): Boolean {
        val rect = boundsOfRect(node)
        if (rect.isEmpty || rect.width() < 8 || rect.height() < 8) return false
        val screenArea = resources.displayMetrics.widthPixels.toLong() * resources.displayMetrics.heightPixels.toLong()
        val nodeArea = rect.width().toLong() * rect.height().toLong()
        // A labelled answer control should be a control-sized region, not a full-screen container.
        return screenArea > 0L && nodeArea <= screenArea / 5L
    }

    private fun boundsOfRect(node: AccessibilityNodeInfo): Rect {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return rect
    }

    private fun boundsOf(node: AccessibilityNodeInfo): String = boundsOfRect(node).let { "${it.left},${it.top},${it.right},${it.bottom}" }

    private fun collectEventText(event: AccessibilityEvent): String {
        val pieces = ArrayList<String>()
        runCatching { event.text?.forEach { pieces.add(it?.toString().orEmpty()) } }
        runCatching { event.contentDescription?.let { pieces.add(it.toString()) } }
        return pieces.filter { it.isNotBlank() }.joinToString(" | ")
    }

    private fun isIncomingInvite(text: String): Boolean {
        if (text.isBlank()) return false
        val t = text.lowercase(Locale.ROOT)
        if (isCallEndSignal(text)) return false
        return INCOMING_LABELS.any { it in t }
    }

    private fun isCallEndSignal(text: String): Boolean {
        if (text.isBlank()) return false
        return TERMINAL_LABELS.any { it in text.lowercase(Locale.ROOT) }
    }

    private fun redactContact(value: String): String {
        if (value.isBlank()) return value
        return value.replace(Regex(".{1,24}邀请你"), "联系人邀请你")
    }

    private fun eventTypeName(type: Int): String = when (type) {
        AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> "WINDOW_STATE_CHANGED"
        AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> "WINDOW_CONTENT_CHANGED"
        AccessibilityEvent.TYPE_WINDOWS_CHANGED -> "WINDOWS_CHANGED"
        AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> "NOTIFICATION_STATE_CHANGED"
        AccessibilityEvent.TYPE_VIEW_CLICKED -> "VIEW_CLICKED"
        AccessibilityEvent.TYPE_VIEW_FOCUSED -> "VIEW_FOCUSED"
        else -> type.toString()
    }

    private fun safe(value: String): String = value.replace('\n', ' ').replace('\r', ' ').take(220)

    private fun appendLog(message: String) {
        val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date())
        val line = "$timestamp $message\n"
        Log.i(TAG, message)
        synchronized(LOG_LOCK) {
            runCatching {
                val file = File(filesDir, LOG_FILE)
                if (file.exists() && file.length() + line.toByteArray().size > MAX_LOG_BYTES) {
                    val retained = file.readLines().takeLast(250).joinToString("\n", postfix = "\n")
                    file.writeText("[LOG ROTATED mode=$serviceMode]\n$retained")
                }
                openFileOutput(LOG_FILE, MODE_APPEND).bufferedWriter().use { it.write(line) }
            }.onFailure { Log.e(TAG, "Cannot write diagnostic log", it) }
        }
    }

    override fun onInterrupt() { appendLog("SERVICE_INTERRUPTED mode=$serviceMode") }
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        appendLog("SERVICE_UNBOUND mode=$serviceMode")
        return super.onUnbind(intent)
    }

    companion object {
        const val LOG_FILE = "call_debug_v06.log"
        private const val TAG = "FamilyAutoAnswerV06"
        private const val WECHAT_PACKAGE = "com.tencent.mm"
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val CALL_SIGNAL_WINDOW_MS = 90_000L
        private const val NEW_CALL_RESET_MS = 15_000L
        private const val ANSWER_RETRY_INTERVAL_MS = 2_000L
        private const val MAX_ANSWER_ATTEMPTS = 3
        private const val MAX_CLICKABLE_ANCESTORS = 4
        private const val MAX_NODES_PER_ROOT = 180
        private const val MAX_DEPTH = 24
        private const val DUMP_REPEAT_INTERVAL_MS = 1_500L
        private const val MAX_LOG_BYTES = 512 * 1024L
        private val INCOMING_LABELS = listOf(
            "邀请你语音通话", "邀请你视频通话", "邀请你通话",
            "邀请你进行语音通话", "邀请你进行视频通话", "incoming call", "incoming video"
        )
        private val POSITIVE_LABELS = listOf("接听", "接受", "接通", "answer", "accept")
        private val NEGATIVE_LABELS = listOf("拒绝", "挂断", "取消", "decline", "reject", "hang up", "end call", "接听失败")
        private val TERMINAL_LABELS = listOf("已拒绝通话", "已接听", "通话结束", "已结束", "视频通话中", "语音通话中", "call ended", "call connected")
        private val LOG_LOCK = Any()
    }
}
