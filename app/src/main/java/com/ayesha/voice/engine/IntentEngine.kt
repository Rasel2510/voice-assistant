package com.ayesha.voice.engine

import kotlin.math.max

/**
 * A lightweight on-device NLU engine. No neural network, but smart enough to understand natural
 * speech: "can you please turn on the flashlight", "I want to call mom", "what time is it now".
 *
 * How it works:
 * 1. Strip filler words (please, can you, I want to, could you…)
 * 2. Normalize synonyms (torch → flashlight, ring → call, louder → volume up…)
 * 3. Score every intent by how many of its keywords appear, weighted by importance
 * 4. Pick the highest-scoring intent above a confidence threshold
 * 5. Extract arguments (app name, contact name, number, time…)
 */
object IntentEngine {

    data class Result(
        val intent: Intent,
        val confidence: Float,
        val args: Map<String, String>,
    )

    enum class Intent {
        OPEN_APP, CALL,
        FLASHLIGHT_ON, FLASHLIGHT_OFF,
        MEDIA_PLAY, MEDIA_PAUSE, MEDIA_NEXT, MEDIA_PREVIOUS,
        VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE,
        BRIGHTNESS_UP, BRIGHTNESS_DOWN,
        SET_TIMER, SET_ALARM,
        WHAT_TIME, BATTERY,
        WIFI_SETTINGS, BLUETOOTH_SETTINGS,
        SEND_SMS, SEND_WHATSAPP,
        SCREEN_TIMEOUT, OPEN_SETTINGS,
        SCREENSHOT, GO_HOME, GO_BACK, RECENT_APPS,
        READ_NOTIFICATIONS, HELP,
        UNKNOWN,
    }

    // ── Filler words to strip before scoring ─────────────────────────────────

    private val FILLERS = setOf(
        "please", "can", "you", "could", "would", "will", "hey", "hi", "hello",
        "ok", "okay", "so", "just", "also", "now", "right", "actually",
        "i", "want", "to", "need", "like", "me", "my", "the", "a", "an",
        "do", "does", "it", "is", "are", "was", "that", "this", "for", "of",
        "let", "make", "get", "give", "tell", "show", "put", "go", "and",
        "um", "uh", "hmm", "well", "sir", "buddy", "bro", "man", "dude",
    )

    // ── Synonym map: spoken word → canonical form ────────────────────────────

    private val SYNONYMS = mapOf(
        "torch" to "flashlight", "flash" to "flashlight", "light" to "flashlight",
        "ring" to "call", "dial" to "call", "phone" to "call",
        "launch" to "open", "start" to "open", "run" to "open",
        "louder" to "volumeup", "raise" to "volumeup", "increase" to "up",
        "quieter" to "volumedown", "lower" to "volumedown", "decrease" to "down",
        "silent" to "mute", "silence" to "mute", "shut" to "mute",
        "brighter" to "brightnessup", "dimmer" to "brightnessdown", "dim" to "brightnessdown",
        "resume" to "play", "unpause" to "play", "continue" to "play",
        "stop" to "pause", "halt" to "pause",
        "skip" to "next", "forward" to "next",
        "prev" to "previous", "back" to "previous", "rewind" to "previous",
        "snap" to "screenshot", "capture" to "screenshot",
        "recents" to "recent", "switcher" to "recent",
        "wi-fi" to "wifi", "wi" to "wifi",
        "mins" to "minutes", "min" to "minutes", "sec" to "seconds", "secs" to "seconds",
        "hrs" to "hours", "hr" to "hours", "hour" to "hours",
        "what's" to "what", "whats" to "what",
        "commands" to "help",
    )

    // ── Intent definitions: keywords with weights ────────────────────────────
    // Higher weight = more important for that intent. Sum of matched weights / total = confidence.

    private data class IntentDef(
        val intent: Intent,
        val keywords: Map<String, Float>,        // keyword → weight
        val requiresArg: String? = null,          // "name", "number", "query", "time"
        val antiKeywords: Set<String> = emptySet(), // words that should NOT match
    )

    private val INTENTS = listOf(
        // ── Apps ──
        IntentDef(Intent.OPEN_APP, mapOf("open" to 3f), requiresArg = "name"),

        // ── Calls ──
        IntentDef(Intent.CALL, mapOf("call" to 3f), requiresArg = "name"),

        // ── Flashlight ──
        IntentDef(Intent.FLASHLIGHT_ON, mapOf("flashlight" to 2f, "on" to 2f, "enable" to 2f, "turn" to 0.5f), antiKeywords = setOf("off", "disable")),
        IntentDef(Intent.FLASHLIGHT_OFF, mapOf("flashlight" to 2f, "off" to 2f, "disable" to 2f, "turn" to 0.5f), antiKeywords = setOf("on", "enable")),

        // ── Media ──
        IntentDef(Intent.MEDIA_PLAY, mapOf("play" to 3f, "music" to 1f, "song" to 1f, "media" to 1f)),
        IntentDef(Intent.MEDIA_PAUSE, mapOf("pause" to 3f, "music" to 0.5f, "song" to 0.5f)),
        IntentDef(Intent.MEDIA_NEXT, mapOf("next" to 3f, "track" to 1f, "song" to 1f)),
        IntentDef(Intent.MEDIA_PREVIOUS, mapOf("previous" to 3f, "track" to 1f, "song" to 1f)),

        // ── Volume ──
        IntentDef(Intent.VOLUME_UP, mapOf("volume" to 2f, "up" to 2f, "volumeup" to 4f)),
        IntentDef(Intent.VOLUME_DOWN, mapOf("volume" to 2f, "down" to 2f, "volumedown" to 4f)),
        IntentDef(Intent.VOLUME_MUTE, mapOf("mute" to 4f, "volume" to 1f)),

        // ── Brightness ──
        IntentDef(Intent.BRIGHTNESS_UP, mapOf("brightness" to 2f, "up" to 2f, "brightnessup" to 4f)),
        IntentDef(Intent.BRIGHTNESS_DOWN, mapOf("brightness" to 2f, "down" to 2f, "brightnessdown" to 4f)),

        // ── Timer ──
        IntentDef(Intent.SET_TIMER, mapOf("timer" to 3f, "set" to 0.5f), requiresArg = "number"),

        // ── Alarm ──
        IntentDef(Intent.SET_ALARM, mapOf("alarm" to 3f, "set" to 0.5f), requiresArg = "time"),

        // ── Info ──
        IntentDef(Intent.WHAT_TIME, mapOf("what" to 1f, "time" to 3f)),
        IntentDef(Intent.BATTERY, mapOf("battery" to 4f, "percent" to 1f, "level" to 1f, "charge" to 2f)),

        // ── Settings ──
        IntentDef(Intent.WIFI_SETTINGS, mapOf("wifi" to 3f, "on" to 1f, "off" to 1f, "settings" to 0.5f)),
        IntentDef(Intent.BLUETOOTH_SETTINGS, mapOf("bluetooth" to 3f, "on" to 1f, "off" to 1f, "settings" to 0.5f)),

        // ── Messaging ──
        IntentDef(Intent.SEND_WHATSAPP, mapOf("whatsapp" to 3f, "message" to 1f, "send" to 1f, "text" to 0.5f, "say" to 0.5f, "tell" to 0.5f), requiresArg = "query"),
        IntentDef(Intent.SEND_SMS, mapOf("message" to 2f, "send" to 2f, "sms" to 3f, "text" to 1.5f, "say" to 0.5f, "tell" to 0.5f), requiresArg = "query"),

        // ── Settings changes ──
        IntentDef(Intent.SCREEN_TIMEOUT, mapOf("screen" to 1.5f, "timeout" to 3f, "sleep" to 2f, "wake" to 2f, "display" to 1f, "lock" to 0.5f), requiresArg = "number"),
        IntentDef(Intent.OPEN_SETTINGS, mapOf("settings" to 3f, "open" to 0.5f), requiresArg = "name",
            antiKeywords = setOf("wifi", "bluetooth")),

        // ── Global actions ──
        IntentDef(Intent.SCREENSHOT, mapOf("screenshot" to 4f, "screen" to 2f, "shot" to 2f)),
        IntentDef(Intent.GO_HOME, mapOf("home" to 3f, "screen" to 0.5f)),
        IntentDef(Intent.GO_BACK, mapOf("back" to 3f), antiKeywords = setOf("track", "song", "previous")),
        IntentDef(Intent.RECENT_APPS, mapOf("recent" to 3f, "apps" to 2f, "switch" to 1f)),

        // ── Notifications ──
        IntentDef(Intent.READ_NOTIFICATIONS, mapOf("notifications" to 3f, "notification" to 3f, "read" to 1f)),

        // ── Help ──
        IntentDef(Intent.HELP, mapOf("help" to 4f)),
    )

    // ── The main parse function ──────────────────────────────────────────────

    fun parse(rawText: String): Result {
        val words = tokenize(rawText)
        if (words.isEmpty()) return Result(Intent.UNKNOWN, 0f, emptyMap())

        // Score each intent
        var bestDef: IntentDef? = null
        var bestScore = 0f
        var bestTotal = 0f

        for (def in INTENTS) {
            // Check anti-keywords first
            if (def.antiKeywords.any { it in words }) continue

            var matched = 0f
            var total = 0f
            for ((kw, weight) in def.keywords) {
                total += weight
                if (kw in words) matched += weight
            }
            if (total == 0f) continue
            val score = matched / total
            // Prefer intents with more absolute matched weight on ties
            if (score > bestScore || (score == bestScore && matched > bestTotal)) {
                bestScore = score
                bestTotal = matched
                bestDef = def
            }
        }

        // Minimum confidence threshold
        if (bestDef == null || bestScore < 0.4f) {
            return Result(Intent.UNKNOWN, bestScore, emptyMap())
        }

        // Extract arguments
        val args = mutableMapOf<String, String>()
        when (bestDef.requiresArg) {
            "name" -> extractName(rawText, bestDef)?.let { args["name"] = it }
            "number" -> extractNumber(rawText)?.let { (n, u) -> args["number"] = n; args["unit"] = u }
            "time" -> extractTime(rawText)?.let { args["time"] = it }
            "query" -> extractTail(rawText, bestDef)?.let { args["query"] = it }
        }

        // If the intent needs an argument and we didn't find one, still return it but lower confidence
        if (bestDef.requiresArg != null && args.isEmpty()) {
            return Result(bestDef.intent, bestScore * 0.5f, args)
        }

        return Result(bestDef.intent, bestScore, args)
    }

    // ── Tokenization and normalization ────────────────────────────────────────

    private fun tokenize(text: String): Set<String> {
        val raw = text.lowercase()
            .replace(Regex("[^a-z0-9'\\s-]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        // Apply synonyms, then drop fillers (but keep words that are also keywords)
        val allKeywords = INTENTS.flatMap { it.keywords.keys }.toSet()
        return raw.map { SYNONYMS[it] ?: it }
            .filter { it in allKeywords || it !in FILLERS }
            .toSet()
    }

    /** Extract the app or contact name: everything after the action word, with fillers stripped. */
    private fun extractName(rawText: String, def: IntentDef): String? {
        val lower = rawText.lowercase()
        // Find the action keyword's position and take everything after it
        for (kw in def.keywords.keys) {
            val canonical = kw
            // Also check original synonyms
            val variants = SYNONYMS.entries.filter { it.value == canonical }.map { it.key } + canonical
            for (v in variants) {
                val idx = lower.indexOf(v)
                if (idx >= 0) {
                    val tail = rawText.substring(idx + v.length).trim()
                        .replace(Regex("^(the|app|application|my|a|an)\\s+", RegexOption.IGNORE_CASE), "")
                        .trim()
                    if (tail.isNotBlank()) return tail
                }
            }
        }
        return null
    }

    /** Extract a number and its unit from text like "5 minutes" or "timer 10 min". */
    private fun extractNumber(rawText: String): Pair<String, String>? {
        val match = Regex("(\\d+)\\s*(minutes?|mins?|seconds?|secs?|hours?|hrs?)", RegexOption.IGNORE_CASE)
            .find(rawText) ?: return null
        val num = match.groupValues[1]
        val unit = when {
            match.groupValues[2].startsWith("h", true) -> "hours"
            match.groupValues[2].startsWith("s", true) -> "seconds"
            else -> "minutes"
        }
        return num to unit
    }

    /** Extract a time like "7:30 AM" or "7 30 pm". */
    private fun extractTime(rawText: String): String? {
        val match = Regex("(\\d{1,2})[:\\s]?(\\d{2})?\\s*(am|pm)?", RegexOption.IGNORE_CASE)
            .find(rawText) ?: return null
        return match.value.trim()
    }

    /** Everything after the action keyword. */
    private fun extractTail(rawText: String, def: IntentDef): String? {
        val lower = rawText.lowercase()
        for (kw in def.keywords.keys) {
            val idx = lower.indexOf(kw)
            if (idx >= 0) {
                val tail = rawText.substring(idx + kw.length).trim()
                if (tail.isNotBlank()) return tail
            }
        }
        return null
    }

    /** All available command descriptions for the help screen. */
    fun helpText(): String = buildString {
        append("Here's what I can do:\n\n")
        append("• Open any app — \"open camera\"\n")
        append("• Call someone — \"call mom\"\n")
        append("• Flashlight — \"turn on the flashlight\"\n")
        append("• Play / pause / next / previous\n")
        append("• Volume up, down, or mute\n")
        append("• Brightness up or down\n")
        append("• Set a timer — \"timer 5 minutes\"\n")
        append("• Set an alarm — \"alarm 7:30 AM\"\n")
        append("• What time is it / battery level\n")
        append("• Send a message — \"message mom I'll be late\"\n")
        append("• WhatsApp — \"whatsapp mom hello\"\n")
        append("• Screen timeout — \"screen timeout 1 minute\"\n")
        append("• Open settings — \"open display settings\"\n")
        append("• Wi-Fi or Bluetooth settings\n")
        append("• Screenshot, home, back, recent apps\n")
    }
}
