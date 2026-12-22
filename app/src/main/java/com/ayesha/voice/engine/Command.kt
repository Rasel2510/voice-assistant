package com.ayesha.voice.engine

/**
 * Every action the assistant can do. The [pattern] is a regex matched against the spoken text
 * (case-insensitive). Named groups pull out arguments:
 *   - `name` → a contact or app name
 *   - `number` → a number (minutes, percent…)
 *   - `query` → free text (search, say…)
 */
enum class Command(val pattern: Regex, val description: String) {

    // ── Apps ──
    OPEN_APP(
        Regex("(?:open|launch|start|go to)\\s+(?<name>.+)", RegexOption.IGNORE_CASE),
        "Open an app",
    ),

    // ── Calls & contacts ──
    CALL(
        Regex("(?:call|dial|ring|phone)\\s+(?<name>.+)", RegexOption.IGNORE_CASE),
        "Call a contact",
    ),

    // ── Flashlight ──
    FLASHLIGHT_ON(
        Regex("(?:flashlight|torch|flash)\\s*(?:on|enable)", RegexOption.IGNORE_CASE),
        "Turn the flashlight on",
    ),
    FLASHLIGHT_OFF(
        Regex("(?:flashlight|torch|flash)\\s*(?:off|disable)", RegexOption.IGNORE_CASE),
        "Turn the flashlight off",
    ),

    // ── Media ──
    MEDIA_PLAY(
        Regex("(?:play|resume)\\s*(?:music|song|media)?", RegexOption.IGNORE_CASE),
        "Play / resume media",
    ),
    MEDIA_PAUSE(
        Regex("(?:pause|stop)\\s*(?:music|song|media)?", RegexOption.IGNORE_CASE),
        "Pause media",
    ),
    MEDIA_NEXT(
        Regex("(?:next|skip)\\s*(?:track|song)?", RegexOption.IGNORE_CASE),
        "Next track",
    ),
    MEDIA_PREVIOUS(
        Regex("(?:previous|prev|back)\\s*(?:track|song)?", RegexOption.IGNORE_CASE),
        "Previous track",
    ),

    // ── Volume ──
    VOLUME_UP(
        Regex("volume\\s*up|louder|increase\\s*volume", RegexOption.IGNORE_CASE),
        "Volume up",
    ),
    VOLUME_DOWN(
        Regex("volume\\s*down|quieter|decrease\\s*volume|lower\\s*volume", RegexOption.IGNORE_CASE),
        "Volume down",
    ),
    VOLUME_MUTE(
        Regex("(?:mute|silent|silence)", RegexOption.IGNORE_CASE),
        "Mute",
    ),

    // ── Brightness ──
    BRIGHTNESS_UP(
        Regex("brightness\\s*up|brighter|increase\\s*brightness", RegexOption.IGNORE_CASE),
        "Brightness up",
    ),
    BRIGHTNESS_DOWN(
        Regex("brightness\\s*down|dimmer|dim|decrease\\s*brightness", RegexOption.IGNORE_CASE),
        "Brightness down",
    ),

    // ── Timer & alarm ──
    SET_TIMER(
        Regex("(?:set\\s*)?timer\\s*(?:for\\s*)?(?<number>\\d+)\\s*(?:minutes?|mins?|seconds?|secs?|hours?|hrs?)", RegexOption.IGNORE_CASE),
        "Set a timer",
    ),
    SET_ALARM(
        Regex("(?:set\\s*)?alarm\\s*(?:for\\s*)?(?<query>.+)", RegexOption.IGNORE_CASE),
        "Set an alarm",
    ),

    // ── Info ──
    WHAT_TIME(
        Regex("what(?:'s|\\s+is)?\\s+(?:the\\s+)?time", RegexOption.IGNORE_CASE),
        "Tell the time",
    ),
    BATTERY(
        Regex("(?:what(?:'s|\\s+is)?\\s+(?:the\\s+)?)?battery\\s*(?:level|status|percent)?", RegexOption.IGNORE_CASE),
        "Battery level",
    ),

    // ── Toggles ──
    WIFI_ON(
        Regex("(?:wifi|wi-fi|wi fi)\\s*(?:on|enable)", RegexOption.IGNORE_CASE),
        "Open Wi-Fi settings to enable",
    ),
    WIFI_OFF(
        Regex("(?:wifi|wi-fi|wi fi)\\s*(?:off|disable)", RegexOption.IGNORE_CASE),
        "Open Wi-Fi settings to disable",
    ),
    BLUETOOTH_ON(
        Regex("bluetooth\\s*(?:on|enable)", RegexOption.IGNORE_CASE),
        "Open Bluetooth settings to enable",
    ),
    BLUETOOTH_OFF(
        Regex("bluetooth\\s*(?:off|disable)", RegexOption.IGNORE_CASE),
        "Open Bluetooth settings to disable",
    ),

    // ── Screenshot ──
    SCREENSHOT(
        Regex("(?:take\\s*(?:a\\s*)?)?screenshot|screen\\s*shot|screen\\s*capture", RegexOption.IGNORE_CASE),
        "Take a screenshot",
    ),

    // ── Navigation ──
    GO_HOME(
        Regex("(?:go\\s*)?home|home\\s*screen", RegexOption.IGNORE_CASE),
        "Go to the home screen",
    ),
    GO_BACK(
        Regex("(?:go\\s*)?back", RegexOption.IGNORE_CASE),
        "Go back",
    ),
    RECENT_APPS(
        Regex("(?:recent|recents|recent\\s*apps|app\\s*switcher|switch\\s*apps)", RegexOption.IGNORE_CASE),
        "Show recent apps",
    ),

    // ── Read notifications ──
    READ_NOTIFICATIONS(
        Regex("(?:read|show|what are)\\s*(?:my\\s*)?notifications?", RegexOption.IGNORE_CASE),
        "Read notifications",
    ),

    // ── Help ──
    HELP(
        Regex("(?:help|what\\s*can\\s*you\\s*do|commands?|list\\s*commands?)", RegexOption.IGNORE_CASE),
        "List available commands",
    ),
    ;

    companion object {
        /** Find the best matching command for the spoken text, or null. */
        fun parse(text: String): Pair<Command, MatchResult>? {
            val trimmed = text.trim()
            for (cmd in entries) {
                val match = cmd.pattern.find(trimmed)
                if (match != null) return cmd to match
            }
            return null
        }
    }
}
