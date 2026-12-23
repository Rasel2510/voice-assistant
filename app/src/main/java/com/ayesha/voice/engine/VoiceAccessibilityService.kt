package com.ayesha.voice.engine

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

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

        fun clickButton(label: String): Boolean {
            val svc = instance ?: return false
            val root = svc.rootInActiveWindow ?: return false
            val target = findNodeByText(root, label.lowercase())
            if (target != null) {
                val clickable = findClickableParent(target) ?: target
                if (clickable.isClickable) {
                    clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    return true
                }
                val bounds = Rect()
                clickable.getBoundsInScreen(bounds)
                svc.tap(bounds.centerX().toFloat(), bounds.centerY().toFloat())
                return true
            }
            return false
        }

        fun tapAt(x: Float, y: Float) { instance?.tap(x, y) }

        fun readScreen(): List<String> {
            val svc = instance ?: return emptyList()
            val root = svc.rootInActiveWindow ?: return emptyList()
            val texts = mutableListOf<String>()
            collectTexts(root, texts)
            return texts
        }

        private fun findNodeByText(node: AccessibilityNodeInfo, lower: String): AccessibilityNodeInfo? {
            val text = node.text?.toString()?.lowercase()
            val desc = node.contentDescription?.toString()?.lowercase()
            if (text != null && text.contains(lower)) return node
            if (desc != null && desc.contains(lower)) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val found = findNodeByText(child, lower)
                if (found != null) return found
            }
            return null
        }

        private fun findClickableParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            var current = node
            while (true) {
                if (current.isClickable) return current
                current = current.parent ?: return null
            }
        }

        private fun collectTexts(node: AccessibilityNodeInfo, out: MutableList<String>) {
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                collectTexts(child, out)
            }
        }

        private fun VoiceAccessibilityService.tap(x: Float, y: Float) {
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0, 50)
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }

        private fun VoiceAccessibilityService.swipe(x1: Float, y1: Float, x2: Float, y2: Float) {
            val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
            val stroke = GestureDescription.StrokeDescription(path, 0, 300)
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        }
    }
}
