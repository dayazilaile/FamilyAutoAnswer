package com.google.android.accessibility.selecttospeak

import com.familyautoanswer.app.WeChatCallAccessibilityService

/**
 * Experimental alternate service component name, based on the compatibility
 * experiment present in ven-coder/assists. It uses the same diagnostic logic.
 * This does not guarantee that MIUI/WeChat will expose a different node tree.
 */
class SelectToSpeakService : WeChatCallAccessibilityService() {
    override val serviceMode: String = "SELECT_TO_SPEAK_COMPAT"
}
