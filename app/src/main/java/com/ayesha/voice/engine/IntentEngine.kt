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
        WHAT_TIME, WHATS_DATE, BATTERY,
        WIFI_SETTINGS, BLUETOOTH_SETTINGS,
        SEND_SMS, SEND_WHATSAPP,
        SCREEN_TIMEOUT, OPEN_SETTINGS,
        SCREENSHOT, GO_HOME, GO_BACK, RECENT_APPS,
        READ_NOTIFICATIONS, CLEAR_NOTIFICATIONS,
        DND_ON, DND_OFF,
        AIRPLANE_MODE,
        TAKE_PHOTO,
        NAVIGATE,
        SET_REMINDER,
        DO_MATH,
        WEB_SEARCH,
        ROTATION_LOCK,
        PLAY_MUSIC,
        WEATHER,
        SEND_EMAIL,
        HOTSPOT_TOGGLE,
        DARK_MODE,
        POWER_SAVE,
        LOCATION_TOGGLE,
        SET_VOLUME_LEVEL,
        SCAN_QR,
        STOPWATCH,
        SILENT_MODE,
        TRANSLATE,
        DEFINE_WORD,
        RECORD_VIDEO,
        SCROLL_DOWN,
        SCROLL_UP,
        OPEN_CAMERA,
        CLIPBOARD_READ,
        CURRENCY_CONVERT,
        UNIT_CONVERT,
        FIND_PHONE,
        LOCK_SCREEN,
        APP_INFO,
        CAST_SCREEN,
        FONT_SIZE_UP,
        FONT_SIZE_DOWN,
        OPEN_FILE_MANAGER,
        QUICK_SETTINGS,
        NOTIFICATION_PANEL,
        OPEN_BROWSER, OPEN_GALLERY, OPEN_CONTACTS, OPEN_CALENDAR,
        CREATE_EVENT, OPEN_MAPS, OPEN_YOUTUBE, SCREEN_RECORD,
        SET_WALLPAPER, SET_BRIGHTNESS_LEVEL, SPLIT_SCREEN, NFC_SETTINGS,
        CHECK_STORAGE, DATA_USAGE, SPEED_TEST, WHATS_MY_NAME,
        CREATE_NOTE, SHARE_TEXT, READ_SCREEN, SPELL_WORD,
        RANDOM_NUMBER, FLIP_COIN, ROLL_DICE, TELL_JOKE,
        REPEAT_LAST, GOODBYE, GOOD_MORNING, COMPLIMENT,
        CLEAR_RECENT, RESTART_PHONE,
        HELP, CHANGE_NAME,
        TAP_BUTTON,
        // --- New 50 intents (100→150) ---
        VIDEO_CALL, VOICE_NOTE, SHARE_LOCATION, SEND_FILE,
        READ_EMAIL, CHECK_SCHEDULE, NEXT_MEETING,
        NEWS_UPDATE, SPORTS_SCORE, STOCK_PRICE, RECIPE_SEARCH,
        CLEAR_CACHE, FORCE_STOP_APP, DEFAULT_APP,
        ZOOM_IN, ZOOM_OUT, MAGNIFIER, COLOR_FILTER,
        SHUFFLE_ON, SHUFFLE_OFF, REPEAT_ON, REPEAT_OFF, PLAY_PODCAST,
        OPEN_WHATSAPP_CHAT, POST_STATUS,
        CHECK_UPDATE, CLEAR_RAM,
        MORNING_ROUTINE, BEDTIME_ROUTINE,
        PLAY_VIDEO, OPEN_MUSIC_APP,
        CLOSE_APP, UNINSTALL_APP,
        ENABLE_ACCESSIBILITY, SCREEN_READER,
        CONNECT_WIFI_NETWORK, FORGET_WIFI,
        PAIR_BLUETOOTH, DISCONNECT_BLUETOOTH,
        SHOW_PASSWORD, CHANGE_PIN,
        OPEN_CLOCK, WORLD_CLOCK,
        CALCULATE_TIP, CALCULATE_PERCENTAGE,
        COUNT_DOWN, MOTIVATE_ME,
        WHAT_SONG, IDENTIFY_SONG,
        OPEN_PODCAST,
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

        // ── Change wake word ──
        IntentDef(Intent.CHANGE_NAME, mapOf("rename" to 4f, "name" to 2f, "change" to 2f, "yourself" to 1f, "called" to 1.5f),
            requiresArg = "newname", antiKeywords = setOf("open", "settings", "app")),

        // ── Tap / press / click button on screen ──
        IntentDef(Intent.TAP_BUTTON, mapOf("tap" to 3f, "press" to 3f, "click" to 3f, "button" to 2f, "hit" to 2f),
            requiresArg = "name", antiKeywords = setOf("flashlight", "volume", "brightness")),

        // ── Date ──
        IntentDef(Intent.WHATS_DATE, mapOf("date" to 3f, "today" to 2f, "day" to 1.5f, "what" to 0.5f),
            antiKeywords = setOf("settings", "set")),

        // ── Clear notifications ──
        IntentDef(Intent.CLEAR_NOTIFICATIONS, mapOf("clear" to 2f, "dismiss" to 2f, "notifications" to 2f, "notification" to 2f, "remove" to 1f)),

        // ── Do Not Disturb ──
        IntentDef(Intent.DND_ON, mapOf("disturb" to 3f, "dnd" to 4f, "on" to 1f, "enable" to 1.5f, "silent" to 1f),
            antiKeywords = setOf("off", "disable")),
        IntentDef(Intent.DND_OFF, mapOf("disturb" to 3f, "dnd" to 4f, "off" to 1f, "disable" to 1.5f),
            antiKeywords = setOf("on", "enable")),

        // ── Airplane mode ──
        IntentDef(Intent.AIRPLANE_MODE, mapOf("airplane" to 4f, "flight" to 3f, "mode" to 1f)),

        // ── Take photo ──
        IntentDef(Intent.TAKE_PHOTO, mapOf("photo" to 3f, "selfie" to 4f, "picture" to 3f, "camera" to 1f, "take" to 1f),
            antiKeywords = setOf("open")),

        // ── Navigate ──
        IntentDef(Intent.NAVIGATE, mapOf("navigate" to 4f, "directions" to 3f, "maps" to 2f, "route" to 2f),
            requiresArg = "query"),

        // ── Reminder ──
        IntentDef(Intent.SET_REMINDER, mapOf("reminder" to 4f, "remind" to 3f, "remember" to 2f, "set" to 0.5f),
            requiresArg = "query"),

        // ── Math ──
        IntentDef(Intent.DO_MATH, mapOf("calculate" to 4f, "math" to 3f, "plus" to 2f, "minus" to 2f, "times" to 2f, "divided" to 2f, "multiply" to 2f),
            requiresArg = "query"),

        // ── Web search ──
        IntentDef(Intent.WEB_SEARCH, mapOf("search" to 3f, "google" to 3f, "look" to 1.5f, "find" to 1.5f, "web" to 2f),
            requiresArg = "query", antiKeywords = setOf("app", "contact")),

        // ── Rotation lock ──
        IntentDef(Intent.ROTATION_LOCK, mapOf("rotation" to 4f, "rotate" to 3f, "orientation" to 3f, "portrait" to 2f, "landscape" to 2f, "lock" to 1f)),

        // ── Play music ──
        IntentDef(Intent.PLAY_MUSIC, mapOf("play" to 2f, "music" to 2f, "song" to 2f, "artist" to 2f, "album" to 2f, "listen" to 1.5f, "shuffle" to 2f),
            requiresArg = "query", antiKeywords = setOf("video", "game")),

        // ── Weather ──
        IntentDef(Intent.WEATHER, mapOf("weather" to 4f, "forecast" to 3f, "temperature" to 3f, "rain" to 2f, "sunny" to 2f, "cold" to 1f, "hot" to 1f)),

        // ── Email ──
        IntentDef(Intent.SEND_EMAIL, mapOf("email" to 3f, "mail" to 2f, "send" to 1f, "compose" to 2f, "draft" to 1.5f),
            requiresArg = "query", antiKeywords = setOf("gmail")),

        // ── Hotspot ──
        IntentDef(Intent.HOTSPOT_TOGGLE, mapOf("hotspot" to 4f, "tethering" to 3f, "tether" to 3f, "mobile" to 1f, "share" to 0.5f)),

        // ── Dark mode ──
        IntentDef(Intent.DARK_MODE, mapOf("dark" to 3f, "night" to 2f, "mode" to 1.5f, "theme" to 2f, "light" to 1.5f),
            antiKeywords = setOf("flashlight", "flash", "torch")),

        // ── Power save ──
        IntentDef(Intent.POWER_SAVE, mapOf("battery" to 1.5f, "saver" to 3f, "power" to 2f, "saving" to 2.5f, "low" to 1f, "mode" to 1f),
            antiKeywords = setOf("percent", "level", "charge")),

        // ── Location ──
        IntentDef(Intent.LOCATION_TOGGLE, mapOf("location" to 3f, "gps" to 4f, "tracking" to 1.5f),
            antiKeywords = setOf("navigate", "directions", "settings")),

        // ── Set volume level ──
        IntentDef(Intent.SET_VOLUME_LEVEL, mapOf("volume" to 2f, "set" to 1.5f, "percent" to 2f, "level" to 2f),
            requiresArg = "number", antiKeywords = setOf("up", "down", "mute")),

        // ── Scan QR ──
        IntentDef(Intent.SCAN_QR, mapOf("scan" to 3f, "qr" to 4f, "barcode" to 3f, "code" to 1.5f)),

        // ── Stopwatch ──
        IntentDef(Intent.STOPWATCH, mapOf("stopwatch" to 4f, "stop" to 1f, "watch" to 1f, "lap" to 2f, "chronometer" to 3f),
            antiKeywords = setOf("pause", "music", "video")),

        // ── Silent mode ──
        IntentDef(Intent.SILENT_MODE, mapOf("silent" to 3f, "vibrate" to 3f, "ringer" to 2f, "ring" to 1f, "mode" to 1f),
            antiKeywords = setOf("call", "phone", "flashlight")),

        // ── Translate ──
        IntentDef(Intent.TRANSLATE, mapOf("translate" to 4f, "translation" to 3f, "say" to 0.5f, "language" to 1.5f),
            requiresArg = "query"),

        // ── Define word ──
        IntentDef(Intent.DEFINE_WORD, mapOf("define" to 4f, "definition" to 3f, "meaning" to 3f, "means" to 2f, "dictionary" to 2f),
            requiresArg = "query"),

        // ── Record video ──
        IntentDef(Intent.RECORD_VIDEO, mapOf("record" to 3f, "video" to 3f, "film" to 2f, "recording" to 2f),
            antiKeywords = setOf("screen", "audio", "voice")),

        // ── Scroll ──
        IntentDef(Intent.SCROLL_DOWN, mapOf("scroll" to 3f, "down" to 2f, "swipe" to 1.5f, "next" to 2f), antiKeywords = setOf("up")),
        IntentDef(Intent.SCROLL_UP, mapOf("scroll" to 3f, "up" to 3f, "swipe" to 1.5f, "previous" to 2f, "back" to 1f), antiKeywords = setOf("down")),

        // ── Open camera ──
        IntentDef(Intent.OPEN_CAMERA, mapOf("camera" to 3f, "open" to 2f),
            antiKeywords = setOf("take", "photo", "picture", "selfie", "snap", "record", "video")),

        // ── Clipboard ──
        IntentDef(Intent.CLIPBOARD_READ, mapOf("clipboard" to 4f, "copied" to 3f, "paste" to 2f, "copy" to 2f, "clip" to 2f)),

        // ── Currency convert ──
        IntentDef(Intent.CURRENCY_CONVERT, mapOf("convert" to 2f, "dollar" to 3f, "euro" to 3f, "yen" to 3f, "pound" to 2f, "rupee" to 3f, "currency" to 3f, "exchange" to 2.5f),
            requiresArg = "query"),

        // ── Unit convert ──
        IntentDef(Intent.UNIT_CONVERT, mapOf("convert" to 2f, "mile" to 3f, "kilometer" to 3f, "fahrenheit" to 3f, "celsius" to 3f, "inch" to 2f, "centimeter" to 2f, "pound" to 1f, "kilogram" to 2f, "ounce" to 2f, "gram" to 2f, "liter" to 2f, "gallon" to 2f, "feet" to 2f, "meter" to 2f),
            requiresArg = "query"),

        // ── Find phone ──
        IntentDef(Intent.FIND_PHONE, mapOf("find" to 2f, "phone" to 2f, "where" to 1.5f, "ring" to 1.5f, "locate" to 3f, "lost" to 2f),
            antiKeywords = setOf("app", "contact", "web")),

        // ── Lock screen ──
        IntentDef(Intent.LOCK_SCREEN, mapOf("lock" to 3f, "screen" to 2f, "sleep" to 1.5f, "device" to 1f),
            antiKeywords = setOf("rotation", "timeout", "settings")),

        // ── App info ──
        IntentDef(Intent.APP_INFO, mapOf("info" to 3f, "information" to 3f, "details" to 2f, "uninstall" to 3f, "app" to 1.5f, "about" to 1f),
            requiresArg = "name", antiKeywords = setOf("open", "settings")),

        // ── Cast screen ──
        IntentDef(Intent.CAST_SCREEN, mapOf("cast" to 4f, "mirror" to 3f, "screen" to 1.5f, "chromecast" to 3f, "tv" to 2f, "wireless" to 1f, "display" to 1f)),

        // ── Font size ──
        IntentDef(Intent.FONT_SIZE_UP, mapOf("font" to 3f, "text" to 2f, "bigger" to 3f, "larger" to 3f, "size" to 1.5f, "increase" to 1.5f), antiKeywords = setOf("smaller", "decrease")),
        IntentDef(Intent.FONT_SIZE_DOWN, mapOf("font" to 3f, "text" to 2f, "smaller" to 3f, "size" to 1.5f, "decrease" to 1.5f, "tiny" to 2f), antiKeywords = setOf("bigger", "larger", "increase")),

        // ── File manager ──
        IntentDef(Intent.OPEN_FILE_MANAGER, mapOf("files" to 3f, "file" to 2f, "manager" to 2f, "storage" to 2f, "downloads" to 3f, "documents" to 2f, "browse" to 1.5f)),

        // ── Quick settings ──
        IntentDef(Intent.QUICK_SETTINGS, mapOf("quick" to 3f, "settings" to 2f, "toggles" to 3f, "panel" to 2f, "tiles" to 2f)),

        // ── Notification panel ──
        IntentDef(Intent.NOTIFICATION_PANEL, mapOf("notification" to 2f, "panel" to 3f, "shade" to 3f, "pull" to 1.5f, "status" to 1.5f, "bar" to 1.5f),
            antiKeywords = setOf("read", "clear", "dismiss")),

        // ── Open browser ──
        IntentDef(Intent.OPEN_BROWSER, mapOf("browser" to 4f, "chrome" to 3f, "internet" to 3f, "web" to 2f, "open" to 0.5f),
            antiKeywords = setOf("search", "find")),

        // ── Open gallery ──
        IntentDef(Intent.OPEN_GALLERY, mapOf("gallery" to 4f, "photos" to 3f, "pictures" to 3f, "album" to 2f, "images" to 2f),
            antiKeywords = setOf("take", "selfie", "camera")),

        // ── Open contacts ──
        IntentDef(Intent.OPEN_CONTACTS, mapOf("contacts" to 4f, "address" to 2f, "book" to 1.5f, "people" to 2f),
            antiKeywords = setOf("call", "message", "sms")),

        // ── Open calendar ──
        IntentDef(Intent.OPEN_CALENDAR, mapOf("calendar" to 4f, "schedule" to 2f, "agenda" to 3f, "events" to 2f),
            antiKeywords = setOf("create", "add", "set", "new")),

        // ── Create event ──
        IntentDef(Intent.CREATE_EVENT, mapOf("event" to 3f, "meeting" to 3f, "appointment" to 3f, "schedule" to 2f, "create" to 2f, "add" to 1.5f, "calendar" to 1f),
            requiresArg = "query"),

        // ── Open maps ──
        IntentDef(Intent.OPEN_MAPS, mapOf("maps" to 4f, "map" to 3f, "open" to 0.5f),
            antiKeywords = setOf("navigate", "directions", "route")),

        // ── Open YouTube ──
        IntentDef(Intent.OPEN_YOUTUBE, mapOf("youtube" to 4f, "yt" to 3f, "video" to 1f, "watch" to 1.5f),
            antiKeywords = setOf("record")),

        // ── Screen record ──
        IntentDef(Intent.SCREEN_RECORD, mapOf("screen" to 2f, "record" to 3f, "recording" to 3f, "capture" to 1.5f),
            antiKeywords = setOf("video", "camera", "shot", "screenshot")),

        // ── Set wallpaper ──
        IntentDef(Intent.SET_WALLPAPER, mapOf("wallpaper" to 4f, "background" to 3f, "home" to 0.5f, "screen" to 0.5f, "change" to 1f)),

        // ── Set brightness level ──
        IntentDef(Intent.SET_BRIGHTNESS_LEVEL, mapOf("brightness" to 2f, "set" to 1.5f, "percent" to 2f, "level" to 2f),
            requiresArg = "number", antiKeywords = setOf("up", "down")),

        // ── Split screen ──
        IntentDef(Intent.SPLIT_SCREEN, mapOf("split" to 4f, "screen" to 2f, "multitask" to 3f, "multi" to 2f, "window" to 2f)),

        // ── NFC settings ──
        IntentDef(Intent.NFC_SETTINGS, mapOf("nfc" to 4f, "tap" to 1.5f, "pay" to 1.5f, "contactless" to 3f)),

        // ── Check storage ──
        IntentDef(Intent.CHECK_STORAGE, mapOf("storage" to 3f, "space" to 3f, "memory" to 2f, "free" to 1.5f, "available" to 1.5f, "how" to 0.5f, "much" to 0.5f),
            antiKeywords = setOf("open", "files", "manager")),

        // ── Data usage ──
        IntentDef(Intent.DATA_USAGE, mapOf("data" to 3f, "usage" to 3f, "mobile" to 1.5f, "cellular" to 2f, "consumed" to 2f, "used" to 1.5f)),

        // ── Speed test ──
        IntentDef(Intent.SPEED_TEST, mapOf("speed" to 3f, "test" to 3f, "internet" to 2f, "bandwidth" to 3f, "fast" to 1f, "slow" to 1f, "connection" to 1.5f)),

        // ── What's my name ──
        IntentDef(Intent.WHATS_MY_NAME, mapOf("what" to 1f, "name" to 3f, "who" to 2f, "am" to 1f, "your" to 1f, "called" to 1.5f),
            antiKeywords = setOf("change", "rename", "set")),

        // ── Create note ──
        IntentDef(Intent.CREATE_NOTE, mapOf("note" to 3f, "memo" to 3f, "jot" to 3f, "write" to 1.5f, "down" to 0.5f, "create" to 1f),
            requiresArg = "query", antiKeywords = setOf("notification")),

        // ── Share text ──
        IntentDef(Intent.SHARE_TEXT, mapOf("share" to 3f, "send" to 1f, "text" to 1.5f, "clipboard" to 1f),
            requiresArg = "query", antiKeywords = setOf("sms", "whatsapp", "email", "hotspot")),

        // ── Read screen ──
        IntentDef(Intent.READ_SCREEN, mapOf("read" to 2f, "screen" to 3f, "aloud" to 3f, "out" to 1f, "loud" to 1.5f, "speak" to 2f),
            antiKeywords = setOf("notification", "clipboard")),

        // ── Spell word ──
        IntentDef(Intent.SPELL_WORD, mapOf("spell" to 4f, "spelling" to 4f, "letters" to 2f, "letter" to 1.5f),
            requiresArg = "query"),

        // ── Random number ──
        IntentDef(Intent.RANDOM_NUMBER, mapOf("random" to 3f, "number" to 3f, "generate" to 2f, "pick" to 1.5f),
            antiKeywords = setOf("call", "phone")),

        // ── Flip coin ──
        IntentDef(Intent.FLIP_COIN, mapOf("flip" to 3f, "coin" to 4f, "toss" to 3f, "heads" to 2f, "tails" to 2f)),

        // ── Roll dice ──
        IntentDef(Intent.ROLL_DICE, mapOf("roll" to 3f, "dice" to 4f, "die" to 3f)),

        // ── Tell joke ──
        IntentDef(Intent.TELL_JOKE, mapOf("joke" to 4f, "funny" to 2f, "laugh" to 2f, "humor" to 2f, "hilarious" to 2f)),

        // ── Repeat last ──
        IntentDef(Intent.REPEAT_LAST, mapOf("repeat" to 4f, "again" to 3f, "say" to 1f, "once" to 1f, "more" to 1f)),

        // ── Goodbye ──
        IntentDef(Intent.GOODBYE, mapOf("goodbye" to 4f, "bye" to 4f, "goodnight" to 3f, "see" to 1f, "later" to 1.5f, "done" to 2f, "stop" to 1f, "exit" to 2f, "quit" to 2f),
            antiKeywords = setOf("app", "music", "video")),

        // ── Good morning ──
        IntentDef(Intent.GOOD_MORNING, mapOf("good" to 2f, "morning" to 3f, "afternoon" to 3f, "evening" to 3f, "hello" to 2f, "hi" to 2f, "hey" to 1.5f)),

        // ── Compliment ──
        IntentDef(Intent.COMPLIMENT, mapOf("thank" to 3f, "thanks" to 3f, "awesome" to 3f, "great" to 2f, "cool" to 2f, "nice" to 2f, "love" to 2f, "best" to 2f, "amazing" to 2f)),

        // ── Clear recent apps ──
        IntentDef(Intent.CLEAR_RECENT, mapOf("clear" to 2f, "recent" to 3f, "apps" to 2f, "close" to 2f, "all" to 1.5f),
            antiKeywords = setOf("notification")),

        // ── Restart phone ──
        IntentDef(Intent.RESTART_PHONE, mapOf("restart" to 4f, "reboot" to 4f, "power" to 2f, "off" to 1.5f, "shutdown" to 4f, "shut" to 2f),
            antiKeywords = setOf("app", "saver", "saving")),

        // ── New 50 intents ──
        IntentDef(Intent.VIDEO_CALL, mapOf("video" to 2f, "call" to 2f, "facetime" to 4f, "duo" to 3f, "video chat" to 3f),
            requiresArg = "name"),
        IntentDef(Intent.VOICE_NOTE, mapOf("voice" to 2f, "note" to 2f, "memo" to 2f, "record" to 1.5f, "voice message" to 3f, "audio" to 1.5f),
            antiKeywords = setOf("create", "jot", "write")),
        IntentDef(Intent.SHARE_LOCATION, mapOf("share" to 2f, "location" to 3f, "where" to 1f, "send" to 1f, "gps" to 1.5f),
            antiKeywords = setOf("toggle", "settings", "on", "off")),
        IntentDef(Intent.SEND_FILE, mapOf("send" to 2f, "file" to 3f, "document" to 2f, "share" to 1.5f, "transfer" to 3f),
            requiresArg = "query", antiKeywords = setOf("manager", "open")),
        IntentDef(Intent.READ_EMAIL, mapOf("read" to 1.5f, "email" to 3f, "inbox" to 3f, "mail" to 2f, "unread" to 2f),
            antiKeywords = setOf("send", "compose", "write", "draft")),
        IntentDef(Intent.CHECK_SCHEDULE, mapOf("schedule" to 3f, "planned" to 2f, "today" to 1.5f, "agenda" to 2f, "appointments" to 2f),
            antiKeywords = setOf("create", "add", "set", "open")),
        IntentDef(Intent.NEXT_MEETING, mapOf("next" to 2f, "meeting" to 3f, "appointment" to 2f, "upcoming" to 2f, "event" to 1.5f),
            antiKeywords = setOf("create", "add", "schedule", "song", "track")),
        IntentDef(Intent.NEWS_UPDATE, mapOf("news" to 4f, "headlines" to 3f, "current" to 1f, "events" to 1.5f, "breaking" to 2f)),
        IntentDef(Intent.SPORTS_SCORE, mapOf("sports" to 3f, "score" to 3f, "game" to 2f, "match" to 2f, "who" to 1f, "won" to 2f)),
        IntentDef(Intent.STOCK_PRICE, mapOf("stock" to 4f, "market" to 2f, "price" to 2f, "portfolio" to 3f, "shares" to 2f)),
        IntentDef(Intent.RECIPE_SEARCH, mapOf("recipe" to 4f, "cook" to 3f, "cooking" to 2f, "ingredients" to 2f, "dinner" to 1.5f),
            requiresArg = "query"),
        IntentDef(Intent.CLEAR_CACHE, mapOf("clear" to 2f, "cache" to 4f, "cached" to 3f, "cleanup" to 2f),
            requiresArg = "name", antiKeywords = setOf("notification", "recent", "ram")),
        IntentDef(Intent.FORCE_STOP_APP, mapOf("force" to 2f, "stop" to 2f, "kill" to 3f, "terminate" to 3f, "end" to 1.5f, "task" to 1.5f),
            requiresArg = "name", antiKeywords = setOf("music", "video", "recording")),
        IntentDef(Intent.DEFAULT_APP, mapOf("default" to 4f, "app" to 1.5f, "browser" to 1f, "launcher" to 2f),
            antiKeywords = setOf("open")),
        IntentDef(Intent.ZOOM_IN, mapOf("zoom" to 3f, "in" to 2f, "enlarge" to 3f, "magnify" to 2f, "bigger" to 1.5f),
            antiKeywords = setOf("out", "text", "font")),
        IntentDef(Intent.ZOOM_OUT, mapOf("zoom" to 3f, "out" to 2f, "shrink" to 3f, "smaller" to 1.5f),
            antiKeywords = setOf("in", "text", "font")),
        IntentDef(Intent.MAGNIFIER, mapOf("magnifier" to 4f, "magnifying" to 3f, "glass" to 1.5f, "magnification" to 3f)),
        IntentDef(Intent.COLOR_FILTER, mapOf("color" to 2f, "filter" to 3f, "invert" to 3f, "grayscale" to 4f, "blind" to 2f)),
        IntentDef(Intent.SHUFFLE_ON, mapOf("shuffle" to 4f, "on" to 1.5f, "enable" to 1.5f, "random" to 2f, "mix" to 1.5f),
            antiKeywords = setOf("off", "disable", "stop")),
        IntentDef(Intent.SHUFFLE_OFF, mapOf("shuffle" to 4f, "off" to 1.5f, "disable" to 1.5f, "order" to 1.5f, "sequential" to 2f),
            antiKeywords = setOf("on", "enable", "start")),
        IntentDef(Intent.REPEAT_ON, mapOf("repeat" to 3f, "loop" to 4f, "on" to 1.5f, "enable" to 1.5f),
            antiKeywords = setOf("off", "disable", "stop", "again", "last")),
        IntentDef(Intent.REPEAT_OFF, mapOf("repeat" to 3f, "loop" to 4f, "off" to 1.5f, "disable" to 1.5f, "stop" to 1f),
            antiKeywords = setOf("on", "enable", "start", "again", "last")),
        IntentDef(Intent.PLAY_PODCAST, mapOf("podcast" to 4f, "episode" to 2f, "listen" to 1f, "play" to 1f),
            requiresArg = "query", antiKeywords = setOf("open", "app")),
        IntentDef(Intent.OPEN_WHATSAPP_CHAT, mapOf("whatsapp" to 2f, "chat" to 3f, "conversation" to 2f, "open" to 1f),
            requiresArg = "name", antiKeywords = setOf("send", "message")),
        IntentDef(Intent.POST_STATUS, mapOf("post" to 2f, "status" to 3f, "story" to 3f, "update" to 1.5f),
            antiKeywords = setOf("check", "system", "software")),
        IntentDef(Intent.CHECK_UPDATE, mapOf("update" to 3f, "system" to 2f, "software" to 2f, "os" to 2f, "android" to 2f, "phone" to 1f),
            antiKeywords = setOf("post", "status", "story")),
        IntentDef(Intent.CLEAR_RAM, mapOf("ram" to 4f, "memory" to 2f, "boost" to 2f, "free" to 1.5f, "speed" to 1f, "performance" to 2f),
            antiKeywords = setOf("storage", "space", "test")),
        IntentDef(Intent.MORNING_ROUTINE, mapOf("morning" to 2f, "routine" to 3f, "briefing" to 3f, "daily" to 1.5f, "start" to 1f, "day" to 1.5f),
            antiKeywords = setOf("good", "hello", "bedtime")),
        IntentDef(Intent.BEDTIME_ROUTINE, mapOf("bedtime" to 4f, "sleep" to 2f, "wind" to 2f, "night" to 2f, "routine" to 2f, "bed" to 2f),
            antiKeywords = setOf("morning", "good")),
        IntentDef(Intent.PLAY_VIDEO, mapOf("play" to 1.5f, "video" to 3f, "watch" to 2f, "movie" to 3f, "film" to 2f, "stream" to 2f),
            requiresArg = "query", antiKeywords = setOf("record", "call", "youtube")),
        IntentDef(Intent.OPEN_MUSIC_APP, mapOf("music" to 2f, "app" to 1.5f, "spotify" to 4f, "player" to 2f, "open" to 1f),
            antiKeywords = setOf("play", "pause", "next", "previous")),
        IntentDef(Intent.CLOSE_APP, mapOf("close" to 3f, "app" to 2f, "exit" to 2f, "quit" to 2f, "shut" to 1.5f),
            requiresArg = "name", antiKeywords = setOf("recent", "all", "notification")),
        IntentDef(Intent.UNINSTALL_APP, mapOf("uninstall" to 4f, "remove" to 2f, "delete" to 2f, "app" to 1.5f, "rid" to 1.5f),
            requiresArg = "name"),
        IntentDef(Intent.ENABLE_ACCESSIBILITY, mapOf("accessibility" to 4f, "accessible" to 3f, "features" to 1f, "options" to 1f)),
        IntentDef(Intent.SCREEN_READER, mapOf("talkback" to 4f, "screen" to 2f, "reader" to 3f, "voice" to 1.5f, "over" to 1f),
            antiKeywords = setOf("record", "read", "aloud")),
        IntentDef(Intent.CONNECT_WIFI_NETWORK, mapOf("connect" to 3f, "wifi" to 2f, "network" to 2f, "join" to 3f, "wireless" to 2f),
            requiresArg = "name", antiKeywords = setOf("settings", "on", "off", "forget")),
        IntentDef(Intent.FORGET_WIFI, mapOf("forget" to 4f, "wifi" to 2f, "network" to 2f, "remove" to 1.5f, "saved" to 1.5f),
            antiKeywords = setOf("connect", "join")),
        IntentDef(Intent.PAIR_BLUETOOTH, mapOf("pair" to 4f, "bluetooth" to 2f, "headphones" to 2f, "earbuds" to 2f, "speaker" to 1.5f, "airpods" to 2f),
            antiKeywords = setOf("disconnect", "unpair")),
        IntentDef(Intent.DISCONNECT_BLUETOOTH, mapOf("disconnect" to 4f, "unpair" to 4f, "bluetooth" to 2f, "headphones" to 1.5f),
            antiKeywords = setOf("pair", "connect")),
        IntentDef(Intent.SHOW_PASSWORD, mapOf("password" to 3f, "show" to 2f, "saved" to 2f, "wifi" to 1f, "reveal" to 2f, "view" to 1.5f),
            antiKeywords = setOf("change", "set", "new", "update")),
        IntentDef(Intent.CHANGE_PIN, mapOf("pin" to 3f, "password" to 2f, "change" to 2f, "new" to 1.5f, "update" to 1.5f, "reset" to 2f, "lock" to 1f),
            antiKeywords = setOf("show", "reveal", "saved", "screen")),
        IntentDef(Intent.OPEN_CLOCK, mapOf("clock" to 3f, "open" to 1.5f, "app" to 1f, "alarms" to 2f),
            antiKeywords = setOf("time", "world", "what")),
        IntentDef(Intent.WORLD_CLOCK, mapOf("world" to 3f, "clock" to 2f, "time" to 1.5f, "zone" to 3f, "international" to 2f),
            antiKeywords = setOf("open")),
        IntentDef(Intent.CALCULATE_TIP, mapOf("tip" to 4f, "gratuity" to 4f, "percent" to 1f, "bill" to 1.5f),
            antiKeywords = setOf("percentage")),
        IntentDef(Intent.CALCULATE_PERCENTAGE, mapOf("percentage" to 4f, "percent" to 2f, "of" to 0.5f),
            antiKeywords = setOf("tip", "volume", "brightness", "battery")),
        IntentDef(Intent.COUNT_DOWN, mapOf("countdown" to 4f, "count" to 2f, "down" to 1.5f, "backwards" to 2f),
            antiKeywords = setOf("timer", "scroll")),
        IntentDef(Intent.MOTIVATE_ME, mapOf("motivate" to 4f, "motivational" to 3f, "inspire" to 3f, "inspirational" to 3f, "encourage" to 2f, "quote" to 2f),
            antiKeywords = setOf("joke")),
        IntentDef(Intent.WHAT_SONG, mapOf("what" to 1f, "song" to 3f, "playing" to 2f, "listening" to 2f, "track" to 1.5f, "this" to 0.5f),
            antiKeywords = setOf("play", "next", "previous", "skip")),
        IntentDef(Intent.IDENTIFY_SONG, mapOf("shazam" to 4f, "identify" to 3f, "recognize" to 3f, "detect" to 2f, "tune" to 2f, "song" to 1f),
            antiKeywords = setOf("play", "what")),
        IntentDef(Intent.OPEN_PODCAST, mapOf("podcast" to 3f, "podcasts" to 3f, "open" to 1.5f, "app" to 1f, "browse" to 1.5f, "library" to 1.5f),
            antiKeywords = setOf("play", "listen")),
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
            "newname" -> extractNewName(rawText)?.let { args["name"] = it }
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

    /** Extract a new name from "change your name to X" or "rename yourself X". */
    private fun extractNewName(rawText: String): String? {
        val lower = rawText.lowercase()
        for (marker in listOf(" to ", " is ", " as ")) {
            val idx = lower.lastIndexOf(marker)
            if (idx >= 0) {
                val name = rawText.substring(idx + marker.length).trim()
                if (name.isNotBlank()) return name
            }
        }
        val words = rawText.trim().split(Regex("\\s+"))
        return words.lastOrNull()?.takeIf { it.length > 1 }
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

    fun helpText(): String = buildString {
        append("Here's what I can do:\n\n")
        append("• Open any app, close, uninstall, force stop, clear cache\n")
        append("• Call, video call, SMS, WhatsApp, email, voice note\n")
        append("• Flashlight, camera, selfie, record video, screen record\n")
        append("• Play music, podcasts, videos — \"play Drake\"\n")
        append("• Media: play, pause, next, previous, shuffle, repeat\n")
        append("• Volume up, down, mute, or set level\n")
        append("• Brightness up, down, or set level\n")
        append("• Timer, alarm, stopwatch, countdown, reminders\n")
        append("• Time, date, world clock, battery, weather, storage\n")
        append("• Silent, Do Not Disturb, dark mode, power saver\n")
        append("• WiFi connect/forget, Bluetooth pair/disconnect, hotspot\n")
        append("• GPS, NFC, airplane mode, rotation lock\n")
        append("• Navigate, translate, define, spell words\n")
        append("• Math, tip, percentage, unit & currency convert\n")
        append("• Web search, scan QR, speed test, news, sports, stocks\n")
        append("• Create events, notes, share text, location, files\n")
        append("• Screenshot, scroll, split screen, zoom, magnifier\n")
        append("• Set wallpaper, font size, screen timeout, PIN\n")
        append("• Check schedule, next meeting, system update\n")
        append("• Morning & bedtime routines\n")
        append("• Identify songs with Shazam, recipe search\n")
        append("• Flip coin, roll dice, random number, jokes, motivation\n")
        append("• Read screen, clipboard, notifications, emails\n")
        append("• Accessibility, screen reader, color filter\n")
        append("• Restart, lock, find phone, cast screen, clear RAM\n")
        append("• Rename me — \"change your name to Jarvis\"\n")
    }
}
