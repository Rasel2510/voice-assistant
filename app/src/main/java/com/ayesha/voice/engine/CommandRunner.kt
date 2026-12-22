package com.ayesha.voice.engine

import android.content.Context
import android.view.KeyEvent

/**
 * Takes a matched [Command] and runs it. Returns a spoken feedback string.
 */
object CommandRunner {

    fun run(context: Context, command: Command, match: MatchResult): String = when (command) {
        // Apps
        Command.OPEN_APP -> Actions.openApp(context, match.groups["name"]!!.value)

        // Calls
        Command.CALL -> Actions.call(context, match.groups["name"]!!.value)

        // Flashlight
        Command.FLASHLIGHT_ON -> Actions.flashlight(context, on = true)
        Command.FLASHLIGHT_OFF -> Actions.flashlight(context, on = false)

        // Media
        Command.MEDIA_PLAY -> Actions.mediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)
        Command.MEDIA_PAUSE -> Actions.mediaKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
        Command.MEDIA_NEXT -> Actions.mediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
        Command.MEDIA_PREVIOUS -> Actions.mediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)

        // Volume
        Command.VOLUME_UP -> Actions.volumeUp(context)
        Command.VOLUME_DOWN -> Actions.volumeDown(context)
        Command.VOLUME_MUTE -> Actions.mute(context)

        // Brightness
        Command.BRIGHTNESS_UP -> Actions.brightnessUp(context)
        Command.BRIGHTNESS_DOWN -> Actions.brightnessDown(context)

        // Timer & alarm
        Command.SET_TIMER -> {
            val num = match.groups["number"]!!.value.toInt()
            // Grab the unit word after the number
            val unit = match.value.substringAfterLast(match.groups["number"]!!.value).trim().lowercase()
            Actions.setTimer(context, num, unit)
        }
        Command.SET_ALARM -> Actions.setAlarm(context, match.groups["query"]!!.value)

        // Info
        Command.WHAT_TIME -> Actions.currentTime()
        Command.BATTERY -> Actions.battery(context)

        // Settings
        Command.WIFI_ON, Command.WIFI_OFF -> Actions.openWifiSettings(context)
        Command.BLUETOOTH_ON, Command.BLUETOOTH_OFF -> Actions.openBluetoothSettings(context)

        // Global actions (accessibility service)
        Command.SCREENSHOT -> {
            if (VoiceAccessibilityService.isEnabled) {
                VoiceAccessibilityService.screenshot()
                "Taking a screenshot"
            } else {
                "Enable the Vox accessibility service in Settings to take screenshots"
            }
        }
        Command.GO_HOME -> {
            VoiceAccessibilityService.goHome()
            "Going home"
        }
        Command.GO_BACK -> {
            VoiceAccessibilityService.goBack()
            "Going back"
        }
        Command.RECENT_APPS -> {
            VoiceAccessibilityService.recents()
            "Showing recent apps"
        }

        // Read notifications — needs notification listener, for later
        Command.READ_NOTIFICATIONS -> "Reading notifications isn't available yet"

        // Help
        Command.HELP -> Actions.helpText()
    }
}
