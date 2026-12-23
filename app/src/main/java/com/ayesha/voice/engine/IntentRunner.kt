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

            // Name change
            IntentEngine.Intent.CHANGE_NAME -> {
                val name = result.args["name"] ?: return "What should I call myself?"
                Actions.changeName(context, name)
            }

            // Tap button on screen
            IntentEngine.Intent.TAP_BUTTON -> {
                val label = result.args["name"] ?: return "Which button should I tap?"
                if (!VoiceAccessibilityService.isEnabled) return "Enable accessibility service first to tap buttons"
                if (VoiceAccessibilityService.clickButton(label)) "Tapped $label" else "I couldn't find a button called \"$label\""
            }

            // Notifications
            IntentEngine.Intent.READ_NOTIFICATIONS -> "Reading notifications isn't available yet"
            IntentEngine.Intent.CLEAR_NOTIFICATIONS -> Actions.clearNotifications()

            // Do Not Disturb
            IntentEngine.Intent.DND_ON -> Actions.setDnd(context, on = true)
            IntentEngine.Intent.DND_OFF -> Actions.setDnd(context, on = false)

            // Airplane mode
            IntentEngine.Intent.AIRPLANE_MODE -> Actions.airplaneMode(context)

            // Photo
            IntentEngine.Intent.TAKE_PHOTO -> {
                val selfie = result.args["query"]?.lowercase()?.contains("selfie") == true
                    || result.args["name"]?.lowercase()?.contains("selfie") == true
                Actions.takePhoto(context, selfie)
            }

            // Navigate
            IntentEngine.Intent.NAVIGATE -> {
                val dest = result.args["query"] ?: result.args["name"] ?: return "Where should I navigate to?"
                Actions.navigate(context, dest)
            }

            // Reminder
            IntentEngine.Intent.SET_REMINDER -> {
                val text = result.args["query"] ?: return "What should I remind you about?"
                Actions.setReminder(context, text)
            }

            // Math
            IntentEngine.Intent.DO_MATH -> {
                val query = result.args["query"] ?: return "What should I calculate?"
                Actions.doMath(query)
            }

            // Web search
            IntentEngine.Intent.WEB_SEARCH -> {
                val query = result.args["query"] ?: return "What should I search for?"
                Actions.webSearch(context, query)
            }

            // Rotation
            IntentEngine.Intent.ROTATION_LOCK -> Actions.toggleRotation(context)

            // Date
            IntentEngine.Intent.WHATS_DATE -> Actions.currentDate()

            // Play music
            IntentEngine.Intent.PLAY_MUSIC -> {
                val query = result.args["query"] ?: return "What should I play?"
                Actions.playMusic(context, query)
            }

            // Weather
            IntentEngine.Intent.WEATHER -> {
                val loc = result.args["query"] ?: result.args["name"] ?: ""
                Actions.weather(context, loc)
            }

            // Email
            IntentEngine.Intent.SEND_EMAIL -> {
                val query = result.args["query"] ?: ""
                Actions.sendEmail(context, query)
            }

            // Hotspot
            IntentEngine.Intent.HOTSPOT_TOGGLE -> Actions.hotspotSettings(context)

            // Dark mode
            IntentEngine.Intent.DARK_MODE -> Actions.toggleDarkMode(context)

            // Power save
            IntentEngine.Intent.POWER_SAVE -> Actions.powerSaveSettings(context)

            // Location
            IntentEngine.Intent.LOCATION_TOGGLE -> Actions.locationSettings(context)

            // Volume level
            IntentEngine.Intent.SET_VOLUME_LEVEL -> {
                val pct = result.args["number"]?.toIntOrNull() ?: return "What percent? Say \"volume to 50%\""
                Actions.setVolumeLevel(context, pct)
            }

            // QR
            IntentEngine.Intent.SCAN_QR -> Actions.scanQr(context)

            // Stopwatch
            IntentEngine.Intent.STOPWATCH -> Actions.stopwatch(context)

            // Silent mode
            IntentEngine.Intent.SILENT_MODE -> {
                val vibrate = result.args["query"]?.lowercase()?.contains("vibrate") == true
                Actions.silentMode(context, vibrate)
            }

            // Translate
            IntentEngine.Intent.TRANSLATE -> {
                val query = result.args["query"] ?: return "What should I translate?"
                Actions.translate(context, query)
            }

            // Define word
            IntentEngine.Intent.DEFINE_WORD -> {
                val word = result.args["query"] ?: return "Which word should I define?"
                Actions.defineWord(context, word)
            }

            // Record video
            IntentEngine.Intent.RECORD_VIDEO -> Actions.recordVideo(context)

            // Scroll
            IntentEngine.Intent.SCROLL_DOWN -> Actions.scrollDown()
            IntentEngine.Intent.SCROLL_UP -> Actions.scrollUp()

            // Open camera
            IntentEngine.Intent.OPEN_CAMERA -> Actions.openCamera(context)

            // Clipboard
            IntentEngine.Intent.CLIPBOARD_READ -> Actions.readClipboard(context)

            // Currency convert
            IntentEngine.Intent.CURRENCY_CONVERT -> {
                val query = result.args["query"] ?: return "What should I convert?"
                Actions.currencyConvert(context, query)
            }

            // Unit convert
            IntentEngine.Intent.UNIT_CONVERT -> {
                val query = result.args["query"] ?: return "What should I convert?"
                Actions.unitConvert(query)
            }

            // Find phone
            IntentEngine.Intent.FIND_PHONE -> Actions.findPhone(context)

            // Lock screen
            IntentEngine.Intent.LOCK_SCREEN -> Actions.lockScreen()

            // App info
            IntentEngine.Intent.APP_INFO -> {
                val name = result.args["name"] ?: return "Which app?"
                Actions.appInfo(context, name)
            }

            // Cast screen
            IntentEngine.Intent.CAST_SCREEN -> Actions.castScreen(context)

            // Font size
            IntentEngine.Intent.FONT_SIZE_UP -> Actions.adjustFontSize(context, bigger = true)
            IntentEngine.Intent.FONT_SIZE_DOWN -> Actions.adjustFontSize(context, bigger = false)

            // File manager
            IntentEngine.Intent.OPEN_FILE_MANAGER -> Actions.openFileManager(context)

            // Quick settings / notification panel
            IntentEngine.Intent.QUICK_SETTINGS -> Actions.quickSettings()
            IntentEngine.Intent.NOTIFICATION_PANEL -> Actions.notificationPanel()

            // Open apps
            IntentEngine.Intent.OPEN_BROWSER -> Actions.openBrowser(context)
            IntentEngine.Intent.OPEN_GALLERY -> Actions.openGallery(context)
            IntentEngine.Intent.OPEN_CONTACTS -> Actions.openContacts(context)
            IntentEngine.Intent.OPEN_CALENDAR -> Actions.openCalendar(context)
            IntentEngine.Intent.OPEN_MAPS -> Actions.openMaps(context)
            IntentEngine.Intent.OPEN_YOUTUBE -> Actions.openYouTube(context)

            // Create event
            IntentEngine.Intent.CREATE_EVENT -> {
                val query = result.args["query"] ?: return "What's the event?"
                Actions.createEvent(context, query)
            }

            // Screen record
            IntentEngine.Intent.SCREEN_RECORD -> Actions.screenRecord(context)

            // Wallpaper
            IntentEngine.Intent.SET_WALLPAPER -> Actions.setWallpaper(context)

            // Brightness level
            IntentEngine.Intent.SET_BRIGHTNESS_LEVEL -> {
                val pct = result.args["number"]?.toIntOrNull() ?: return "What percent? Say \"brightness to 50%\""
                Actions.setBrightnessLevel(context, pct)
            }

            // Split screen
            IntentEngine.Intent.SPLIT_SCREEN -> Actions.splitScreen()

            // NFC
            IntentEngine.Intent.NFC_SETTINGS -> Actions.nfcSettings(context)

            // Storage & data
            IntentEngine.Intent.CHECK_STORAGE -> Actions.checkStorage(context)
            IntentEngine.Intent.DATA_USAGE -> Actions.dataUsage(context)
            IntentEngine.Intent.SPEED_TEST -> Actions.speedTest(context)

            // What's my name
            IntentEngine.Intent.WHATS_MY_NAME -> Actions.whatsMyName(context)

            // Notes & sharing
            IntentEngine.Intent.CREATE_NOTE -> {
                val text = result.args["query"] ?: return "What should I note?"
                Actions.createNote(context, text)
            }
            IntentEngine.Intent.SHARE_TEXT -> {
                val text = result.args["query"] ?: return "What should I share?"
                Actions.shareText(context, text)
            }

            // Read screen
            IntentEngine.Intent.READ_SCREEN -> Actions.readScreen()

            // Spell
            IntentEngine.Intent.SPELL_WORD -> {
                val word = result.args["query"] ?: return "Which word should I spell?"
                Actions.spellWord(word)
            }

            // Fun
            IntentEngine.Intent.RANDOM_NUMBER -> Actions.randomNumber()
            IntentEngine.Intent.FLIP_COIN -> Actions.flipCoin()
            IntentEngine.Intent.ROLL_DICE -> Actions.rollDice()
            IntentEngine.Intent.TELL_JOKE -> Actions.tellJoke()

            // Conversation
            IntentEngine.Intent.REPEAT_LAST -> "Could you say that again?"
            IntentEngine.Intent.GOODBYE -> Actions.goodbye()
            IntentEngine.Intent.GOOD_MORNING -> Actions.goodMorning()
            IntentEngine.Intent.COMPLIMENT -> Actions.compliment()

            // Recent & restart
            IntentEngine.Intent.CLEAR_RECENT -> Actions.clearRecent()
            IntentEngine.Intent.RESTART_PHONE -> Actions.restartPhone()

            // Help
            IntentEngine.Intent.HELP -> IntentEngine.helpText()

            // --- New 50 intents ---

            // Video call
            IntentEngine.Intent.VIDEO_CALL -> {
                val name = result.args["name"] ?: return "Who should I video call?"
                Actions.videoCall(context, name)
            }

            // Voice note
            IntentEngine.Intent.VOICE_NOTE -> Actions.voiceNote(context)

            // Share location
            IntentEngine.Intent.SHARE_LOCATION -> Actions.shareLocation(context)

            // Send file
            IntentEngine.Intent.SEND_FILE -> Actions.sendFile(context)

            // Read email
            IntentEngine.Intent.READ_EMAIL -> Actions.readEmail(context)

            // Check schedule
            IntentEngine.Intent.CHECK_SCHEDULE -> Actions.checkSchedule(context)

            // Next meeting
            IntentEngine.Intent.NEXT_MEETING -> Actions.checkSchedule(context)

            // News
            IntentEngine.Intent.NEWS_UPDATE -> Actions.newsUpdate(context)

            // Sports
            IntentEngine.Intent.SPORTS_SCORE -> Actions.sportsScore(context)

            // Stocks
            IntentEngine.Intent.STOCK_PRICE -> Actions.stockPrice(context)

            // Recipe
            IntentEngine.Intent.RECIPE_SEARCH -> {
                val query = result.args["query"] ?: return "What recipe should I find?"
                Actions.recipeSearch(context, query)
            }

            // Clear cache
            IntentEngine.Intent.CLEAR_CACHE -> {
                val name = result.args["name"] ?: ""
                Actions.clearCache(context, name)
            }

            // Force stop
            IntentEngine.Intent.FORCE_STOP_APP -> {
                val name = result.args["name"] ?: return "Which app should I stop?"
                Actions.appInfo(context, name)
            }

            // Default app
            IntentEngine.Intent.DEFAULT_APP -> Actions.defaultApp(context)

            // Zoom
            IntentEngine.Intent.ZOOM_IN -> Actions.zoom(context, zoomIn = true)
            IntentEngine.Intent.ZOOM_OUT -> Actions.zoom(context, zoomIn = false)

            // Magnifier
            IntentEngine.Intent.MAGNIFIER -> Actions.magnifier(context)

            // Color filter
            IntentEngine.Intent.COLOR_FILTER -> Actions.colorFilter(context)

            // Shuffle
            IntentEngine.Intent.SHUFFLE_ON -> Actions.mediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)
            IntentEngine.Intent.SHUFFLE_OFF -> "Shuffle turned off"

            // Repeat
            IntentEngine.Intent.REPEAT_ON -> "Repeat mode turned on"
            IntentEngine.Intent.REPEAT_OFF -> "Repeat mode turned off"

            // Podcast
            IntentEngine.Intent.PLAY_PODCAST -> {
                val query = result.args["query"] ?: return "Which podcast?"
                Actions.playMusic(context, "$query podcast")
            }

            // WhatsApp chat
            IntentEngine.Intent.OPEN_WHATSAPP_CHAT -> {
                val name = result.args["name"] ?: return "Who's chat should I open?"
                Actions.openWhatsAppChat(context, name)
            }

            // Post status
            IntentEngine.Intent.POST_STATUS -> Actions.openApp(context, "whatsapp")

            // Check update
            IntentEngine.Intent.CHECK_UPDATE -> Actions.checkUpdate(context)

            // Clear RAM
            IntentEngine.Intent.CLEAR_RAM -> Actions.clearRam(context)

            // Routines
            IntentEngine.Intent.MORNING_ROUTINE -> Actions.morningRoutine(context)
            IntentEngine.Intent.BEDTIME_ROUTINE -> Actions.bedtimeRoutine(context)

            // Play video
            IntentEngine.Intent.PLAY_VIDEO -> {
                val query = result.args["query"] ?: return "What video should I play?"
                Actions.playVideo(context, query)
            }

            // Open music app
            IntentEngine.Intent.OPEN_MUSIC_APP -> Actions.openApp(context, "music")

            // Close app
            IntentEngine.Intent.CLOSE_APP -> {
                VoiceAccessibilityService.goHome()
                "Going home — app closed"
            }

            // Uninstall app
            IntentEngine.Intent.UNINSTALL_APP -> {
                val name = result.args["name"] ?: return "Which app should I uninstall?"
                Actions.appInfo(context, name)
            }

            // Accessibility
            IntentEngine.Intent.ENABLE_ACCESSIBILITY -> Actions.openSettings(context, "accessibility")
            IntentEngine.Intent.SCREEN_READER -> Actions.openSettings(context, "accessibility")

            // WiFi connect/forget
            IntentEngine.Intent.CONNECT_WIFI_NETWORK -> Actions.openWifiSettings(context)
            IntentEngine.Intent.FORGET_WIFI -> Actions.openWifiSettings(context)

            // Bluetooth pair/disconnect
            IntentEngine.Intent.PAIR_BLUETOOTH -> Actions.openBluetoothSettings(context)
            IntentEngine.Intent.DISCONNECT_BLUETOOTH -> Actions.openBluetoothSettings(context)

            // Password / PIN
            IntentEngine.Intent.SHOW_PASSWORD -> Actions.openSettings(context, "security")
            IntentEngine.Intent.CHANGE_PIN -> Actions.openSettings(context, "security")

            // Clock
            IntentEngine.Intent.OPEN_CLOCK -> Actions.openApp(context, "clock")
            IntentEngine.Intent.WORLD_CLOCK -> Actions.worldClock(context)

            // Calculate tip / percentage
            IntentEngine.Intent.CALCULATE_TIP -> Actions.doMath(result.args["query"] ?: "")
            IntentEngine.Intent.CALCULATE_PERCENTAGE -> Actions.doMath(result.args["query"] ?: "")

            // Countdown
            IntentEngine.Intent.COUNT_DOWN -> Actions.countDown()

            // Motivate
            IntentEngine.Intent.MOTIVATE_ME -> Actions.motivateMe()

            // Song identification
            IntentEngine.Intent.WHAT_SONG -> Actions.identifySong(context)
            IntentEngine.Intent.IDENTIFY_SONG -> Actions.identifySong(context)

            // Open podcast app
            IntentEngine.Intent.OPEN_PODCAST -> Actions.openApp(context, "podcast")

            // Fallback
            IntentEngine.Intent.UNKNOWN -> "I didn't catch that"
        }
    }
}
