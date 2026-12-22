package com.ayesha.voice.engine

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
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
        fun clearNotifications() { instance?.performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) }
        fun lockScreen() { instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }
        fun quickSettings() { instance?.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) }
        fun notificationPanel() { instance?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) }
        fun splitScreen() { instance?.performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN) }
        fun powerDialog() { instance?.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG) }

        fun scrollDown() { instance?.swipe(540f, 1500f, 540f, 500f) }
        fun scrollUp() { instance?.swipe(540f, 500f, 540f, 1500f) }

        private fun VoiceAccessibilityService.swipe(x1: Float, y1: Float, x2: Float, y2: Float) {
            val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
            val stroke = GestureDescription.StrokeDescription(path, 0, 300)
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
    }
}
