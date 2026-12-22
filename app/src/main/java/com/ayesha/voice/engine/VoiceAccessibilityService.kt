package com.ayesha.voice.engine

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * An accessibility service that lets Vox perform global actions: go home, go back, take
 * screenshots and show recent apps. It does nothing on its own and must be enabled by the user.
 */
class VoiceAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: VoiceAccessibilityService? = null
            private set

        val isEnabled: Boolean get() = instance != null

        fun goHome() { instance?.performGlobalAction(GLOBAL_ACTION_HOME) }
        fun goBack() { instance?.performGlobalAction(GLOBAL_ACTION_BACK) }
        fun recents() { instance?.performGlobalAction(GLOBAL_ACTION_RECENTS) }
        fun screenshot() { instance?.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) }
    }
}
