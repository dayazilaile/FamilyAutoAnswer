package com.familyautoanswer.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.KeyguardManager
import android.app.PendingIntent
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.view.WindowManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * V0.8.4: every verified invitation gets an independent lifetime after a real UI departure.
 * Discovery runs even before the call-tracking session starts, so an earlier
 * ordinary message cannot suppress recognition of the next call.
 * Optional notification-listener backup is enabled only by user approval.
 * The periodic scan survives notification overlays and checks live window roots.
 * Screenshot-derived normalized coordinates are ONLY used on opt-in, verified
 * Y93s fullscreen calls after the accessibility tree has proven inaccessible.
 * No forced accessibility permission, no lock-screen bypass.
 */
open class WeChatCallAccessibilityService : AccessibilityService() {
    protected open val serviceMode = "STANDARD"

    private val tracker = CallSignalTracker()
    private val handler = Handler(Looper.getMainLooper())
    private var scanScheduled = false
    private var lastProgressLogAt = 0L
    private var lastEventScanAt = 0L
    private var lastDiscoveryAt = -1L
    private var deferredDiscovery: Runnable? = null
    private var lastCallOpenAttemptAt = -1L
    private var lastBannerExpandAttemptAt = -1L
    private var bannerExpandAttempts = 0
    private var afterExpandUntil = -1L
    private var pendingCallContentIntent: PendingIntent? = null
    private var pendingCallAnswerIntent: PendingIntent? = null
    private var passiveProbeUntil = -1L
    private var passiveProbeScheduled = false
    private var lastProbeLogAt = -1L
    private var lastEventTraceAt = -1L
    private var lastVoipActivityAt = -1L
    // A notification without visible text is not automatically an ordinary message.
    // A fresh FULL_SCREEN_INTENT or CALL category is vendor-independent call metadata.
    private var lastOpaqueWechatNotificationAt = -1L
    private var lastConfirmedNotificationSignalAt = -1L
    private var lastNotificationListenerEventAt = -1L
    private var notificationListenerConnected = false
    private var running = false

    // Old Funtouch fullscreen VoIP windows may announce click acceptance without
    // actually answering. Confirm the live target before touch fallback.
    // These fields only affect the vivo fullscreen path; banners remain unchanged.
    private var fullScreenFirstSeenAt = -1L
    private var fullScreenFallback: Runnable? = null
    private var fullScreenFallbackQueuedAt = -1L

    // The Y93s screenshot shows a green unlabeled Answer icon in the bottom-right.
    // Funtouch 8.1 may expose only a one-node surface, so neither ACTION_CLICK
    // nor a bounds-based gesture is possible. Require a separately confirmed
    // incoming call, foreground WeChat, portrait Y93s, and a stable sparse root.
    private var incomingSignalVerified = false
    private var incomingSignalVerifiedAt = -1L
    private var lastVerifiedPairedFullscreenAt = -1L
    private var lastVerifiedPairedFullscreenWindow = -1
    private var y93sSparseFirstSeenAt = -1L
    private var y93sScreenshotGestureSent = false
    // The previous 65-second cross-call guard blocked rapid legitimate redials.
    // Per-session y93sScreenshotGestureSent is the only screenshot-tap guard.
    private val repeatCallPolicy = RepeatCallSessionPolicy()
    private var callSequence = 0
    private var lastDetailedDiagnosticsAt = -1L
    private var lastY93sTraceAt = -1L
    private var lastRearmTraceAt = -1L
    // Diagnostic only: throttled anonymous UI structure and timing snapshots.
    // Do not log node.text, contentDescription, user-visible labels or contact IDs.
    private val deepTraceGate = Y93sDeepTraceGate()
    private var lastScreenEventAt = -1L
    private var lastScreenEventClass = "NONE"
    private var lastScreenEventType = 0

    // Funtouch may not deliver a second notification/window event when a
    // prior message banner is present. A low-frequency check is a fallback.
    // Handler does not hold a wakelock; it stops when Android unbinds the service.
    private val idleProbeRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.elapsedRealtime()
            if (DeviceProfile.isVivoFuntouch && !tracker.isActive(now) && now > passiveProbeUntil) {
                discoverIncomingCallFromWindows(null, now)
            }
            handler.postDelayed(this, IDLE_PROBE_MS)
        }
    }

    private val passiveProbeRunnable = object : Runnable {
        override fun run() {
            passiveProbeScheduled = false
            val now = SystemClock.elapsedRealtime()
            if (now > passiveProbeUntil || tracker.answerSent) return
            if (!tracker.isActive(now)) discoverIncomingCallFromWindows(null, now)
            if (now < passiveProbeUntil && !tracker.isActive(SystemClock.elapsedRealtime())) schedulePassiveProbe()
        }
    }

    private fun schedulePassiveProbe() {
        if (passiveProbeScheduled) return
        passiveProbeScheduled = true
        handler.postDelayed(passiveProbeRunnable, PASSIVE_PROBE_MS)
    }

    /** A previous chat notification may hide a later call banner on Funtouch. */
    private fun armAfterMessage(now: Long, source: String) {
        if (!DeviceProfile.isVivoFuntouch || tracker.isActive(now)) return
        passiveProbeUntil = now + PASSIVE_PROBE_WINDOW_MS
        if (lastProbeLogAt < 0L || now - lastProbeLogAt > 12_000L) {
            appendLog("MESSAGE_FIRST_PROBE source=$source window_seconds=75")
            lastProbeLogAt = now
        }
        schedulePassiveProbe()
    }

    /** Call text/notification or an Answer control INSIDE a VoIP full-screen activity. */
    private fun verifyIncomingInvitation(now: Long, source: String) {
        if (!incomingSignalVerified && DeviceProfile.isY93sAndroid81) {
            appendLog("Y93S_INCOMING_EVIDENCE_CONFIRMED source=$source")
        }
        incomingSignalVerified = true
        incomingSignalVerifiedAt = now
        repeatCallPolicy.recordVerifiedIncoming(now)
    }

    internal fun onOrdinaryWechatNotification() {
        handler.post { armAfterMessage(SystemClock.elapsedRealtime(), "notification_listener") }
    }

    private val scanRunnable = object : Runnable {
        override fun run() {
            scanScheduled = false
            val now = SystemClock.elapsedRealtime()
            if (!tracker.isActive(now)) {
                if (!tracker.answerSent) appendLog("CALL_TRACKING_STOP id=$callSequence reason=timeout_or_cleared attempts=${tracker.attemptCount} screenshot_touch=$y93sScreenshotGestureSent")
                return
            }
            fsTraceTick(now, "periodic")
            fsTraceWindows(now, "periodic")
            inspectCallRoots(null, "periodic", now)
            if (DeviceProfile.isVivoFuntouch && tracker.isActive(SystemClock.elapsedRealtime())) {
                tryOpenCallFromOriginalNotification(SystemClock.elapsedRealtime())
            }
            if (DeviceProfile.isY93sAndroid81 &&
                (tracker.hasAttempted || repeatCallPolicy.hasVerifiedIncoming)) {
                if (topApplicationCategory() == "OTHER_APP" &&
                    repeatCallPolicy.noteDeparture(now, "periodic_other_foreground_app")) {
                    appendLog("CALL_UI_LEFT id=$callSequence source=periodic_other_foreground_app")
                }
            }
            if (tracker.isActive(SystemClock.elapsedRealtime())) scheduleScan()
        }
    }

    /** Timeline sampled on the main thread; no raw UI text/notification contents. */
    private fun fsTrace(now: Long, key: String, minGapMs: Long, message: String) {
        if (!DeviceProfile.isY93sAndroid81 || !deepTraceGate.allow(key, now, minGapMs)) return
        appendLog("FS_TRACE $message")
    }

    private fun fsTraceEvent(event: AccessibilityEvent, pkg: String, now: Long) {
        if (!DeviceProfile.isY93sAndroid81) return
        val isWeChat = pkg == WECHAT
        val className = safe(event.className?.toString().orEmpty().substringAfterLast('.'))
        lastScreenEventAt = now
        lastScreenEventClass = if (isWeChat) className else "SYS"
        lastScreenEventType = event.eventType
        val session = if (tracker.isActive(now)) "active" else "idle"
        val key = "event:${if (isWeChat) "wechat" else "system"}:${event.eventType}:$className:$session"
        val gap = if (isWeChat && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) 0L else 650L
        fsTrace(now, key, gap,
            "EVENT session=$session id=$callSequence pkg=${if (isWeChat) "WECHAT" else "SYSTEM_UI"}" +
            " type=${event.eventType} class=$className window=${event.windowId}" +
            " event_delay_ms=${(SystemClock.uptimeMillis() - event.eventTime).coerceAtLeast(0L)}" +
            " change_types=${event.contentChangeTypes} tracker=${tracker.isActive(now)}")
    }

    private fun fsTraceTick(now: Long, where: String) {
        if (!DeviceProfile.isY93sAndroid81 || !tracker.isActive(now)) return
        fsTrace(now, "tick", 1_350L,
            "TICK id=$callSequence where=$where age_ms=${tracker.elapsedMs(now)}" +
            " attempts=${tracker.attemptCount} answer_hint=${tracker.answerSent}" +
            " verified=$incomingSignalVerified verified_age_ms=${ageOf(now, incomingSignalVerifiedAt)}" +
            " voip_age_ms=${ageOf(now, lastVoipActivityAt)}" +
            " fullscreen_age_ms=${ageOf(now, fullScreenFirstSeenAt)}" +
            " sparse_age_ms=${ageOf(now, y93sSparseFirstSeenAt)}" +
            " fallback_queued=${fullScreenFallback != null}" +
            " gesture_sent=$y93sScreenshotGestureSent" +
            " keyguard=${lockSnapshot().keyguardShowing} interactive=${lockSnapshot().screenInteractive}" +
            " last_event_type=$lastScreenEventType last_event_class=$lastScreenEventClass" +
            " last_event_age_ms=${ageOf(now, lastScreenEventAt)}")
    }

    private data class LockSnapshot(val keyguardShowing: Boolean, val deviceLocked: Boolean, val screenInteractive: Boolean)

    private fun lockSnapshot(): LockSnapshot {
        val kg = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        return LockSnapshot(
            keyguardShowing = runCatching { kg?.isKeyguardLocked ?: false }.getOrDefault(false),
            deviceLocked = runCatching { kg?.isDeviceLocked ?: false }.getOrDefault(false),
            screenInteractive = runCatching { pm?.isInteractive ?: false }.getOrDefault(false)
        )
    }

    private fun geometryVerifiedWechatIncoming(
        root: AccessibilityNodeInfo,
        nodes: List<AccessibilityNodeInfo>
    ): Boolean {
        if (!DeviceProfile.isY93sAndroid81 ||
            root.packageName?.toString() != WECHAT) return false
        val point = Point()
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return false
        wm.defaultDisplay.getRealSize(point)
        val rr = Rect().also { root.getBoundsInScreen(it) }
        val controls = nodes.mapNotNull { node ->
            if (!node.isVisibleToUser || !node.isEnabled || !hasClickableAncestor(node)) return@mapNotNull null
            val label = nodeLabel(node)
            val answer = isAnswerLabel(label) || hasExplicitAnswerResourceId(node)
            val reject = label.lowercase(Locale.ROOT).let { t ->
                t.contains("拒绝") || t.contains("decline") || t.contains("reject")
            }
            if (!answer && !reject) return@mapNotNull null
            val nr = Rect().also { node.getBoundsInScreen(it) }
            Y93sIncomingScreenPolicy.Control(
                Y93sIncomingScreenPolicy.Bounds(nr.left, nr.top, nr.right, nr.bottom),
                answer, reject, true
            )
        }
        return Y93sIncomingScreenPolicy.isVerifiedIncomingFullScreen(
            point.x, point.y,
            Y93sIncomingScreenPolicy.Bounds(rr.left, rr.top, rr.right, rr.bottom), controls
        )
    }

    private fun ageOf(now: Long, at: Long): Long = if (at < 0L) -1L else (now - at).coerceAtLeast(0L)

    /** Capture windows by TYPE/LAYER and whether roots are currently readable. */
    private fun fsTraceWindows(now: Long, phase: String) {
        if (!DeviceProfile.isY93sAndroid81 || !deepTraceGate.allow("windows", now, 1_650L)) return
        val list = runCatching { windows?.toList().orEmpty() }.getOrDefault(emptyList())
        val brief = ArrayList<String>()
        for ((index, win) in list.take(9).withIndex()) {
            val root = runCatching { win.root }.getOrNull()
            try {
                val pkg = packageCategory(root?.packageName?.toString().orEmpty())
                val name = safe(root?.className?.toString().orEmpty().substringAfterLast('.'))
                val rect = Rect()
                runCatching { win.getBoundsInScreen(rect) }
                brief.add("$index:$pkg:t${win.type}:l${win.layer}:act${win.isActive}:focus${win.isFocused}:" +
                    "root${if (root == null) "N" else "Y"}:$name:${rectSummary(rect)}")
            } finally { runCatching { root?.recycle() } }
        }
        appendLog("FS_TRACE WINDOWS id=$callSequence phase=$phase total=${list.size} " + brief.joinToString(" | "))
    }

    /** Candidate geometry and accessibility flags only; never print display text. */
    private fun fsTraceRoot(
        now: Long, source: String, root: AccessibilityNodeInfo, nodes: List<AccessibilityNodeInfo>,
        isVoip: Boolean, hasBanner: Boolean, overlayCall: Boolean
    ) {
        if (!DeviceProfile.isY93sAndroid81) return
        val pkg = packageCategory(root.packageName?.toString().orEmpty())
        val key = "root:$pkg:${root.windowId}:$source"
        if (!deepTraceGate.allow(key, now, 2_000L)) return
        val rect = Rect().also { runCatching { root.getBoundsInScreen(it) } }
        val candidates = ArrayList<String>()
        val active = nodes.filter { n ->
            n.isVisibleToUser && (n.isClickable || isAnswerLabel(nodeLabel(n)) || hasExplicitAnswerResourceId(n))
        }
        for ((i, n) in active.take(12).withIndex()) {
            val r = Rect().also { runCatching { n.getBoundsInScreen(it) } }
            val label = nodeLabel(n)
            val id = n.viewIdResourceName.orEmpty()
            val shortClass = safe(n.className?.toString().orEmpty().substringAfterLast('.'))
            candidates.add("$i:$shortClass:${rectSummary(r)}:" +
                "click${n.isClickable}:enable${n.isEnabled}:answer${isAnswerLabel(label) || hasExplicitAnswerResourceId(n)}:" +
                "reject${(label.contains("拒绝") || label.contains("挂断") || label.contains("decline", true) || label.contains("reject", true))}:idVoip${id.contains("voip", true)}:" +
                "text${!n.text.isNullOrEmpty()}:desc${!n.contentDescription.isNullOrEmpty()}")
        }
        appendLog("FS_TRACE ROOT id=$callSequence source=$source pkg=$pkg win=${root.windowId} " +
            "root_class=${safe(root.className?.toString().orEmpty().substringAfterLast('.'))} " +
            "bounds=${rectSummary(rect)} nodes=${nodes.size} visible=${nodes.count { it.isVisibleToUser }} " +
            "clickable=${nodes.count { it.isClickable }} voip=$isVoip banner=$hasBanner overlayCall=$overlayCall " +
            "candidate_total=${active.size} detail=${candidates.joinToString(" | ")}")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        CallSignalBridge.attach(this)
        running = true
        handler.removeCallbacks(idleProbeRunnable)
        handler.postDelayed(idleProbeRunnable, IDLE_PROBE_MS)
        // Keep the system-reported flags: Funtouch sometimes drops custom
        // accessibility flags after reconnecting the service.
        serviceInfo?.let { info ->
            info.flags = info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            serviceInfo = info
        }
        ServiceRuntimeState.connected(serviceMode)
        notificationListenerConnected = ServiceRuntimeState.notificationConnected
        val lock = lockSnapshot()
        appendLog("Y93S_LOCK_STATE phase=service_connected keyguard=${lock.keyguardShowing} device_locked=${lock.deviceLocked} interactive=${lock.screenInteractive}")
        appendLog("SERVICE_CONNECTED version=0.8.4 fullscreen_and_lockscreen=enabled mode=$serviceMode profile=${DeviceProfile.name} sdk=${Build.VERSION.SDK_INT} model=${safe(Build.MODEL.orEmpty())} accessibility_flags=${serviceInfo?.flags ?: -1} notification_listener_connected=$notificationListenerConnected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        val now = SystemClock.elapsedRealtime()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            pkg != WECHAT && !DeviceProfile.isSystemOverlay(pkg) &&
            (tracker.hasAttempted || repeatCallPolicy.hasVerifiedIncoming)) {
            val topApp = topApplicationCategory()
            if (topApp == "OTHER_APP" && repeatCallPolicy.noteDeparture(now, "other_foreground_app")) {
                appendLog("CALL_UI_LEFT id=$callSequence source=other_foreground_app elapsed_since_attempt_ms=${repeatCallPolicy.timeSinceAttempt(now)}")
            }
        }
        if (pkg != WECHAT && !DeviceProfile.isSystemOverlay(pkg)) return
        fsTraceEvent(event, pkg, now)
        val sourceText = readEventText(event)
        if (lastEventTraceAt < 0L || now - lastEventTraceAt >= 7_000L) {
            appendLog("ACCESSIBILITY_EVENT pkg=${if (pkg == WECHAT) "WECHAT" else "SYSTEM_UI"} type=${event.eventType}")
            lastEventTraceAt = now
        }
        if (pkg == WECHAT && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val className = event.className?.toString().orEmpty()
            if (DeviceProfile.isY93sAndroid81) {
                appendLog("FS_SIGNAL WECHAT_WINDOW_TRANSITION class=${safe(className.substringAfterLast('.'))} " +
                    "window=${event.windowId} tracker=${tracker.isActive(now)} " +
                    "opaque_notification_age=${ageOf(now, lastOpaqueWechatNotificationAt)} " +
                    "confirmed_notification_age=${ageOf(now, lastConfirmedNotificationSignalAt)} " +
                    "listener_connected=${ServiceRuntimeState.notificationConnected}")
            }
            val isVoipClass = isVoipActivityClass(className)
            if (tracker.hasAttempted) {
                appendLog("WECHAT_ACTIVITY_CHANGE id=$callSequence kind=${if (isVoipClass) "VOIP" else "NON_VOIP"} class=${safe(className.substringAfterLast('.'))} elapsed_since_attempt_ms=${repeatCallPolicy.timeSinceAttempt(now)}")
            }
            // A real return to normal WeChat UI between two VoIP activity events
            // is stronger evidence of a *new* call than duplicate notifications.
            if (!isVoipClass &&
                (tracker.hasAttempted || repeatCallPolicy.hasVerifiedIncoming) &&
                (isNormalWeChatActivityClass(className) ||
                 (DeviceProfile.isY93sAndroid81 && isY93sPostCallTransitionClass(className)))) {
                // On the user's Funtouch 8.1 build AppAttachNewDownloadUI is
                // observed when leaving a call. It is NOT proof of hang-up:
                // arm a new session only when another LIVE incoming Answer UI
                // subsequently appears, never on this transition alone.
                val transition = if (isNormalWeChatActivityClass(className))
                    "wechat_normal_activity" else "y93s_wechat_post_call_transition"
                if (repeatCallPolicy.noteDeparture(now, transition)) {
                    appendLog("CALL_UI_LEFT id=$callSequence source=$transition class=${safe(className.substringAfterLast('.'))}")
                }
            }
            if (isVoipClass) {
                startCallTracking(now, "wechat_voip_activity")
                // startCallTracking may reset stale previous-call state.
                // Preserve *this new activity* as current-call evidence.
                lastVoipActivityAt = now
            }
        }

        if (pkg == WECHAT && event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val notification = event.parcelableData as? Notification
            if (notification != null) {
                processIncomingNotification(notification, now, "accessibility_notification")
            }
            // Funtouch sometimes shows a regular message first and does NOT
            // send the expected new-call notification event. Look for a real
            // incoming-call UI even if there is no ongoing tracking session.
            scheduleDeferredDiscovery()
            armAfterMessage(now, "accessibility_notification")
        }

        if (pkg == WECHAT && isIncomingInvitation(sourceText)) {
            startCallTracking(now, "wechat_event")
            verifyIncomingInvitation(now, "wechat_event")
        }
        if (DeviceProfile.isSystemOverlay(pkg) &&
            (sourceText.contains("微信") || sourceText.contains("WeChat", true)) &&
            isIncomingInvitation(sourceText)) {
            startCallTracking(now, "funtouch_systemui_call_banner")
            verifyIncomingInvitation(now, "systemui_banner")
        }

        // IMPORTANT: the old V0.7 code only scanned AFTER a call notification
        // had been recognised. This is precisely why message -> call could fail.
        // Discover a genuine call UI from live WeChat/SystemUI roots first.
        if (!tracker.isActive(now) &&
            (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
             event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
             event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
             event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) &&
            (lastDiscoveryAt < 0L || now - lastDiscoveryAt >= 250L)) {
            lastDiscoveryAt = now
            discoverIncomingCallFromWindows(event, now)
        }
        // Only a WeChat VoIP window can terminate a tracked call; ordinary text
        // messages containing words like '结束' cannot cancel tracking.
        val className = event.className?.toString().orEmpty()
        val isVoipWindow = className.contains("Voip", true) || className.contains("VideoActivity", true) || className.contains("VoiceActivity", true)
        if (pkg == WECHAT && isVoipWindow && isTerminalText(sourceText)) {
            resetTracking("voip_terminal")
            return
        }
        if (tracker.isActive(now)) {
            if (DeviceProfile.isY93sAndroid81 &&
                (lastDetailedDiagnosticsAt < 0L || now - lastDetailedDiagnosticsAt >= 2_500L)) {
                snapshotDiagnostics(now, "accessibility_event")
            }
            if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
                fsTraceTick(now, "ui_event")
                // Older vivo devices produce bursts of accessibility events;
                // limit event-driven scans to avoid hot-looping the UI thread.
                if (now - lastEventScanAt >= 350L) {
                    lastEventScanAt = now
                    inspectCallRoots(event, "ui_changed", now)
                }
            }
            scheduleScan()
        }
    }

    /** Called only after the user explicitly enables Notification Access. */
    internal fun onNotificationListenerStatus(connected: Boolean) {
        handler.post {
            notificationListenerConnected = connected
            appendLog("FS_SIGNAL LISTENER_CONNECTION connected=$connected runtime=${ServiceRuntimeState.notificationConnected}")
        }
    }

    internal fun onNotificationListenerMetadata(notification: Notification, postedAgeMs: Long, snapshot: Boolean) {
        handler.post {
            val now = SystemClock.elapsedRealtime()
            lastNotificationListenerEventAt = now
            appendLog("FS_SIGNAL LISTENER_NOTIFICATION age_ms=$postedAgeMs snapshot=$snapshot " +
                "full_screen=${notification.fullScreenIntent != null} category_call=${notification.category == Notification.CATEGORY_CALL} " +
                "priority=${notification.priority} actions=${notification.actions?.size ?: 0}")
            processIncomingNotification(notification, now, "funtouch_notification_listener", postedAgeMs, snapshot)
            if (tracker.isActive(SystemClock.elapsedRealtime())) {
                inspectCallRoots(null, "listener_notification", SystemClock.elapsedRealtime())
            }
        }
    }

    internal fun onNotificationListenerCall(notification: Notification) {
        onNotificationListenerMetadata(notification, 0L, false)
    }

    private fun processIncomingNotification(
        notification: Notification, now: Long, source: String,
        postedAgeMs: Long = 0L, fromSnapshot: Boolean = false
    ) {
        val summary = listOf(
            notification.tickerText?.toString().orEmpty(),
            notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            notification.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
            notification.extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty(),
            notification.extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        ).joinToString(" ")
        val actions = notification.actions?.toList().orEmpty()
        if (DeviceProfile.isY93sAndroid81) {
            fsTrace(now, "notification:$source", 900L,
                "NOTIFICATION source=$source flags=${notification.flags} category=${safe(notification.category.orEmpty())} " +
                "has_content_intent=${notification.contentIntent != null} " +
                "has_fullscreen_intent=${notification.fullScreenIntent != null} " +
                "priority=${notification.priority} ongoing=${notification.flags and Notification.FLAG_ONGOING_EVENT != 0} " +
                "listener_connected=${ServiceRuntimeState.notificationConnected} " +
                "actions=${actions.size} has_ticker=${notification.tickerText != null} " +
                "has_title=${notification.extras?.getCharSequence(Notification.EXTRA_TITLE) != null} " +
                "has_body=${notification.extras?.getCharSequence(Notification.EXTRA_TEXT) != null}")
        }
        val explicit = CallInvitationClassifier.isCallNotification(summary, actions.map { it.title?.toString().orEmpty() })
        val decision = Y93sNotificationSignalPolicy.classify(
            fullScreenIntent = notification.fullScreenIntent != null,
            categoryCall = notification.category == Notification.CATEGORY_CALL,
            explicitInvitation = explicit,
            ongoing = notification.flags and Notification.FLAG_ONGOING_EVENT != 0,
            ageMs = postedAgeMs,
            fromSnapshot = fromSnapshot
        )
        // Older WeChat/Funtouch posts opaque alerts: blank title/text and zero
        // action buttons. Never assume those are calls. Only OS call-specific
        // metadata can promote such a notification to verified call evidence.
        val recognizedCall = !fromSnapshot && (explicit || (DeviceProfile.isY93sAndroid81 && decision.confirmed))
        if (DeviceProfile.isY93sAndroid81) {
            appendLog("FS_SIGNAL NOTIFICATION_DECISION source=$source status=${decision.reason} " +
                "confirmed=$recognizedCall full_screen=${notification.fullScreenIntent != null} " +
                "category_call=${notification.category == Notification.CATEGORY_CALL} " +
                "actions=${actions.size} age_ms=$postedAgeMs snapshot=$fromSnapshot tracker=${tracker.isActive(now)}")
        }
        if (!recognizedCall) {
            lastOpaqueWechatNotificationAt = now
            tracker.onOrdinaryMessage()
            armAfterMessage(now, source)
            if (tracker.isActive(now)) appendLog("MESSAGE_NOTIFICATION_IGNORED active_call_unchanged")
            return
        }
        startCallTracking(now, source)
        verifyIncomingInvitation(now, if (explicit) "notification_explicit" else "notification_os_fullscreen")
        if (DeviceProfile.isY93sAndroid81 && decision.confirmed) {
            lastConfirmedNotificationSignalAt = now
            // An OS full-screen intent is an independent VoIP hint. Needed when
            // the Funtouch view is a one-node surface with no activity class.
            lastVoipActivityAt = now
            appendLog("FS_SIGNAL VERIFIED_OPAQUE_CALL id=$callSequence source=${decision.reason}")
        }
        // Never store or open the ordinary message's PendingIntent.
        if (pendingCallContentIntent == null) pendingCallContentIntent = notification.contentIntent
        val answer = actions.firstOrNull { isAnswerLabel(it.title?.toString().orEmpty()) }
        if (answer != null) pendingCallAnswerIntent = answer.actionIntent
    }

    /**
     * Discover call controls even if an earlier normal message blocked the
     * incoming notification callback. No text from a chat is sufficient to
     * trigger a click: require a call-specific window or answer/reject controls.
     */
    private fun discoverIncomingCallFromWindows(event: AccessibilityEvent?, now: Long) {
        val roots = ArrayList<AccessibilityNodeInfo>()
        runCatching { event?.source?.let { roots.add(it) } }
        runCatching { rootInActiveWindow?.let { roots.add(it) } }
        runCatching { windows?.forEach { win -> win.root?.let { roots.add(it) } } }
        val seen = HashSet<String>()
        for (root in roots) {
            val children = ArrayList<AccessibilityNodeInfo>()
            try {
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg != WECHAT && !DeviceProfile.isSystemOverlay(pkg)) continue
                val key = "$pkg|${root.windowId}|${root.className}"
                if (!seen.add(key)) continue
                collectChildNodes(root, children, 0)
                val nodes = listOf(root) + children
                val labels = nodes.map(::nodeLabel)
                val answerReject = CallInvitationClassifier.hasAnswerAndReject(labels)
                val visibleAnswer = nodes.any { it.isVisibleToUser && it.isEnabled &&
                    (isAnswerLabel(nodeLabel(it)) || hasExplicitAnswerResourceId(it)) &&
                    reasonableBounds(it) && hasClickableAncestor(it) }
                val pairedFullscreen = geometryVerifiedWechatIncoming(root, nodes)
                if (pairedFullscreen) {
                    val lock = lockSnapshot()
                    appendLog("Y93S_PAIRED_CALL_UI id=$callSequence win=${root.windowId} nodes=${nodes.size} " +
                        "keyguard=${lock.keyguardShowing} device_locked=${lock.deviceLocked} interactive=${lock.screenInteractive}")
                }
                if (DeviceProfile.isY93sAndroid81) {
                    fsTrace(now, "discovery:$pkg:${root.windowId}", 2_200L,
                        "DISCOVERY id=$callSequence pkg=${packageCategory(pkg)} win=${root.windowId} " +
                        "nodes=${nodes.size} answer_reject=$answerReject visible_answer=$visibleAnswer " +
                        "strong_invite=${labels.any { BannerCallPolicy.isStrongInvitation(it) }} paired_fullscreen=$pairedFullscreen")
                }
                // On vivo, the incoming banner may expose no 'Answer' text at
                // all. Still recognise a genuine incoming call from its strong
                // invitation marker and clickable banner.
                val expandCandidate = findIncomingBannerTarget(nodes, pkg)
                if (DeviceProfile.isVivoFuntouch &&
                    (event != null || passiveProbeUntil > now) &&
                    now - lastDiscoveryTraceAt >= 4_000L) {
                    appendLog("DISCOVERY_UI pkg=${if (pkg == WECHAT) "WECHAT" else "SYSTEM_UI"} incomingHint=${labels.any { BannerCallPolicy.isStrongInvitation(it) }} answer=$visibleAnswer expandBanner=${expandCandidate != null}")
                    lastDiscoveryTraceAt = now
                }
                if (!visibleAnswer && expandCandidate == null) continue
                val className = root.className?.toString().orEmpty()
                val voipClass = className.contains("voip", true) ||
                    className.contains("VideoActivity", true) ||
                    className.contains("VoiceActivity", true) ||
                    nodes.any { it.viewIdResourceName.orEmpty().contains("voip", true) }
                val callInvite = labels.any(::isIncomingInvitation)
                val recentVoipActivity = lastVoipActivityAt >= 0L && now - lastVoipActivityAt < 20_000L
                val isCall = if (pkg == WECHAT) {
                    pairedFullscreen || (voipClass || recentVoipActivity) || (answerReject && callInvite) ||
                        (callInvite && expandCandidate != null)
                } else {
                    val hasWeChatBrand = labels.any { it.contains("微信") || it.contains("WeChat", true) }
                    hasWeChatBrand && (callInvite || answerReject) &&
                        (visibleAnswer || expandCandidate != null)
                }
                if (isCall) {
                    ServiceRuntimeState.event("已发现微信来电界面")
                    startCallTracking(now, "live_call_ui_after_message")
                    if (pairedFullscreen) {
                        lastVoipActivityAt = now
                        lastVerifiedPairedFullscreenAt = now
                        lastVerifiedPairedFullscreenWindow = root.windowId
                        verifyIncomingInvitation(now, "y93s_paired_fullscreen_answer_reject")
                    } else if (callInvite || answerReject) verifyIncomingInvitation(now, "visible_invite_or_answer_reject")
                    // The real labelled buttons may exist for only one frame.
                    // Reuse this triggering event's original source immediately.
                    inspectCallRoots(event, "discovered_call", SystemClock.elapsedRealtime())
                    return
                }
            } catch (t: Exception) {
                throttledLog(now, "CALL_DISCOVERY_FAILED ${safe(t.javaClass.simpleName)}")
            } finally {
                children.forEach { runCatching { it.recycle() } }
                runCatching { root.recycle() }
            }
        }
    }

    private fun scheduleDeferredDiscovery() {
        // One delayed probe catches Funtouch replacing an old message banner
        // with a call window slightly AFTER the accessibility event.
        deferredDiscovery?.let { handler.removeCallbacks(it) }
        val probe = Runnable {
            deferredDiscovery = null
            if (!tracker.isActive(SystemClock.elapsedRealtime())) {
                discoverIncomingCallFromWindows(null, SystemClock.elapsedRealtime())
            }
        }
        deferredDiscovery = probe
        handler.postDelayed(probe, 1_100L)
    }

    private fun startCallTracking(now: Long, reason: String) {
        // A completed call can return to another app (or a normal WeChat screen)
        // before the 65s tracking timeout. Only a NEW VoIP activity/invitation
        // after an observed departure may start a fresh independent session.
        if (DeviceProfile.isY93sAndroid81 && tracker.isActive(now) &&
            repeatCallPolicy.shouldRestart(now, reason)) {
            appendLog("CALL_NEW_AFTER_DEPARTURE old_id=$callSequence reason=$reason away=${repeatCallPolicy.departureSource} elapsed_since_attempt_ms=${repeatCallPolicy.timeSinceAttempt(now)}")
            resetTracking("new_call_after_previous_ui_departed")
        }
        // Funtouch can replay the SAME invitation while the previous incoming
        // screen is still ringing. Do not discard verified evidence or restart
        // the once-per-call gesture guard on a repeated notification.
        if (tracker.onInvitation(now)) {
            callSequence += 1
            repeatCallPolicy.beginSession()
            incomingStartedAt = now
            lastConfirmedNotificationSignalAt = -1L
            pendingCallContentIntent = null
            pendingCallAnswerIntent = null
            lastCallOpenAttemptAt = -1L
            lastBannerExpandAttemptAt = -1L
            bannerExpandAttempts = 0
            afterExpandUntil = -1L
            cancelFullScreenFallback()
            fullScreenFirstSeenAt = -1L
            incomingSignalVerified = false
            incomingSignalVerifiedAt = -1L
            lastVerifiedPairedFullscreenAt = -1L
            lastVerifiedPairedFullscreenWindow = -1
            y93sSparseFirstSeenAt = -1L
            y93sScreenshotGestureSent = false
            lastWindowTraceAt.clear()
            lastY93sTraceAt = -1L
            lastRearmTraceAt = -1L
            appendLog("INCOMING_CALL_SESSION_START id=$callSequence reason=$reason previous_attempt_state_cleared=true idle_since_previous=independent")
            fsTrace(now, "start:$callSequence", 0L, "SESSION_START id=$callSequence reason=$reason")
            fsTraceWindows(now, "new_call")
            snapshotDiagnostics(now, "new_call")
            ServiceRuntimeState.event("检测到微信来电")
        }
        if (!tracker.answerSent) scheduleScan()
    }

    /** A real Answer candidate can be the *only* new-call signal on Y93s.
     * After a previous attempted call visibly left the call UI, we may see a
     * new incoming Answer node without any separate VoIP activity event.
     * We require a fresh live control, departure and a changed window identity
     * or a sufficiently separated transition; ordinary chat/overlay text is
     * never eligible. A duplicate of the SAME ringing window cannot rearm.
     */
    private fun restartOnFreshVisibleAnswer(
        now: Long, windowId: Int, kind: String, hasVerifiedUi: Boolean
    ) {
        if (!DeviceProfile.isY93sAndroid81 || !hasVerifiedUi ||
            !tracker.isActive(now) ||
            !(tracker.hasAttempted || repeatCallPolicy.hasVerifiedIncoming)) return
        if (!repeatCallPolicy.shouldRestartFromFreshAnswer(now, windowId, kind)) {
            if (repeatCallPolicy.hasObservedDeparture &&
                (lastRearmTraceAt < 0L || now - lastRearmTraceAt > 3_000L)) {
                appendLog("REARM_WAIT id=$callSequence live=$kind departure=${repeatCallPolicy.departureSource} " +
                    "away_ms=${repeatCallPolicy.timeSinceDeparture(now)} " +
                    "since_attempt_ms=${repeatCallPolicy.timeSinceAttempt(now)} window=$windowId")
                lastRearmTraceAt = now
            }
            return
        }
        val previousId = callSequence
        appendLog("CALL_NEW_FROM_VISIBLE_ANSWER old_id=$previousId source=verified_$kind window=$windowId departure=${repeatCallPolicy.departureSource} " +
            "since_previous_attempt_ms=${repeatCallPolicy.timeSinceAttempt(now)}")
        resetTracking("fresh_incoming_answer_after_previous_departure")
        startCallTracking(now, "verified_new_${kind}_answer")
        // The new full-screen activity may not issue another VoIP event.
        // The current fresh verified Answer view is sufficient VoIP evidence.
        if (kind == "fullscreen") lastVoipActivityAt = now
        verifyIncomingInvitation(now, "fresh_${kind}_answer_after_departure")
    }

    private fun scheduleScan() {
        if (scanScheduled) return
        scanScheduled = true
        handler.postDelayed(scanRunnable, SCAN_PERIOD_MS)
    }

    private fun resetTracking(reason: String) {
        handler.removeCallbacks(scanRunnable)
        scanScheduled = false
        appendLog("FS_TRACE SESSION_RESET id=$callSequence reason=$reason " +
            "attempts=${tracker.attemptCount} verified=$incomingSignalVerified " +
            "last_voip_age_ms=${ageOf(SystemClock.elapsedRealtime(), lastVoipActivityAt)}")
        appendLog("CALL_SESSION_END id=$callSequence reason=$reason attempts=${tracker.attemptCount} screenshot_touch=$y93sScreenshotGestureSent elapsed_ms=${tracker.elapsedMs(SystemClock.elapsedRealtime())}")
        tracker.clear()
        repeatCallPolicy.beginSession()
        lastVoipActivityAt = -1L
        lastConfirmedNotificationSignalAt = -1L
        lastRearmTraceAt = -1L
        pendingCallContentIntent = null
        pendingCallAnswerIntent = null
        lastCallOpenAttemptAt = -1L
        lastBannerExpandAttemptAt = -1L
        bannerExpandAttempts = 0
        afterExpandUntil = -1L
        cancelFullScreenFallback()
        fullScreenFirstSeenAt = -1L
        incomingSignalVerified = false
        incomingSignalVerifiedAt = -1L
        lastVerifiedPairedFullscreenAt = -1L
        lastVerifiedPairedFullscreenWindow = -1
        y93sSparseFirstSeenAt = -1L
        y93sScreenshotGestureSent = false
        appendLog("CALL_TRACKING_RESET reason=$reason")
    }

    /** Only a stored, explicitly labelled 'Answer' notification action can answer directly. */
    private fun tryOriginalNotificationAnswer(now: Long): Boolean {
        val intent = pendingCallAnswerIntent ?: return false
        if (!tracker.canAttempt(now)) return false
        tracker.recordAttempt(now)
        repeatCallPolicy.recordAttempt(now)
        appendLog("CALL_CLICK_ATTEMPT id=$callSequence kind=notification_action attempt=${tracker.attemptCount} age_ms=${tracker.elapsedMs(now)}")
        return try {
            intent.send()
            pendingCallAnswerIntent = null // do not resend a one-shot answer action
            appendLog("ANSWER_ACTION_SENT source=original_wechat_notification_action result_unverified")
            ServiceRuntimeState.event("已发送接听请求，待确认")
            scheduleScan()
            true
        } catch (t: Exception) {
            pendingCallAnswerIntent = null
            appendLog("NOTIFICATION_ANSWER_FAILED ${safe(t.javaClass.simpleName)}")
            false
        }
    }

    /** On older Funtouch, the notification may offer only an open-call action.
     * Opening its ORIGINAL PendingIntent is not the same as clicking a message.
     * After opening, only a live, labelled Answer control may be tapped.
     */
    private fun tryOpenCallFromOriginalNotification(now: Long) {
        if (!tracker.isActive(now) || pendingCallAnswerIntent != null) return
        if (lastCallOpenAttemptAt >= 0L || pendingCallContentIntent == null) return
        // If a real banner was already expanded, give vivo enough time to
        // finish creating its full-screen VoIP activity before trying the
        // notification's open intent as a fallback.
        if (afterExpandUntil > now) return
        if (now - incomingStartedAt < 1_250L) return
        val intent = pendingCallContentIntent ?: return
        lastCallOpenAttemptAt = now
        try {
            intent.send()
            appendLog("ORIGINAL_CALL_NOTIFICATION_OPEN_REQUESTED")
        } catch (t: Exception) {
            appendLog("CALL_NOTIFICATION_OPEN_FAILED ${safe(t.javaClass.simpleName)}")
        }
    }

    private var incomingStartedAt = 0L
    private val lastWindowTraceAt = mutableMapOf<String, Long>()
    private var lastDiscoveryTraceAt = -1L

    private fun inspectCallRoots(event: AccessibilityEvent?, reason: String, now: Long) {
        if (!tracker.isActive(now)) return
        if (tryOriginalNotificationAnswer(now)) return

        val roots = ArrayList<Pair<String, AccessibilityNodeInfo>>()
        runCatching { event?.source?.let { roots.add("event" to it) } }
        runCatching { rootInActiveWindow?.let { roots.add("active" to it) } }
        runCatching {
            windows?.forEachIndexed { i, w ->
                w.root?.let { roots.add("window_$i" to it) }
            }
        }
        if (roots.isEmpty()) {
            fsTrace(now, "no_roots", 1_800L, "SCAN_EMPTY id=$callSequence reason=$reason event_source=${event != null}")
            throttledLog(now, "NO_ACCESSIBLE_WINDOWS reason=$reason")
            return
        }
        val seen = HashSet<String>()
        for ((source, root) in roots) {
            val childNodes = ArrayList<AccessibilityNodeInfo>()
            try {
                val rootPackage = root.packageName?.toString().orEmpty()
                val wechatRoot = rootPackage == WECHAT
                val overlayRoot = DeviceProfile.isSystemOverlay(rootPackage)
                if (!wechatRoot && !overlayRoot) continue
                val rootKey = "$rootPackage|${root.windowId}|${root.className}"
                if (!seen.add(rootKey)) continue
                collectChildNodes(root, childNodes, 0)
                val nodes = ArrayList<AccessibilityNodeInfo>(childNodes.size + 1)
                nodes.add(root)
                nodes.addAll(childNodes)

                // A screenshot/text-free trace lets us verify that Funtouch's
                // top overlay is actually present, without logging chat contents.
                if (DeviceProfile.isVivoFuntouch && now - (lastWindowTraceAt[rootPackage] ?: -10_000L) >= 2_300L) {
                    val clickables = nodes.count { it.isClickable && it.isEnabled && it.isVisibleToUser }
                    val labeledAnswers = nodes.count { isAnswerLabel(nodeLabel(it)) || hasExplicitAnswerResourceId(it) }
                    val rootRect = Rect().also { root.getBoundsInScreen(it) }
                    appendLog("WINDOW_DETAIL id=$callSequence source=$source pkg=${if (wechatRoot) "WECHAT" else "SYSTEM_UI"} top=${isTopWindowRoot(root)} win=${root.windowId} class=${safe(root.className?.toString().orEmpty().substringAfterLast('.'))} nodes=${nodes.size} clickable=$clickables answer_candidates=$labeledAnswers bounds=${rectSummary(rootRect)}")
                    lastWindowTraceAt[rootPackage] = now
                }
                // Never tap an unrelated phone-call notification or another app's overlay.
                // For SystemUI, a WeChat/call-specific marker must be in THIS window.
                val overlayHasWeChatBrand = nodes.any { node ->
                    val label = nodeLabel(node)
                    label.contains("微信") || label.contains("wechat", true)
                }
                val overlayHasCallMarker = nodes.any { BannerCallPolicy.isStrongInvitation(nodeLabel(it)) } ||
                    CallInvitationClassifier.hasAnswerAndReject(nodes.map(::nodeLabel))
                val overlayIsWechatCall = overlayHasWeChatBrand && overlayHasCallMarker
                if (overlayRoot && !overlayIsWechatCall) continue
                // A chat message consisting of the word "接听" is not a call button.
                // For WeChat app roots require a call window, incoming invitation,
                // or the pair of explicitly labelled Answer and Decline controls.
                val rootClass = root.className?.toString().orEmpty()
                val pairedFullscreen = wechatRoot && geometryVerifiedWechatIncoming(root, nodes)
                if (pairedFullscreen) {
                    lastVerifiedPairedFullscreenAt = now
                    lastVerifiedPairedFullscreenWindow = root.windowId
                    lastVoipActivityAt = now
                    verifyIncomingInvitation(now, "y93s_live_fullscreen_pair")
                    val lock = lockSnapshot()
                    appendLog("Y93S_FULLSCREEN_PAIR_ACTIVE id=$callSequence window=${root.windowId} " +
                        "keyguard=${lock.keyguardShowing} interactive=${lock.screenInteractive}")
                }
                val isVoipContext = pairedFullscreen || rootClass.contains("Voip", true) ||
                    rootClass.contains("VideoActivity", true) ||
                    rootClass.contains("VoiceActivity", true) ||
                    nodes.any { it.viewIdResourceName.orEmpty().contains("voip", true) } ||
                    CallInvitationClassifier.hasAnswerAndReject(nodes.map(::nodeLabel))
                // Incoming banners in a normal WeChat chat may not have a VoIP
                // activity class. We only allow them when an actual incoming
                // invitation is visible in the same window and the candidate
                // belongs to a clickable TOP banner.
                val incomingBanner = findIncomingBannerTarget(nodes, rootPackage)
                fsTraceRoot(now, source, root, nodes, isVoipContext,
                    incomingBanner != null, overlayIsWechatCall)
                if (wechatRoot && !isVoipContext && incomingBanner == null) {
                    fsTrace(now, "no_voip:${root.windowId}", 1_900L,
                        "SKIP_NO_VOIP id=$callSequence source=$source nodes=${nodes.size} " +
                        "verified=$incomingSignalVerified recent_voip_age_ms=${ageOf(now, lastVoipActivityAt)}")
                    // The screenshot-matched Y93s fullscreen view often exposes
                    // ONE generic root with no VoIP class or button metadata.
                    // Check the guarded geometry path BEFORE discarding it.
                    if (tryY93sScreenshotFullScreenTouch(root, nodes, now)) return
                    continue
                }
                if (wechatRoot && nodes.any { isTerminalText(nodeLabel(it)) && isCallScreenNode(it) }) {
                    resetTracking("wechat_call_finished")
                    return
                }

                // Prefer a real, labelled 'Answer' button. When the icon is
                // unlabeled (common in Funtouch banners), open the verified
                // banner first, then let a later scan inspect the full screen.
                val answer = nodes.firstOrNull {
                    it.isEnabled && it.isVisibleToUser &&
                        (isAnswerLabel(nodeLabel(it)) || hasExplicitAnswerResourceId(it)) &&
                        reasonableBounds(it) && hasClickableAncestor(it)
                }
                if (answer != null && wechatRoot) {
                    val kind = RepeatCallSessionPolicy.verifiedOfferKind(
                        voipContext = isVoipContext,
                        hasIncomingBanner = incomingBanner != null,
                        answerIsTopBanner = isTopBannerNode(answer))
                    if (kind != null) {
                        restartOnFreshVisibleAnswer(now, root.windowId, kind, true)
                        // Remember the original Answer window for duplicate
                        // suppression when this call subsequently leaves UI.
                        repeatCallPolicy.noteAnswerOffer(root.windowId, kind)
                    }
                }
                if (answer == null) {
                    fsTrace(now, "no_answer:$rootPackage:${root.windowId}", 1_800L,
                        "NO_ANSWER id=$callSequence source=$source pkg=${packageCategory(rootPackage)} " +
                        "voip=$isVoipContext banner=${incomingBanner != null} " +
                        "nodes=${nodes.size} verified=$incomingSignalVerified")
                    if (incomingBanner != null && tryExpandBanner(incomingBanner, rootPackage, now)) {
                        return
                    }
                    // V0.7.4 could never reach its gesture fallback here:
                    // the image-only fullscreen Answer button is not a node.
                    if (wechatRoot && incomingBanner == null &&
                        tryY93sScreenshotFullScreenTouch(root, nodes, now)) return
                    continue
                }
                val vivoFullScreen = DeviceProfile.isVivoFuntouch && wechatRoot &&
                    isVoipContext && incomingBanner == null && !isTopBannerNode(answer)
                if (vivoFullScreen && DeviceProfile.isY93sAndroid81) {
                    val lock = lockSnapshot()
                    if (!lock.screenInteractive) {
                        appendLog("Y93S_FULLSCREEN_CLICK_SKIPPED id=$callSequence reason=screen_not_interactive keyguard=${lock.keyguardShowing}")
                        continue
                    }
                }
                if (vivoFullScreen) {
                    // A genuine Answer node in a VoIP activity is much stronger
                    // evidence than a generic activity event: retain it while
                    // the Funtouch accessibility tree becomes one inaccessible node.
                    if (DeviceProfile.isY93sAndroid81) {
                        verifyIncomingInvitation(now, "voip_fullscreen_answer_node")
                    }
                    // Y93s can publish its accessibility tree before the button is stable.
                    val immediateLiveNode = DeviceProfile.isY93sAndroid81 &&
                        Y93sFullScreenTapPolicy.shouldClickVerifiedLiveNode(
                            confirmedIncoming = incomingSignalVerified,
                            voipContext = isVoipContext,
                            liveAnswerNode = true,
                            banner = incomingBanner != null)
                    if (fullScreenFirstSeenAt < 0L) {
                        fullScreenFirstSeenAt = now
                        appendLog("FULLSCREEN_UI_DETECTED id=$callSequence settling_ms=$FULLSCREEN_SETTLE_MS root=${safe(rootClass.substringAfterLast('.'))} nodes=${nodes.size}")
                        if (!immediateLiveNode) {
                            scheduleScan()
                            return
                        }
                        // Y93s live Answer nodes can disappear on the next
                        // Funtouch frame. A verified, visible button is safer
                        // than waiting and falling back to a blind coordinate.
                        appendLog("Y93S_LIVE_ANSWER_NODE_PRIORITY id=$callSequence source=$source bounds=${rectSummary(Rect().also { answer.getBoundsInScreen(it) })}")
                    }
                    if (!immediateLiveNode &&
                        VivoFullScreenRetryPolicy.waitForStableUi(fullScreenFirstSeenAt, now, FULLSCREEN_SETTLE_MS)) continue
                    if (fullScreenFallback != null) continue
                }
                if (!tracker.canAttempt(SystemClock.elapsedRealtime())) {
                    fsTrace(now, "cant_click", 1_200L,
                        "CLICK_GATE id=$callSequence source=$source kind=${if (vivoFullScreen) "fullscreen" else "banner"} " +
                        "attempts=${tracker.attemptCount} elapsed_ms=${tracker.elapsedMs(now)}")
                    continue
                }
                tracker.recordAttempt(SystemClock.elapsedRealtime())
                repeatCallPolicy.recordAttempt(SystemClock.elapsedRealtime())
                if (DeviceProfile.isY93sAndroid81) appendLog("CALL_CLICK_ATTEMPT id=$callSequence kind=${if (vivoFullScreen) "fullscreen_accessibility_node" else "banner_or_standard"} attempts=${tracker.attemptCount} age_ms=${tracker.elapsedMs(now)}")
                val answerRect = Rect().also { answer.getBoundsInScreen(it) }
                if (DeviceProfile.isY93sAndroid81) {
                    fsTrace(now, "click_intent:${tracker.attemptCount}", 0L,
                        "CLICK_BEGIN id=$callSequence kind=${if (vivoFullScreen) "fullscreen" else "banner"}" +
                        " rect=${rectSummary(answerRect)} visible=${answer.isVisibleToUser}" +
                        " enabled=${answer.isEnabled} clickable=${answer.isClickable}" +
                        " root_win=${root.windowId} root_nodes=${nodes.size}")
                }
                val clickStartedAt = SystemClock.elapsedRealtime()
                // On a lit Y93s lock screen, the visible Answer child is often
                // non-clickable while its whole-screen ancestor reports ACTION_CLICK
                // accepted. That is NOT a click on the green button. Dispatch a
                // finger-like tap at the CURRENT verified child's centre instead.
                // Other devices, unlocked fullscreen, and banners keep V0.8.3 behavior.
                val lockscreenDirect = vivoFullScreen && DeviceProfile.isY93sAndroid81 &&
                    pairedFullscreen && lockSnapshot().keyguardShowing
                val ok = if (lockscreenDirect) {
                    appendLog("Y93S_LOCKSCREEN_DIRECT_SELECTED id=$callSequence window=${root.windowId} rect=${rectSummary(answerRect)}")
                    dispatchY93sLiveAnswerTouch(answerRect, root.windowId, callSequence)
                } else if (vivoFullScreen) clickAnswerNodeOnly(answer) else clickAnswer(answer)
                if (DeviceProfile.isY93sAndroid81) {
                    appendLog("FS_TRACE CLICK_END id=$callSequence kind=${if (vivoFullScreen) "fullscreen" else "banner"} " +
                        "returned=$ok duration_ms=${SystemClock.elapsedRealtime() - clickStartedAt} confirmed_by_wechat=false")
                    fsTraceWindows(SystemClock.elapsedRealtime(), "after_click")
                }
                appendLog("ANSWER_NODE_FOUND id=$callSequence source=$source root=$rootPackage action=${if (ok) "sent" else "failed"} bounds=${rectSummary(answerRect)} path=${if (vivoFullScreen) "vivo_fullscreen_node" else "banner_or_standard"}")
                if (vivoFullScreen) {
                    // An ACTION_CLICK result is not confirmation of a connected call.
                    // If the UI still offers Answer after a delay, use a true screen tap
                    // on a freshly read, verified Answer node (never a fixed coordinate).
                    scheduleFullScreenFallback(now)
                }
                if (ok) {
                    ServiceRuntimeState.event("已尝试接听，检查接听界面")
                    scheduleScan()
                    return
                }
            } catch (t: Throwable) {
                appendLog("WINDOW_SCAN_FAILED ${safe(t.javaClass.simpleName)}")
            } finally {
                childNodes.forEach { runCatching { it.recycle() } }
                runCatching { root.recycle() }
            }
        }
        if (tracker.hasAttempted && isCallConnectedUiVisible()) {
            // This is a strong UI hint, never a WhatsApp/WeChat API callback.
            // Stop chasing the same Answer control but leave the next call free
            // to create its own tracking session immediately.
            tracker.markAnswerSent()
            ServiceRuntimeState.event("检测到通话中界面（未从微信接口验证）")
            appendLog("CONNECTED_UI_HINT id=$callSequence evidence=duration_and_hangup not_verified_by_wechat_api")
            return
        }
        throttledLog(now, "CALL_PENDING waiting_for_answer_control profile=${DeviceProfile.name}")
    }

    /**
     * Find only a clickable top-of-screen banner containing a STRONG incoming
     * call invitation. Never use a fixed screen coordinate or treat an ordinary
     * notification, contact name or chat text by itself as an incoming call.
     */
    private fun findIncomingBannerTarget(
        nodes: List<AccessibilityNodeInfo>, packageName: String
    ): AccessibilityNodeInfo? {
        if (!DeviceProfile.isVivoFuntouch || (packageName != WECHAT && !DeviceProfile.isSystemOverlay(packageName))) {
            return null
        }
        // For SystemUI, require same-window WeChat branding: do not touch a
        // phone call from the dialler or another app.
        if (DeviceProfile.isSystemOverlay(packageName) &&
            nodes.none { nodeLabel(it).contains("微信") || nodeLabel(it).contains("WeChat", true) }) return null
        val hasInvitation = nodes.any {
            it.isVisibleToUser && BannerCallPolicy.isStrongInvitation(nodeLabel(it))
        }
        if (!hasInvitation) return null
        // Never misinterpret the header of a full-screen VoIP activity as a banner.
        if (nodes.any {
                val id = it.viewIdResourceName.orEmpty()
                val cls = it.className?.toString().orEmpty()
                id.contains("voip", true) && !id.contains("banner", true) ||
                    cls.contains("Voip", true) || cls.contains("VideoActivity", true)
            }) return null
        // Do not open a stale chat-history bubble: require top banner geometry.
        val hints = nodes.filter { it.isVisibleToUser && BannerCallPolicy.isStrongInvitation(nodeLabel(it)) }
        for (hint in hints) {
            if (!isTopBannerNode(hint)) continue
            // Prefer the existing node from our collected tree over cloned
            // parent references. The root/children are recycled by caller.
            var current: AccessibilityNodeInfo? = hint
            for (i in 0 until 5) {
                val node = current ?: break
                if (node.isClickable && node.isEnabled && node.isVisibleToUser && isTopBannerNode(node)) {
                    // node may be a copied parent. Resolve it against the
                    // already-collected tree so the caller owns its lifecycle.
                    val bounds = Rect().also { node.getBoundsInScreen(it) }
                    val match = nodes.firstOrNull { candidate ->
                        val rect = Rect().also { candidate.getBoundsInScreen(it) }
                        rect == bounds && candidate.isClickable && candidate.isEnabled && candidate.isVisibleToUser
                    }
                    if (i > 0) runCatching { node.recycle() }
                    if (match != null) return match
                    break
                }
                val next = runCatching { node.parent }.getOrNull()
                if (i > 0) runCatching { node.recycle() }
                current = next
            }
        }
        return null
    }

    /** Candidate must be in the status/heads-up region, not chat history. */
    private fun isTopBannerNode(node: AccessibilityNodeInfo): Boolean {
        val rect = Rect().also { node.getBoundsInScreen(it) }
        val metrics = resources.displayMetrics
        val height = metrics.heightPixels.coerceAtLeast(1)
        val width = metrics.widthPixels.coerceAtLeast(1)
        return !rect.isEmpty && rect.top >= 0 && rect.top < (height * 0.38f).toInt() &&
            rect.bottom <= (height * 0.47f).toInt() && rect.left >= 0 &&
            rect.right <= width + 4 && rect.width() >= 45 && rect.height() >= 22 &&
            rect.height() <= (height * 0.36f).toInt()
    }

    private fun isTopWindowRoot(root: AccessibilityNodeInfo): Boolean {
        val rect = Rect().also { root.getBoundsInScreen(it) }
        return rect.top <= (resources.displayMetrics.heightPixels * 0.15f).toInt()
    }

    private fun tryExpandBanner(node: AccessibilityNodeInfo, packageName: String, now: Long): Boolean {
        if (bannerExpandAttempts >= 2 ||
            (lastBannerExpandAttemptAt >= 0L && now - lastBannerExpandAttemptAt < 2_700L)) return false
        if (!isTopBannerNode(node) || !node.isClickable || !node.isEnabled || !node.isVisibleToUser) return false
        lastBannerExpandAttemptAt = now
        bannerExpandAttempts++
        val sent = runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
        appendLog("BANNER_EXPAND pkg=${if (packageName == WECHAT) "WECHAT" else "SYSTEM_UI"} result=${if (sent) "sent" else "failed"} attempt=$bannerExpandAttempts")
        if (sent) {
            afterExpandUntil = now + 4_500L
            ServiceRuntimeState.event("已尝试展开微信来电，等待完整界面")
            // Older Y93s can take >1 second to create its VoIP window.
            scheduleScan()
        }
        return sent
    }

    /** Resource-id may distinguish an unlabeled phone icon on some builds. */
    private fun hasExplicitAnswerResourceId(node: AccessibilityNodeInfo): Boolean {
        val id = node.viewIdResourceName.orEmpty().lowercase(Locale.ROOT)
        if (id.isBlank() || listOf("reject", "decline", "hangup", "refuse", "cancel", "end_call").any { it in id }) return false
        return listOf("btn_accept", "btn_answer", "accept_call", "answer_call", "voip_accept", "voip_answer").any { it in id }
    }

    private fun hasClickableAncestor(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable) return true
        var parent = runCatching { node.parent }.getOrNull()
        repeat(3) {
            val current = parent ?: return false
            val allowed = current.isClickable && current.isEnabled
            val next = runCatching { current.parent }.getOrNull()
            runCatching { current.recycle() }
            if (allowed) { next?.recycle(); return true }
            parent = next
        }
        parent?.recycle()
        return false
    }

    /** Only mark a click as apparently handled when a call UI is still open but the answer control vanished. */
    private fun isCallConnectedUiVisible(): Boolean {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return false
        val childNodes = ArrayList<AccessibilityNodeInfo>()
        return try {
            if (root.packageName?.toString() != WECHAT) return false
            collectChildNodes(root, childNodes, 0)
            val nodes = listOf(root) + childNodes
            val hasCallMarker = root.className?.toString().orEmpty().contains("voip", true) ||
                nodes.any { it.viewIdResourceName.orEmpty().contains("voip", true) }
            val stillAnswer = nodes.any { it.isEnabled && it.isVisibleToUser &&
                (isAnswerLabel(nodeLabel(it)) || hasExplicitAnswerResourceId(it)) }
            val stillReject = nodes.any {
                val x = nodeLabel(it)
                x == "拒绝" || x.equals("Decline", true)
            }
            val connectedEvidence = nodes.any {
                val label = nodeLabel(it).trim()
                label.contains("通话中") || label.contains("已接通") ||
                    (CALL_DURATION_PATTERN.matches(label) && it.isVisibleToUser)
            }
            val hasHangup = nodes.any {
                val x = nodeLabel(it)
                x == "挂断" || x == "结束通话" || x.equals("Hang up", true)
            }
            hasCallMarker && !stillAnswer && !stillReject && hasHangup && connectedEvidence
        } finally {
            childNodes.forEach { runCatching { it.recycle() } }
            runCatching { root.recycle() }
        }
    }

    private fun isCallScreenNode(node: AccessibilityNodeInfo): Boolean =
        node.className?.toString().orEmpty().contains("Voip", true) ||
            node.viewIdResourceName.orEmpty().contains("voip", true)

    private fun collectChildNodes(node: AccessibilityNodeInfo, result: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (depth >= MAX_DEPTH || result.size >= MAX_NODES) return
        for (i in 0 until node.childCount) {
            if (result.size >= MAX_NODES) break
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            result.add(child)
            collectChildNodes(child, result, depth + 1)
        }
    }

    /** A fullscreen ACTION_CLICK is handled separately from physical gestures. */
    private fun clickAnswerNodeOnly(node: AccessibilityNodeInfo): Boolean {
        if (node.isEnabled && node.isVisibleToUser && node.isClickable) {
            val clicked = runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            if (DeviceProfile.isY93sAndroid81) appendLog("FS_TRACE CLICK_NODE target=self accepted=$clicked")
            if (clicked) return true
        }
        var parent = runCatching { node.parent }.getOrNull()
        repeat(3) {
            val current = parent ?: return false
            val next = runCatching { current.parent }.getOrNull()
            val sent = current.isClickable && current.isEnabled && current.isVisibleToUser &&
                runCatching { current.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            if (DeviceProfile.isY93sAndroid81) {
                val r = Rect().also { runCatching { current.getBoundsInScreen(it) } }
                appendLog("FS_TRACE CLICK_NODE target=ancestor clickable=${current.isClickable} " +
                    "enabled=${current.isEnabled} visible=${current.isVisibleToUser} " +
                    "rect=${rectSummary(r)} accepted=$sent")
            }
            runCatching { current.recycle() }
            if (sent) { next?.recycle(); return true }
            parent = next
        }
        parent?.recycle()
        return false
    }

    /** Tap only the live, verified Answer control, never its clickable screen-wide ancestor. */
    private fun dispatchY93sLiveAnswerTouch(rect: Rect, windowId: Int, sessionId: Int): Boolean {
        val now = SystemClock.elapsedRealtime()
        val lock = lockSnapshot()
        val point = Point()
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return false
        wm.defaultDisplay.getRealSize(point)
        if (!Y93sLockscreenTouchPolicy.allow(
                y93s = DeviceProfile.isY93sAndroid81,
                keyguard = lock.keyguardShowing,
                interactive = lock.screenInteractive,
                pairedWindow = lastVerifiedPairedFullscreenWindow == windowId,
                pairAgeMs = ageOf(now, lastVerifiedPairedFullscreenAt),
                left = rect.left, top = rect.top, right = rect.right, bottom = rect.bottom,
                screenWidth = point.x, screenHeight = point.y)) {
            appendLog("Y93S_LOCKSCREEN_DIRECT_SKIPPED id=$sessionId reason=guard")
            return false
        }
        val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
        val gesture = GestureDescription.Builder().addStroke(
            GestureDescription.StrokeDescription(path, 0L, 125L)).build()
        return try {
            val queued = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    appendLog("Y93S_LOCKSCREEN_DIRECT_COMPLETED id=$sessionId result=unverified")
                    if (running && callSequence == sessionId) scheduleScan()
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    appendLog("Y93S_LOCKSCREEN_DIRECT_CANCELLED id=$sessionId")
                    if (running && callSequence == sessionId) scheduleScan()
                }
            }, handler)
            appendLog("Y93S_LOCKSCREEN_DIRECT_DISPATCH id=$sessionId queued=$queued window=$windowId target=${rect.centerX()},${rect.centerY()} keyguard=true")
            if (queued) scheduleCallResultChecks(sessionId)
            queued
        } catch (e: Exception) {
            appendLog("Y93S_LOCKSCREEN_DIRECT_ERROR id=$sessionId type=${safe(e.javaClass.simpleName)}")
            false
        }
    }

    private fun cancelFullScreenFallback() {
        fullScreenFallback?.let { handler.removeCallbacks(it) }
        fullScreenFallback = null
        fullScreenFallbackQueuedAt = -1L
    }

    private fun scheduleFullScreenFallback(now: Long) {
        if (!DeviceProfile.isVivoFuntouch || fullScreenFallback != null) return
        fullScreenFallbackQueuedAt = now
        val runnable = object : Runnable {
            override fun run() {
                fullScreenFallback = null
                fullScreenFallbackQueuedAt = -1L
                tryFullScreenGestureFallback(SystemClock.elapsedRealtime())
            }
        }
        fullScreenFallback = runnable
        handler.postDelayed(runnable, FULLSCREEN_GESTURE_RECHECK_MS)
        appendLog("FULLSCREEN_TOUCH_RECHECK_SCHEDULED delay_ms=$FULLSCREEN_GESTURE_RECHECK_MS")
    }

    /** Never touch stale coordinates: query a fresh, visible VoIP Answer node. */
    private fun tryFullScreenGestureFallback(now: Long) {
        fsTrace(now, "fallback_invocation", 0L,
            "FALLBACK_ENTER id=$callSequence running=$running active=${tracker.isActive(now)} " +
            "answer_sent=${tracker.answerSent} attempt=${tracker.attemptCount}")
        if (!running || !DeviceProfile.isVivoFuntouch || !tracker.isActive(now) || tracker.answerSent) return
        if (isCallConnectedUiVisible()) {
            tracker.markAnswerSent()
            appendLog("FULLSCREEN_CONNECTED_UI_CONFIRMED")
            return
        }
        if (!tracker.canAttempt(now)) {
            appendLog("FULLSCREEN_TOUCH_SKIPPED reason=cooldown_or_attempt_limit")
            return
        }
        val roots = ArrayList<AccessibilityNodeInfo>()
        runCatching { rootInActiveWindow?.let { roots.add(it) } }
        runCatching { windows?.forEach { it.root?.let { root -> roots.add(root) } } }
        val visited = HashSet<String>()
        var queued = false
        for (root in roots) {
            val children = ArrayList<AccessibilityNodeInfo>()
            try {
                if (root.packageName?.toString() != WECHAT) continue
                val key = "${root.windowId}|${root.className}"
                if (!visited.add(key)) continue
                collectChildNodes(root, children, 0)
                val nodes = listOf(root) + children
                val isVoipScreen = root.className?.toString().orEmpty().contains("voip", true) ||
                    root.className?.toString().orEmpty().contains("VoiceActivity", true) ||
                    root.className?.toString().orEmpty().contains("VideoActivity", true) ||
                    nodes.any { it.viewIdResourceName.orEmpty().contains("voip", true) } ||
                    CallInvitationClassifier.hasAnswerAndReject(nodes.map(::nodeLabel))
                val isBanner = findIncomingBannerTarget(nodes, WECHAT) != null
                if (!isVoipScreen || isBanner) {
                    fsTrace(now, "fallback_nonvoip:${root.windowId}", 1_300L,
                        "FALLBACK_SKIP id=$callSequence win=${root.windowId} reason=${if (isBanner) "banner" else "not_voip"} nodes=${nodes.size}")
                    continue
                }
                val answer = nodes.firstOrNull {
                    it.isVisibleToUser && it.isEnabled && reasonableBounds(it) &&
                        (isAnswerLabel(nodeLabel(it)) || hasExplicitAnswerResourceId(it)) &&
                        hasClickableAncestor(it) && !isTopBannerNode(it)
                }
                if (answer == null) {
                    fsTrace(now, "fallback_no_answer:${root.windowId}", 1_300L,
                        "FALLBACK_SKIP id=$callSequence win=${root.windowId} reason=no_live_answer nodes=${nodes.size}")
                    continue
                }
                if (!VivoFullScreenRetryPolicy.canDispatchFallback(
                        activeCall = tracker.isActive(now),
                        connected = false,
                        liveVoipWindow = isVoipScreen,
                        liveAnswerControl = true,
                        isBanner = isBanner,
                        attemptAllowed = tracker.canAttempt(now))) continue
                val rect = Rect().also { answer.getBoundsInScreen(it) }
                if (rect.isEmpty) continue
                // This is the *current* verified control's onscreen bounds, not
                // a stored or hard-coded point; never gesture on other overlays.
                val p = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
                tracker.recordAttempt(now)
                repeatCallPolicy.recordAttempt(now)
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(p, 0L, 110L)).build()
                queued = dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        appendLog("FULLSCREEN_TOUCH_COMPLETED result_unverified")
                        scheduleScan()
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        appendLog("FULLSCREEN_TOUCH_CANCELLED")
                        scheduleScan()
                    }
                }, handler)
                appendLog("FULLSCREEN_TOUCH_DISPATCH result=${if (queued) "queued" else "failed"}")
                if (queued) ServiceRuntimeState.event("已重试全屏接听触摸，等待确认")
                break
            } catch (t: Exception) {
                appendLog("FULLSCREEN_TOUCH_ERROR ${safe(t.javaClass.simpleName)}")
            } finally {
                children.forEach { runCatching { it.recycle() } }
                runCatching { root.recycle() }
            }
        }
        if (!queued) appendLog("FULLSCREEN_TOUCH_NOT_SENT no_verified_live_answer")
    }

    /** SystemUI may own the focused status/nav layer even when WeChat is the
     * highest application window. Never infer foreground from a stale WeChat
     * event or from its package existing anywhere in the window list.
     */
    private fun wechatIsTopApplicationWindow(): Boolean {
        var highestLayer = Int.MIN_VALUE
        var highestPackage = ""
        val snapshot = runCatching { windows?.toList().orEmpty() }.getOrDefault(emptyList())
        for (window in snapshot) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { window.root }.getOrNull() ?: continue
            try {
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg.isBlank()) continue
                if (window.layer > highestLayer) {
                    highestLayer = window.layer
                    highestPackage = pkg
                }
            } finally { runCatching { root.recycle() } }
        }
        return highestPackage == WECHAT
    }

    /**
     * The user's Y93s screenshot places the green Answer circle at ~83.5% x,
     * ~82.8% y. Android 8.1 Funtouch can expose the entire full-screen VoIP
     * content as one node, so the ordinary button-based fallback never fires.
     * Do NOT use this path for Xiaomi, banners, a normal chat, or an outgoing
     * call with no separately verified incoming invitation.
     */
    @Suppress("DEPRECATION")
    private fun tryY93sScreenshotFullScreenTouch(
        root: AccessibilityNodeInfo,
        nodes: List<AccessibilityNodeInfo>,
        now: Long
    ): Boolean {
        if (!DeviceProfile.isY93sAndroid81 || !tracker.isActive(now) ||
            y93sScreenshotGestureSent || !running) return false
        fsTrace(now, "screenshot_enter", 1_500L,
            "COORD_ENTER id=$callSequence nodes=${nodes.size} attempts=${tracker.attemptCount} " +
            "verified=$incomingSignalVerified evidence_age_ms=${ageOf(now, incomingSignalVerifiedAt)} " +
            "voip_age_ms=${ageOf(now, lastVoipActivityAt)}")
        val lock = lockSnapshot()
        if (!lock.screenInteractive) {
            logY93sDecision(now, "screen_not_interactive keyguard=${lock.keyguardShowing}")
            return false
        }
        val pref = getSharedPreferences("call_settings", MODE_PRIVATE)
        if (!pref.getBoolean("y93s_fullscreen_touch", true)) return false
        if (!incomingSignalVerified ||
            !Y93sFullScreenTapPolicy.freshEvidence(now, incomingSignalVerifiedAt)) {
            logY93sDecision(now, "unconfirmed_or_stale_incoming_invitation")
            return false
        }
        val recentVoipActivity = lastVoipActivityAt >= 0L && now >= lastVoipActivityAt &&
            now - lastVoipActivityAt <= 30_000L
        if (!recentVoipActivity) {
            logY93sDecision(now, "missing_recent_voip_activity")
            return false
        }
        if (!Y93sIncomingScreenPolicy.safeCoordinateWhileLocked(
                lock.screenInteractive, lock.keyguardShowing,
                ageOf(now, lastVerifiedPairedFullscreenAt))) {
            // If the secure keyguard hides WeChat, a blind coordinate could
            // hit a PIN/emergency control. A live paired call UI is mandatory.
            logY93sDecision(now, "lockscreen_without_recent_paired_ui")
            return false
        }
        // Avoid mistaking an ordinary WeChat activity for full-screen VoIP.
        val sparse = nodes.size <= 2 && nodes.none {
            CallInvitationClassifier.isAnswerLabel(nodeLabel(it)) || hasExplicitAnswerResourceId(it)
        }
        if (!sparse) {
            fsTrace(now, "not_sparse", 1_600L,
                "COORD_SKIP id=$callSequence reason=not_sparse nodes=${nodes.size}")
            y93sSparseFirstSeenAt = -1L
            return false
        }
        // On Android 8.1, SystemUI can be the 'active' accessibility root
        // while WeChat still owns the TOP application window. Permit that
        // narrow overlay case, never another foreground app such as Douyin.
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        val activePkg = try { activeRoot?.packageName?.toString().orEmpty() }
            finally { runCatching { activeRoot?.recycle() } }
        val topWechat = wechatIsTopApplicationWindow()
        val foregroundWeChat = Y93sFullScreenTapPolicy.foregroundAccepted(
            activePackage = activePkg,
            topApplicationIsWeChat = topWechat,
            recentVoipActivity = recentVoipActivity)
        if (!foregroundWeChat) {
            logY93sDecision(now, "wechat_not_top_application active=" +
                when { activePkg == WECHAT -> "wechat"
                       DeviceProfile.isSystemOverlay(activePkg) -> "systemui"
                       activePkg.isBlank() -> "none"
                       else -> "other" } + " top_wechat=$topWechat")
            return false
        }
        val point = Point()
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return false
        wm.defaultDisplay.getRealSize(point)
        if (!Y93sFullScreenTapPolicy.screenShapeAllowed(point.x, point.y)) {
            logY93sDecision(now, "display_shape_or_orientation")
            return false
        }
        if (y93sSparseFirstSeenAt < 0L) {
            y93sSparseFirstSeenAt = now
            appendLog("Y93S_FULL_SCREEN_SPARSE_SEEN nodes=${nodes.size} settle_ms=$Y93S_SPARSE_SETTLE_MS")
            scheduleScan()
            return false
        }
        val stableFor = now - y93sSparseFirstSeenAt
        // No cross-call 65-second cooldown: a newly confirmed invitation can
        // be answered immediately. Duplicate signals in the SAME session remain
        // guarded by y93sScreenshotGestureSent above.
        if (!Y93sFullScreenTapPolicy.shouldTap(
                confirmedIncoming = incomingSignalVerified,
                tracking = tracker.isActive(now),
                wechatForeground = foregroundWeChat,
                sparseWindow = sparse,
                stableMs = stableFor,
                screenWidth = point.x,
                screenHeight = point.y,
                alreadyTapped = y93sScreenshotGestureSent,
                canAttempt = tracker.canAttempt(now))) {
            fsTrace(now, "coordinate_gate", 1_450L,
                "COORD_SKIP id=$callSequence reason=policy_gate stable_ms=$stableFor " +
                "attempt_allowed=${tracker.canAttempt(now)} already_tapped=$y93sScreenshotGestureSent " +
                "foreground=$foregroundWeChat display=${point.x}x${point.y}")
            return false
        }

        // One bounded touch per invitation. No automatic second tap because
        // the same inaccessible surface may remain visible after connection.
        val target = Y93sFullScreenTapPolicy.target(point.x, point.y)
        val path = Path().apply { moveTo(target.first, target.second) }
        val gesture = GestureDescription.Builder().addStroke(
            GestureDescription.StrokeDescription(path, 0L, 120L)
        ).build()
        // Count before dispatching; callbacks can be delayed by the old device.
        tracker.recordAttempt(now)
        repeatCallPolicy.recordAttempt(now)
        y93sScreenshotGestureSent = true
        val touchSessionId = callSequence
        val touchTimeAt = now
        appendLog("Y93S_TOUCH_PRECHECK id=$callSequence keyguard=${lock.keyguardShowing} interactive=${lock.screenInteractive} paired_age_ms=${ageOf(now, lastVerifiedPairedFullscreenAt)} paired_window=$lastVerifiedPairedFullscreenWindow target_px=${target.first.toInt()},${target.second.toInt()} display=${point.x}x${point.y} stable_ms=$stableFor evidence_age_ms=${now - incomingSignalVerifiedAt} voip_age_ms=${now - lastVoipActivityAt} active=${packageCategory(activePkg)} top_application=${if (topWechat) "WECHAT" else topApplicationCategory()} attempts=${tracker.attemptCount} root_nodes=${nodes.size}")
        snapshotDiagnostics(now, "before_touch")
        return try {
            val queued = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    appendLog("Y93S_SCREENSHOT_TOUCH_COMPLETED id=$touchSessionId callback=completed result=unverified elapsed_ms=${SystemClock.elapsedRealtime() - touchTimeAt}")
                    if (running && touchSessionId == callSequence) {
                        ServiceRuntimeState.event("全屏触摸已执行，未确认接通")
                    } else appendLog("STALE_TOUCH_CALLBACK_IGNORED id=$touchSessionId current_id=$callSequence")
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    appendLog("Y93S_SCREENSHOT_TOUCH_CANCELLED id=$touchSessionId callback=cancelled elapsed_ms=${SystemClock.elapsedRealtime() - touchTimeAt}")
                    // Cancellation is NOT a click, but cannot safely cause
                    // another fixed-coordinate touch: the phone may now be
                    // displaying a different WeChat activity. Retry only if
                    // a fresh, real fullscreen Answer accessibility node exists.
                    handler.postDelayed({
                        val retryNow = SystemClock.elapsedRealtime()
                        if (!running || touchSessionId != callSequence || !tracker.isActive(retryNow)) {
                            appendLog("Y93S_CANCEL_RECOVERY_SKIPPED id=$touchSessionId reason=call_changed_or_expired")
                        } else {
                            appendLog("Y93S_CANCEL_RECOVERY_CHECK id=$touchSessionId strategy=fresh_verified_node_only")
                            tryFullScreenGestureFallback(retryNow)
                        }
                    }, 2_100L)
                }
            }, handler)
            fsTraceWindows(SystemClock.elapsedRealtime(), "after_coord_dispatch")
            appendLog("Y93S_SCREENSHOT_TOUCH_DISPATCH id=$touchSessionId queued=$queued x_pct=83.5 y_pct=82.8 px=${target.first.toInt()},${target.second.toInt()} source=verified_fullscreen")
            if (!queued) {
                // No gesture was queued: let the scanner seek a new verified
                // live control rather than permanently locking out this call.
                y93sScreenshotGestureSent = false
                appendLog("Y93S_SCREENSHOT_TOUCH_NOT_QUEUED")
            } else {
                // Log the post-touch UI even if old Funtouch never invokes the callback.
                scheduleCallResultChecks(touchSessionId)
            }
            queued
        } catch (t: Exception) {
            y93sScreenshotGestureSent = false
            appendLog("Y93S_SCREENSHOT_TOUCH_ERROR ${safe(t.javaClass.simpleName)}")
            false
        }
    }

    private fun isVoipActivityClass(className: String): Boolean =
        className.contains("voip", true) || className.contains("VideoActivity", true) ||
            className.contains("VoiceActivity", true)

    private fun isNormalWeChatActivityClass(className: String): Boolean =
        listOf("LauncherUI", "ChattingUI", "SnsTimeLineUI", "MainUI").any {
            className.contains(it, true)
        }

    private fun isY93sPostCallTransitionClass(className: String): Boolean =
        className.endsWith(".AppAttachNewDownloadUI") ||
            className == "AppAttachNewDownloadUI"

    private fun packageCategory(pkg: String): String = when {
        pkg == WECHAT -> "WECHAT"
        DeviceProfile.isSystemOverlay(pkg) -> "SYSTEM_UI"
        pkg.isBlank() -> "UNKNOWN"
        else -> "OTHER_APP"
    }

    /** The real uppermost TYPE_APPLICATION, excluding status bar/nav overlays. */
    private fun topApplicationCategory(): String {
        var highestLayer = Int.MIN_VALUE
        var highest = "UNKNOWN"
        for (win in runCatching { windows?.toList().orEmpty() }.getOrDefault(emptyList())) {
            if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val rt = runCatching { win.root }.getOrNull() ?: continue
            try {
                if (win.layer > highestLayer) {
                    val category = packageCategory(rt.packageName?.toString().orEmpty())
                    if (category != "UNKNOWN") {
                        highestLayer = win.layer
                        highest = category
                    }
                }
            } finally { runCatching { rt.recycle() } }
        }
        return highest
    }

    private fun rectSummary(r: Rect): String =
        "${r.left},${r.top},${r.right},${r.bottom}"

    /** No raw text, notification titles, contacts, screenshots or chat contents. */
    private fun snapshotDiagnostics(now: Long, phase: String) {
        if (!DeviceProfile.isY93sAndroid81) return
        lastDetailedDiagnosticsAt = now
        val act = runCatching { rootInActiveWindow }.getOrNull()
        val activeCategory = try { packageCategory(act?.packageName?.toString().orEmpty()) }
            finally { runCatching { act?.recycle() } }
        val windowBrief = ArrayList<String>()
        val all = runCatching { windows?.toList().orEmpty() }.getOrDefault(emptyList())
        for (win in all.take(9)) {
            val rt = runCatching { win.root }.getOrNull()
            val category = try { packageCategory(rt?.packageName?.toString().orEmpty()) }
                finally { runCatching { rt?.recycle() } }
            // Roots can be null while rendering; that matters for the bug.
            windowBrief.add("${category}:${win.type}:${win.layer}:${if (rt == null) "null" else "ok"}")
        }
        val lock = lockSnapshot()
        appendLog("DIAG_SNAPSHOT id=$callSequence phase=$phase keyguard=${lock.keyguardShowing} device_locked=${lock.deviceLocked} screen_interactive=${lock.screenInteractive} t_ms=${tracker.elapsedMs(now)} active=$activeCategory top_app=${topApplicationCategory()} windows=${all.size} window_types=${windowBrief.joinToString(";")} attempt=${tracker.attemptCount} gesture_sent=$y93sScreenshotGestureSent incoming_verified=$incomingSignalVerified incoming_age_ms=${if (incomingSignalVerifiedAt >= 0) now - incomingSignalVerifiedAt else -1} voip_age_ms=${if (lastVoipActivityAt >= 0) now - lastVoipActivityAt else -1} departed=${repeatCallPolicy.departureSource}")
    }

    /** Check screen evolution after one gesture, without blindly tapping again. */
    private fun scheduleCallResultChecks(sessionId: Int) {
        for (delay in listOf(1_500L, 4_500L, 9_000L)) {
            handler.postDelayed({
                if (!running || sessionId != callSequence) return@postDelayed
                val now = SystemClock.elapsedRealtime()
                val connectedUi = runCatching { isCallConnectedUiVisible() }.getOrDefault(false)
                appendLog("POST_TOUCH_CHECK id=$sessionId after_ms=$delay connected_ui_hint=$connectedUi still_tracking=${tracker.isActive(now)} result=not_verifiable_from_accessibility")
                snapshotDiagnostics(now, "post_touch_${delay}ms")
                fsTraceWindows(now, "post_touch_${delay}ms")
            }, delay)
        }
    }

    private fun logY93sDecision(now: Long, reason: String) {
        if (lastY93sTraceAt < 0L || now - lastY93sTraceAt >= 6_000L) {
            appendLog("Y93S_FULL_SCREEN_SKIPPED id=$callSequence reason=$reason elapsed_ms=${tracker.elapsedMs(now)} attempt_count=${tracker.attemptCount} confirmed=$incomingSignalVerified")
            lastY93sTraceAt = now
        }
    }

    private fun clickAnswer(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        var parent = runCatching { node.parent }.getOrNull()
        for (i in 0 until 3) {
            val current = parent ?: break
            val next = runCatching { current.parent }.getOrNull()
            val clicked = current.isClickable && current.isEnabled && current.isVisibleToUser &&
                current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            runCatching { current.recycle() }
            if (clicked) { next?.recycle(); return true }
            parent = next
        }
        parent?.recycle()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && reasonableBounds(node)) {
            val rect = Rect().also { node.getBoundsInScreen(it) }
            val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
            return dispatchGesture(
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 65L)).build(),
                null,
                null
            )
        }
        return false
    }

    private fun reasonableBounds(node: AccessibilityNodeInfo): Boolean {
        val r = Rect().also { node.getBoundsInScreen(it) }
        if (r.isEmpty || r.width() < 8 || r.height() < 8) return false
        val metrics = resources.displayMetrics
        return r.left >= 0 && r.top >= 0 && r.right <= metrics.widthPixels + 4 &&
            r.bottom <= metrics.heightPixels + 4 &&
            r.width().toLong() * r.height().toLong() <= metrics.widthPixels.toLong() * metrics.heightPixels / 5
    }

    private fun nodeLabel(node: AccessibilityNodeInfo): String = listOfNotNull(
        node.text?.toString(), node.contentDescription?.toString()
    ).joinToString(" ").trim()

    private fun isAnswerLabel(label: String): Boolean = CallInvitationClassifier.isAnswerLabel(label)

    private fun readEventText(event: AccessibilityEvent): String = buildString {
        event.text?.forEach { append(it?.toString().orEmpty()).append(' ') }
        event.contentDescription?.let { append(it) }
    }

    private fun isIncomingInvitation(value: String): Boolean =
        CallInvitationClassifier.isIncomingInvitation(value)

    private fun isTerminalText(value: String): Boolean = TERMINALS.any { value.lowercase(Locale.ROOT).contains(it) }

    /** Keep diagnostic tags on one line without exposing raw notification content. */
    private fun safe(value: String): String = value.replace(Regex("[\\r\\n\\t]"), " ").take(96)

    private fun throttledLog(now: Long, message: String) {
        if (now - lastProgressLogAt > 4_000L) {
            appendLog(message)
            lastProgressLogAt = now
        }
    }

    private fun appendLog(message: String) {
        // Avoid writing contact names, message bodies or notification contents to disk.
        val line = "${SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date())} $message\n"
        Log.i(TAG, message)
        synchronized(LOG_LOCK) {
            runCatching {
                val file = File(filesDir, LOG_FILE)
                if (file.exists() && file.length() > 1024 * 1024) {
                    file.writeText("[LOG ROTATED: last 1200 lines preserved]\n" + file.readLines().takeLast(1200).joinToString("\n") + "\n")
                }
                openFileOutput(LOG_FILE, MODE_APPEND).bufferedWriter().use { it.write(line) }
            }
        }
    }

    override fun onInterrupt() { ServiceRuntimeState.event("无障碍服务中断"); appendLog("SERVICE_INTERRUPTED") }
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        CallSignalBridge.detach(this)
        running = false
        ServiceRuntimeState.disconnected(serviceMode)
        handler.removeCallbacks(idleProbeRunnable)
        handler.removeCallbacks(passiveProbeRunnable)
        passiveProbeScheduled = false
        deferredDiscovery?.let { handler.removeCallbacks(it) }
        deferredDiscovery = null
        resetTracking("service_unbound")
        appendLog("SERVICE_UNBOUND")
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        CallSignalBridge.detach(this)
        running = false
        ServiceRuntimeState.disconnected(serviceMode)
        handler.removeCallbacks(idleProbeRunnable)
        handler.removeCallbacks(passiveProbeRunnable)
        passiveProbeScheduled = false
        deferredDiscovery?.let { handler.removeCallbacks(it) }
        deferredDiscovery = null
        resetTracking("service_destroyed")
        super.onDestroy()
    }

    companion object {
        const val LOG_FILE = "call_debug_v083.log"
        private const val TAG = "FamilyAutoAnswerV084"
        private const val FULLSCREEN_SETTLE_MS = 650L
        private const val FULLSCREEN_GESTURE_RECHECK_MS = 1_850L
        private const val Y93S_SPARSE_SETTLE_MS = 1_100L
        private val CALL_DURATION_PATTERN = Regex("^(?:[0-9]{1,2}:)?[0-9]{2}:[0-9]{2}$")
        private const val WECHAT = "com.tencent.mm"
        private const val SCAN_PERIOD_MS = 650L
        private const val PASSIVE_PROBE_MS = 1_500L
        private const val IDLE_PROBE_MS = 3_000L
        private const val PASSIVE_PROBE_WINDOW_MS = 75_000L
        private const val MAX_NODES = 140
        private const val MAX_DEPTH = 16
        private val POSITIVE = setOf("接听", "接听电话", "接听通话", "接听视频", "接听语音", "接听视频通话", "接听语音通话", "answer", "answercall", "acceptcall")
        private val NEGATIVE = listOf("拒绝", "挂断", "取消", "结束", "decline", "reject", "hangup", "endcall", "接听失败")
        private val TERMINALS = listOf("通话结束", "已拒绝通话", "已结束通话", "callended", "已接听")
        private val LOG_LOCK = Any()
    }
}
