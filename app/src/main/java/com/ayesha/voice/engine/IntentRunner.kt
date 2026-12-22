package com.ayesha.voice.engine

import android.content.Context
import android.view.KeyEvent

/**
 * Takes an [IntentEngine.Result] and runs the matching action. Returns a spoken response.
 */
object IntentRunner {

    fun run(context: Context, result: IntentEngine.Result): String {
        if (result.intent == IntentEngine.Intent.UNKNOWN || result.confidence < 0.4f) {
            return "I didn't catch that. Say \"help\" to see what I can do."
        }

        return when (result.intent) {
            // Apps
            IntentEngine.Intent.OPEN_APP -> {
                val name = result.args["name"] ?: return "Which app should I open?"
                Actions.openApp(context, name)
            }

            // Calls
            IntentEngine.Intent.CALL -> {
                val name = result.args["name"] ?: return "Who should I call?"
                Actions.call(context, name)
            }

            // Flashlight
            IntentEngine.Intent.FLASHLIGHT_ON -> Actions.flashlight(context, on = true)
            IntentEngine.Intent.FLASHLIGHT_OFF -> Actions.flashlight(context, on = false)

            // Media
            IntentEngine.Intent.MEDIA_PLAY -> Actions.mediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)
            IntentEngine.Intent.MEDIA_PAUSE -> Actions.mediaKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
            IntentEngine.Intent.MEDIA_NEXT -> Actions.mediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            IntentEngine.Intent.MEDIA_PREVIOUS -> Actions.mediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)

            // Volume
            IntentEngine.Intent.VOLUME_UP -> Actions.volumeUp(context)
            IntentEngine.Intent.VOLUME_DOWN -> Actions.volumeDown(context)
            IntentEngine.Intent.VOLUME_MUTE -> Actions.mute(context)

            // Brightness
            IntentEngine.Intent.BRIGHTNESS_UP -> Actions.brightnessUp(context)
            IntentEngine.Intent.BRIGHTNESS_DOWN -> Actions.brightnessDown(context)

            // Timer
            IntentEngine.Intent.SET_TIMER -> {
                val num = result.args["number"]?.toIntOrNull() ?: return "How long? Say \"timer 5 minutes\""
                val unit = result.args["unit"] ?: "minutes"
                Actions.setTimer(context, num, unit)
            }

            // Alarm
            IntentEngine.Intent.SET_ALARM -> {
                val time = result.args["time"] ?: return "What time? Say \"alarm 7:30 AM\""
                Actions.setAlarm(context, time)
            }

            // Info
            IntentEngine.Intent.WHAT_TIME -> Actions.currentTime()
            IntentEngine.Intent.BATTERY -> Actions.battery(context)

            // Settings
            IntentEngine.Intent.WIFI_SETTINGS -> Actions.openWifiSettings(context)
            IntentEngine.Intent.BLUETOOTH_SETTINGS -> Actions.openBluetoothSettings(context)

            // Global actions
            IntentEngine.Intent.SCREENSHOT -> {
                if (VoiceAccessibilityService.isEnabled) {
                    VoiceAccessibilityService.screenshot()
                    "Taking a screenshot"
                } else {
                    "Enable the Vox accessibility service first"
                }
            }
            IntentEngine.Intent.GO_HOME -> { VoiceAccessibilityService.goHome(); "Going home" }
            IntentEngine.Intent.GO_BACK -> { VoiceAccessibilityService.goBack(); "Going back" }
            IntentEngine.Intent.RECENT_APPS -> { VoiceAccessibilityService.recents(); "Showing recent apps" }

            // Settings changes
            IntentEngine.Intent.SCREEN_TIMEOUT -> {
                val num = result.args["number"]?.toIntOrNull() ?: return "How long? Say \"screen timeout 1 minute\""
                val unit = result.args["unit"] ?: "minutes"
                Actions.setScreenTimeout(context, num, unit)
            }
            IntentEngine.Intent.OPEN_SETTINGS -> {
                val name = result.args["name"] ?: ""
                Actions.openSettings(context, name)
            }

            // Messaging
            IntentEngine.Intent.SEND_SMS -> {
                val query = result.args["query"] ?: return "Who should I message, and what?"
                Actions.sendSms(context, query)
            }
            IntentEngine.Intent.SEND_WHATSAPP -> {
                val query = result.args["query"] ?: return "Who should I WhatsApp, and what?"
                Actions.sendWhatsApp(context, query)
            }

            // Notifications
            IntentEngine.Intent.READ_NOTIFICATIONS -> "Reading notifications isn't available yet"

            // Help
            IntentEngine.Intent.HELP -> IntentEngine.helpText()

            // Fallback
            IntentEngine.Intent.UNKNOWN -> "I didn't catch that"
        }
    }
}
