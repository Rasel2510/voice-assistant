package com.ayesha.voice.engine

import kotlin.math.abs
import kotlin.math.min

class ParallelAgents {

    data class AgentVote(
        val agent: String,
        val intent: IntentEngine.Intent,
        val confidence: Float,
        val argument: String? = null,
    )

    private val recentIntents = mutableListOf<IntentEngine.Intent>()
    private val intentSuccessCount = mutableMapOf<IntentEngine.Intent, Int>()
    private val intentFailCount = mutableMapOf<IntentEngine.Intent, Int>()

    fun collectVotes(text: String): List<AgentVote> {
        val votes = mutableListOf<AgentVote>()
        votes.addAll(patternAgent(text))
        votes.addAll(fuzzyAgent(text))
        votes.addAll(contextAgent(text))
        return votes
    }

    fun splitCompound(text: String): List<String> = sequenceAgent(text)

    fun recordOutcome(intent: IntentEngine.Intent, success: Boolean) {
        if (success) intentSuccessCount[intent] = (intentSuccessCount[intent] ?: 0) + 1
        else intentFailCount[intent] = (intentFailCount[intent] ?: 0) + 1
        recentIntents.add(intent)
        if (recentIntents.size > 10) recentIntents.removeAt(0)
    }

    fun calibratedConfidence(intent: IntentEngine.Intent, raw: Float): Float {
        val s = intentSuccessCount[intent] ?: 0
        val f = intentFailCount[intent] ?: 0
        if (s + f < 3) return raw
        val reliability = s.toFloat() / (s + f)
        return raw * (0.5f + 0.5f * reliability)
    }

    // --- Pattern Agent: regex for structured commands ---

    private fun patternAgent(text: String): List<AgentVote> {
        val t = text.lowercase().trim()
        val votes = mutableListOf<AgentVote>()

        // Timer: "set a timer for 5 minutes", "5 minute timer", "countdown 10 seconds"
        val timerP = Regex("(?:set\\s+(?:a\\s+)?)?(?:timer|countdown)\\s+(?:for\\s+)?(\\d+)\\s*(min|sec|hour|minutes?|seconds?|hours?)")
        val timerP2 = Regex("(\\d+)\\s*(min|sec|hour|minutes?|seconds?|hours?)\\s*(?:timer|countdown)")
        val timerP3 = Regex("(?:start|begin|set)\\s+(?:a\\s+)?(?:timer|countdown)\\s+(?:for\\s+)?(\\d+)")
        for (p in listOf(timerP, timerP2, timerP3)) {
            p.find(t)?.let {
                votes.add(AgentVote("pattern", IntentEngine.Intent.SET_TIMER, 0.95f, it.value))
                return@patternAgent votes
            }
        }
        if (t.matches(Regex(".*\\b(timer|countdown)\\b.*\\d+.*")) ||
            t.matches(Regex(".*\\d+.*\\b(timer|countdown)\\b.*"))) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SET_TIMER, 0.85f))
        }

        // Alarm: "set alarm for 7:00 AM", "wake me up at 6"
        val alarmP = Regex("(?:set\\s+(?:an?\\s+)?)?alarm\\s+(?:for\\s+|at\\s+)?(\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)?)", RegexOption.IGNORE_CASE)
        val wakeP = Regex("wake\\s+(?:me\\s+)?(?:up\\s+)?(?:at\\s+)?(\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)?)", RegexOption.IGNORE_CASE)
        for (p in listOf(alarmP, wakeP)) {
            p.find(t)?.let {
                votes.add(AgentVote("pattern", IntentEngine.Intent.SET_ALARM, 0.95f, it.value))
                return@patternAgent votes
            }
        }

        // Call: "call mom", "ring dad", "dial 555-1234"
        val callP = Regex("(?:call|ring|dial|phone)\\s+(.+)")
        callP.find(t)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotEmpty() && !target.startsWith("yourself") && !target.startsWith("it")) {
                votes.add(AgentVote("pattern", IntentEngine.Intent.CALL, 0.9f, target))
            }
        }

        // SMS: "text mom hello", "message dad i'm coming", "send sms to..."
        val smsP = Regex("(?:text|message|sms)\\s+(\\w+)\\s+(.*)")
        val smsP2 = Regex("send\\s+(?:a\\s+)?(?:text|message|sms)\\s+(?:to\\s+)?(\\w+)(?:\\s+(?:saying\\s+)?(.*))?")
        for (p in listOf(smsP2, smsP)) {
            p.find(t)?.let {
                votes.add(AgentVote("pattern", IntentEngine.Intent.SEND_SMS, 0.9f, it.value))
                return@patternAgent votes
            }
        }

        // WhatsApp: "whatsapp mom hello"
        val waP = Regex("whatsapp\\s+(\\w+)(?:\\s+(.*))?")
        val waP2 = Regex("send\\s+(?:a\\s+)?whatsapp\\s+(?:to\\s+)?(\\w+)(?:\\s+(?:saying\\s+)?(.*))?")
        for (p in listOf(waP2, waP)) {
            p.find(t)?.let {
                votes.add(AgentVote("pattern", IntentEngine.Intent.SEND_WHATSAPP, 0.9f, it.value))
                return@patternAgent votes
            }
        }

        // Screen timeout: "keep screen awake for 5 minutes"
        val screenP = Regex("(?:screen|display)\\s*(?:timeout|sleep|awake|on|wake).*?(\\d+)\\s*(min|sec|hour|minutes?|seconds?|hours?)")
        val keepP = Regex("keep\\s+(?:the\\s+)?(?:screen|display)\\s+(?:awake|on)\\s+(?:for\\s+)?(\\d+)")
        for (p in listOf(screenP, keepP)) {
            p.find(t)?.let {
                votes.add(AgentVote("pattern", IntentEngine.Intent.SCREEN_TIMEOUT, 0.92f, it.value))
                return@patternAgent votes
            }
        }

        // Open app: "open [app name]"
        val openP = Regex("(?:open|launch|start|run|fire\\s+up|load|bring\\s+up|pull\\s+up)\\s+(?:the\\s+)?(?:up\\s+)?(.+?)(?:\\s+app)?$")
        openP.find(t)?.let { m ->
            val app = m.groupValues[1].trim()
            if (app.isNotEmpty() && app != "settings" && !app.contains("setting")) {
                votes.add(AgentVote("pattern", IntentEngine.Intent.OPEN_APP, 0.85f, app))
            }
        }

        // Settings: "open display settings", "go to wifi settings"
        val settingsP = Regex("(?:open|go\\s+to|show|navigate\\s+to)\\s+(?:the\\s+)?(.+?)\\s+settings")
        settingsP.find(t)?.let {
            votes.add(AgentVote("pattern", IntentEngine.Intent.OPEN_SETTINGS, 0.9f, it.groupValues[1]))
        }

        // Change name: "change your name to X", "call yourself X"
        val nameP = Regex("(?:change|rename|set)\\s+(?:your\\s+)?name\\s+(?:to\\s+)(.+)")
        val nameP2 = Regex("(?:call|rename)\\s+yourself\\s+(?:to\\s+)?(.+)")
        for (p in listOf(nameP, nameP2)) {
            p.find(t)?.let {
                votes.add(AgentVote("pattern", IntentEngine.Intent.CHANGE_NAME, 0.95f, it.groupValues[1].trim()))
                return@patternAgent votes
            }
        }

        // Navigate: "navigate to X", "directions to X"
        val navP = Regex("(?:navigate|directions|route|take\\s+me)\\s+(?:to\\s+)(.+)")
        navP.find(t)?.let {
            votes.add(AgentVote("pattern", IntentEngine.Intent.NAVIGATE, 0.9f, it.groupValues[1].trim()))
        }

        // Reminder: "remind me to X", "set a reminder to X"
        val remP = Regex("(?:remind\\s+me\\s+to|set\\s+(?:a\\s+)?reminder\\s+(?:to\\s+)?)(.+)")
        remP.find(t)?.let {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SET_REMINDER, 0.9f, it.groupValues[1].trim()))
        }

        // Math: "what's 25 times 4", "calculate 100 divided by 5"
        val mathP = Regex("(?:what's|what\\s+is|calculate|compute|how\\s+much\\s+is)\\s+(.+\\d+.+)")
        mathP.find(t)?.let { m ->
            val expr = m.groupValues[1]
            if (expr.contains(Regex("(plus|minus|times|divided|multiply|add|subtract|\\+|-|\\*|/)"))) {
                votes.add(AgentVote("pattern", IntentEngine.Intent.DO_MATH, 0.92f, expr))
            }
        }

        // Web search: "search for X", "google X"
        val searchP = Regex("(?:search\\s+(?:for\\s+|the\\s+web\\s+for\\s+)?|google\\s+|look\\s+up\\s+)(.+)")
        searchP.find(t)?.let {
            votes.add(AgentVote("pattern", IntentEngine.Intent.WEB_SEARCH, 0.85f, it.groupValues[1].trim()))
        }

        // DND
        if (t.contains("do not disturb") || t.contains("dnd")) {
            if (t.contains("off") || t.contains("disable") || t.contains("turn off")) {
                votes.add(AgentVote("pattern", IntentEngine.Intent.DND_OFF, 0.9f))
            } else {
                votes.add(AgentVote("pattern", IntentEngine.Intent.DND_ON, 0.9f))
            }
        }

        // Date
        if (t.contains("date") || (t.contains("what day") && !t.contains("timer"))) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.WHATS_DATE, 0.85f))
        }

        // Photo/selfie
        if (t.contains("selfie")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.TAKE_PHOTO, 0.9f))
        } else if ((t.contains("take") || t.contains("snap") || t.contains("click")) &&
            (t.contains("photo") || t.contains("picture") || t.contains("pic"))) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.TAKE_PHOTO, 0.88f))
        }

        // Play music: "play [song/artist]", "listen to [X]"
        val musicP = Regex("(?:play|listen\\s+to|shuffle|put\\s+on)\\s+(?:some\\s+)?(.+?)(?:\\s+(?:music|song|album))?$")
        if ((t.contains("play") || t.contains("listen") || t.contains("shuffle")) &&
            (t.contains("music") || t.contains("song") || t.contains("artist") || t.contains("album") || t.contains("playlist"))) {
            musicP.find(t)?.let {
                votes.add(AgentVote("pattern", IntentEngine.Intent.PLAY_MUSIC, 0.88f, it.groupValues[1].trim()))
            }
        }

        // Weather
        if (t.contains("weather") || t.contains("forecast") || t.contains("temperature")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.WEATHER, 0.9f))
        }

        // Email
        val emailP = Regex("(?:send|compose|write|draft)\\s+(?:an?\\s+)?(?:email|mail)(?:\\s+(?:to\\s+)?(.*))?")
        emailP.find(t)?.let {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SEND_EMAIL, 0.9f, it.groupValues[1].trim()))
        }

        // Hotspot
        if (t.contains("hotspot") || t.contains("tethering")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.HOTSPOT_TOGGLE, 0.9f))
        }

        // Dark mode
        if ((t.contains("dark") || t.contains("night")) && t.contains("mode")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.DARK_MODE, 0.9f))
        }

        // Power save / battery saver
        if (t.contains("battery saver") || t.contains("power sav") || t.contains("low power")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.POWER_SAVE, 0.9f))
        }

        // Location / GPS
        if (t.contains("gps") || (t.contains("location") && (t.contains("on") || t.contains("off") || t.contains("toggle") || t.contains("enable") || t.contains("disable")))) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.LOCATION_TOGGLE, 0.88f))
        }

        // Set volume level: "volume to 50", "set volume 80 percent"
        val volP = Regex("(?:set\\s+)?volume\\s+(?:to\\s+|at\\s+)?(\\d+)\\s*%?")
        volP.find(t)?.let {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SET_VOLUME_LEVEL, 0.92f, it.groupValues[1]))
        }

        // QR scan
        if (t.contains("qr") || t.contains("barcode") || (t.contains("scan") && t.contains("code"))) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SCAN_QR, 0.9f))
        }

        // Stopwatch
        if (t.contains("stopwatch") || t.contains("stop watch")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.STOPWATCH, 0.9f))
        }

        // Silent / vibrate mode
        if ((t.contains("silent") || t.contains("vibrate") || t.contains("vibration")) && !t.contains("call") && !t.contains("flashlight")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SILENT_MODE, 0.88f))
        }

        // Translate
        val transP = Regex("translate\\s+(.+?)(?:\\s+(?:to|into|in)\\s+(.+))?$")
        transP.find(t)?.let {
            votes.add(AgentVote("pattern", IntentEngine.Intent.TRANSLATE, 0.9f, it.value))
        }

        // Define word
        val defP = Regex("(?:define|definition\\s+of|meaning\\s+of|what\\s+does\\s+.+\\s+mean|what\\s+is\\s+the\\s+meaning)\\s*(.+)?")
        defP.find(t)?.let {
            votes.add(AgentVote("pattern", IntentEngine.Intent.DEFINE_WORD, 0.88f, it.groupValues[1].trim()))
        }

        // Record video
        if ((t.contains("record") || t.contains("film") || t.contains("shoot")) && t.contains("video")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.RECORD_VIDEO, 0.9f))
        }

        // Scroll
        if (t.contains("scroll down") || t.contains("swipe up")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SCROLL_DOWN, 0.92f))
        }
        if (t.contains("scroll up") || t.contains("swipe down")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SCROLL_UP, 0.92f))
        }

        // Clipboard
        if (t.contains("clipboard") || t.contains("what did i copy") || t.contains("copied") || t.contains("paste")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.CLIPBOARD_READ, 0.88f))
        }

        // Currency convert
        val curP = Regex("(?:convert|how\\s+much\\s+is)\\s+(\\d+\\.?\\d*)\\s*(dollar|euro|yen|pound|rupee|won|peso|franc|ringgit|baht)s?\\s+(?:to|in|into)\\s+(\\w+)")
        curP.find(t)?.let {
            votes.add(AgentVote("pattern", IntentEngine.Intent.CURRENCY_CONVERT, 0.9f, it.value))
        }

        // Unit convert
        val unitP = Regex("(?:convert|how\\s+many)\\s+(\\d+\\.?\\d*)\\s*(miles?|km|kilometers?|fahrenheit|celsius|inches?|cm|feet|ft|meters?|pounds?|lbs?|kg|oz|grams?|liters?|gallons?)\\s+(?:to|in|into)\\s+(\\w+)")
        unitP.find(t)?.let {
            votes.add(AgentVote("pattern", IntentEngine.Intent.UNIT_CONVERT, 0.92f, it.value))
        }

        // Find phone
        if ((t.contains("find") || t.contains("where") || t.contains("locate") || t.contains("lost")) &&
            (t.contains("phone") || t.contains("device"))) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.FIND_PHONE, 0.9f))
        }

        // Lock screen
        if (t.contains("lock") && (t.contains("screen") || t.contains("phone") || t.contains("device"))) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.LOCK_SCREEN, 0.9f))
        }

        // App info / uninstall
        val appInfoP = Regex("(?:app\\s+info|info\\s+(?:about|for|on)|uninstall|details\\s+(?:about|for))\\s+(.+)")
        appInfoP.find(t)?.let {
            votes.add(AgentVote("pattern", IntentEngine.Intent.APP_INFO, 0.9f, it.groupValues[1].trim()))
        }

        // Cast / mirror screen
        if (t.contains("cast") || t.contains("mirror") || t.contains("chromecast")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.CAST_SCREEN, 0.9f))
        }

        // Font size
        if ((t.contains("font") || t.contains("text")) && (t.contains("bigger") || t.contains("larger") || t.contains("increase"))) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.FONT_SIZE_UP, 0.9f))
        }
        if ((t.contains("font") || t.contains("text")) && (t.contains("smaller") || t.contains("decrease") || t.contains("tiny"))) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.FONT_SIZE_DOWN, 0.9f))
        }

        // File manager / downloads
        if (t.contains("file manager") || t.contains("my files") || t.contains("downloads") || t.contains("documents")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.OPEN_FILE_MANAGER, 0.88f))
        }

        // Quick settings
        if (t.contains("quick settings") || t.contains("quick toggles") || t.contains("toggle panel")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.QUICK_SETTINGS, 0.9f))
        }

        // Notification panel
        if (t.contains("notification panel") || t.contains("notification shade") || t.contains("pull down notifications") || t.contains("status bar")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.NOTIFICATION_PANEL, 0.9f))
        }

        // Open browser
        if (t.contains("open browser") || t.contains("open chrome") || t.contains("open internet") || t.contains("launch browser")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.OPEN_BROWSER, 0.9f))
        }
        // Open gallery
        if (t.contains("open gallery") || t.contains("open photos") || t.contains("show my photos") || t.contains("show pictures") || t.contains("photo album")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.OPEN_GALLERY, 0.9f))
        }
        // Open contacts
        if (t.contains("open contacts") || t.contains("show contacts") || t.contains("address book") || t.contains("phone book")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.OPEN_CONTACTS, 0.9f))
        }
        // Open calendar
        if (t.contains("open calendar") || t.contains("show calendar") || t.contains("my schedule") || t.contains("show agenda")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.OPEN_CALENDAR, 0.88f))
        }
        // Create event
        if (Regex("(create|add|new|schedule).*(event|meeting|appointment)").containsMatchIn(t)) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.CREATE_EVENT, 0.88f))
        }
        // Open maps
        if (t.contains("open maps") || t.contains("open map") || t.contains("show map") || t.contains("launch maps")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.OPEN_MAPS, 0.9f))
        }
        // Open YouTube
        if (t.contains("open youtube") || t.contains("launch youtube") || t.contains("go to youtube")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.OPEN_YOUTUBE, 0.92f))
        }
        // Screen record
        if (Regex("(record|capture).*(screen)").containsMatchIn(t) || t.contains("screen record") || t.contains("screen capture")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SCREEN_RECORD, 0.88f))
        }
        // Set wallpaper
        if (t.contains("wallpaper") || t.contains("change background") || t.contains("home screen background")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SET_WALLPAPER, 0.88f))
        }
        // Set brightness level
        if (Regex("(brightness|bright).*(\\d+)").containsMatchIn(t) || Regex("(set|change).*brightness").containsMatchIn(t)) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SET_BRIGHTNESS_LEVEL, 0.87f))
        }
        // Split screen
        if (t.contains("split screen") || t.contains("multi window") || t.contains("multitask") || t.contains("two apps")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SPLIT_SCREEN, 0.9f))
        }
        // NFC
        if (t.contains("nfc") || t.contains("contactless") || t.contains("tap to pay")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.NFC_SETTINGS, 0.9f))
        }
        // Check storage
        if (Regex("(check|how much|show).*(storage|space|memory)").containsMatchIn(t) || t.contains("free space") || t.contains("storage left")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.CHECK_STORAGE, 0.88f))
        }
        // Data usage
        if (t.contains("data usage") || t.contains("mobile data") || t.contains("how much data") || t.contains("cellular usage")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.DATA_USAGE, 0.88f))
        }
        // Speed test
        if (t.contains("speed test") || t.contains("internet speed") || t.contains("test my connection") || t.contains("how fast")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SPEED_TEST, 0.88f))
        }
        // What's my name
        if (Regex("what.*(your|my).*name").containsMatchIn(t) || t.contains("who are you") || t.contains("what do i call you")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.WHATS_MY_NAME, 0.9f))
        }
        // Create note
        if (Regex("(create|make|write|take).*(note|memo)").containsMatchIn(t) || t.contains("jot down") || t.contains("note to self")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.CREATE_NOTE, 0.88f))
        }
        // Share text
        if (Regex("share.*(text|this|clipboard)").containsMatchIn(t) || t.contains("send this to")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SHARE_TEXT, 0.85f))
        }
        // Read screen
        if (t.contains("read screen") || t.contains("read aloud") || t.contains("read out loud") || t.contains("speak screen")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.READ_SCREEN, 0.88f))
        }
        // Spell word
        if (Regex("spell \\w+").containsMatchIn(t) || t.contains("how do you spell") || t.contains("spelling of")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.SPELL_WORD, 0.9f))
        }
        // Random number
        if (t.contains("random number") || t.contains("pick a number") || t.contains("generate number")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.RANDOM_NUMBER, 0.92f))
        }
        // Flip coin
        if (t.contains("flip a coin") || t.contains("flip coin") || t.contains("toss a coin") || t.contains("heads or tails")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.FLIP_COIN, 0.92f))
        }
        // Roll dice
        if (t.contains("roll a dice") || t.contains("roll dice") || t.contains("roll a die") || t.contains("throw dice")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.ROLL_DICE, 0.92f))
        }
        // Tell joke
        if (t.contains("tell me a joke") || t.contains("say something funny") || t.contains("make me laugh") || t.contains("tell joke")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.TELL_JOKE, 0.9f))
        }
        // Repeat
        if (t == "repeat" || t == "again" || t == "say that again" || t.contains("repeat that") || t.contains("one more time")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.REPEAT_LAST, 0.9f))
        }
        // Goodbye
        if (t == "bye" || t == "goodbye" || t.contains("good night") || t.contains("see you later") || t == "i'm done" || t == "exit" || t == "quit") {
            votes.add(AgentVote("pattern", IntentEngine.Intent.GOODBYE, 0.9f))
        }
        // Good morning
        if (t.contains("good morning") || t.contains("good afternoon") || t.contains("good evening") || t == "hello" || t == "hi" || t == "hey") {
            votes.add(AgentVote("pattern", IntentEngine.Intent.GOOD_MORNING, 0.85f))
        }
        // Compliment
        if (t.contains("thank you") || t.contains("thanks") || t.contains("you're awesome") || t.contains("great job") || t.contains("good job") || t.contains("well done")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.COMPLIMENT, 0.88f))
        }
        // Clear recent
        if (Regex("(clear|close).*(recent|all apps)").containsMatchIn(t)) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.CLEAR_RECENT, 0.88f))
        }
        // Restart phone
        if (t.contains("restart") || t.contains("reboot") || t.contains("shut down") || t.contains("power off") || t.contains("turn off phone")) {
            votes.add(AgentVote("pattern", IntentEngine.Intent.RESTART_PHONE, 0.88f))
        }

        return votes
    }

    // --- Fuzzy Agent: handles misheard / misspelled words ---

    private val fuzzyMap = mapOf(
        "flashlight" to listOf("flashligh", "fleshlight", "flashlite", "flash light", "flashligt"),
        "bluetooth" to listOf("blutooth", "bluetoth", "blue tooth", "blootooth", "bluethooth"),
        "screenshot" to listOf("screen shot", "screenshoot", "screensjot", "screencapture"),
        "brightness" to listOf("brightnes", "brighness", "brigtness", "brightnees"),
        "notifications" to listOf("notifcations", "notificatons", "notfications", "notificaitons"),
        "volume" to listOf("volum", "volumne", "valume", "volme"),
        "timer" to listOf("tmer", "timmer", "taimer"),
        "alarm" to listOf("alaram", "alrm", "allarm"),
        "whatsapp" to listOf("whats app", "watsapp", "whatsap", "whatapp", "watsap"),
        "settings" to listOf("setings", "settins", "settngs", "settigs"),
        "previous" to listOf("previus", "previuos", "previos", "previouse"),
        "navigate" to listOf("navigat", "navigte", "naviage"),
        "calendar" to listOf("calender", "calander", "calandar"),
        "calculator" to listOf("calculater", "calcualtor", "calcultor"),
        "instagram" to listOf("insagram", "instagrm", "instgram"),
    )

    private val intentKeywords = mapOf(
        IntentEngine.Intent.FLASHLIGHT_ON to setOf("flashlight", "torch", "light", "flash"),
        IntentEngine.Intent.FLASHLIGHT_OFF to setOf("flashlight", "torch", "light", "flash"),
        IntentEngine.Intent.BLUETOOTH_SETTINGS to setOf("bluetooth", "pair", "pairing"),
        IntentEngine.Intent.SCREENSHOT to setOf("screenshot", "screen", "capture", "snap"),
        IntentEngine.Intent.BRIGHTNESS_UP to setOf("brightness", "brighter", "brighten"),
        IntentEngine.Intent.BRIGHTNESS_DOWN to setOf("brightness", "dimmer", "dim", "darker"),
        IntentEngine.Intent.READ_NOTIFICATIONS to setOf("notifications", "alerts", "notification"),
        IntentEngine.Intent.VOLUME_UP to setOf("volume", "louder", "loud"),
        IntentEngine.Intent.VOLUME_DOWN to setOf("volume", "quieter", "quiet", "softer"),
        IntentEngine.Intent.VOLUME_MUTE to setOf("mute", "silence", "silent"),
        IntentEngine.Intent.SET_TIMER to setOf("timer", "countdown"),
        IntentEngine.Intent.SET_ALARM to setOf("alarm", "wake"),
        IntentEngine.Intent.SEND_WHATSAPP to setOf("whatsapp"),
        IntentEngine.Intent.MEDIA_PREVIOUS to setOf("previous", "rewind"),
    )

    private fun fuzzyAgent(text: String): List<AgentVote> {
        val words = text.lowercase().split(Regex("\\s+"))
        val votes = mutableListOf<AgentVote>()

        for (word in words) {
            for ((correct, typos) in fuzzyMap) {
                val matched = word == correct || word in typos || editDistance(word, correct) <= 2
                if (matched && word != correct) {
                    for ((intent, keywords) in intentKeywords) {
                        if (correct in keywords) {
                            val onOff = if (intent == IntentEngine.Intent.FLASHLIGHT_ON || intent == IntentEngine.Intent.BRIGHTNESS_UP) {
                                words.any { it in setOf("on", "enable", "turn", "activate", "up", "brighter", "brighten") }
                            } else if (intent == IntentEngine.Intent.FLASHLIGHT_OFF || intent == IntentEngine.Intent.BRIGHTNESS_DOWN) {
                                words.any { it in setOf("off", "disable", "deactivate", "down", "dim", "dimmer", "darker") }
                            } else true

                            if (onOff) votes.add(AgentVote("fuzzy", intent, 0.7f))
                        }
                    }
                }
            }
        }
        return votes
    }

    private fun editDistance(a: String, b: String): Int {
        if (a.length > 15 || b.length > 15) return 100
        val dp = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) dp[i][0] = i
        for (j in 0..b.length) dp[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            dp[i][j] = min(
                min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                dp[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1,
            )
        }
        return dp[a.length][b.length]
    }

    // --- Context Agent: boosts follow-up commands ---

    private fun contextAgent(text: String): List<AgentVote> {
        if (recentIntents.isEmpty()) return emptyList()
        val last = recentIntents.last()
        val t = text.lowercase()
        val votes = mutableListOf<AgentVote>()

        // "again" or "one more time" repeats last
        if (t.contains("again") || t.contains("one more") || t.contains("repeat") || t.contains("do it again")) {
            votes.add(AgentVote("context", last, 0.8f))
            return votes
        }

        // After media play → "next", "skip", "pause", "stop" get boosted
        if (last in setOf(IntentEngine.Intent.MEDIA_PLAY, IntentEngine.Intent.MEDIA_NEXT, IntentEngine.Intent.MEDIA_PREVIOUS)) {
            if (t in setOf("next", "skip", "forward")) votes.add(AgentVote("context", IntentEngine.Intent.MEDIA_NEXT, 0.75f))
            if (t in setOf("stop", "pause", "halt")) votes.add(AgentVote("context", IntentEngine.Intent.MEDIA_PAUSE, 0.75f))
            if (t in setOf("back", "previous", "rewind")) votes.add(AgentVote("context", IntentEngine.Intent.MEDIA_PREVIOUS, 0.75f))
        }

        // After volume up → "more" means volume up again
        if (last == IntentEngine.Intent.VOLUME_UP && t in setOf("more", "again", "louder", "up")) {
            votes.add(AgentVote("context", IntentEngine.Intent.VOLUME_UP, 0.85f))
        }
        if (last == IntentEngine.Intent.VOLUME_DOWN && t in setOf("more", "again", "lower", "down")) {
            votes.add(AgentVote("context", IntentEngine.Intent.VOLUME_DOWN, 0.85f))
        }

        // After brightness up → "more" means brightness up again
        if (last == IntentEngine.Intent.BRIGHTNESS_UP && t in setOf("more", "again", "brighter")) {
            votes.add(AgentVote("context", IntentEngine.Intent.BRIGHTNESS_UP, 0.85f))
        }
        if (last == IntentEngine.Intent.BRIGHTNESS_DOWN && t in setOf("more", "again", "dimmer")) {
            votes.add(AgentVote("context", IntentEngine.Intent.BRIGHTNESS_DOWN, 0.85f))
        }

        // After flashlight on → "off" / "turn it off" is flashlight off
        if (last == IntentEngine.Intent.FLASHLIGHT_ON && (t.contains("off") || t.contains("turn it"))) {
            votes.add(AgentVote("context", IntentEngine.Intent.FLASHLIGHT_OFF, 0.85f))
        }
        if (last == IntentEngine.Intent.FLASHLIGHT_OFF && (t.contains("on") || t.contains("turn it"))) {
            votes.add(AgentVote("context", IntentEngine.Intent.FLASHLIGHT_ON, 0.85f))
        }

        return votes
    }

    // --- Sequence Agent: splits compound commands ---

    private val splitters = listOf(" and then ", " and also ", " and ", " then ", " also ", " after that ")

    private fun sequenceAgent(text: String): List<String> {
        val t = text.lowercase()
        for (splitter in splitters) {
            if (t.contains(splitter)) {
                val parts = t.split(splitter).map { it.trim() }.filter { it.isNotBlank() }
                if (parts.size >= 2) return parts
            }
        }
        return listOf(text)
    }
}
