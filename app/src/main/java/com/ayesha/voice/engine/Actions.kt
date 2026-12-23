package com.ayesha.voice.engine

import android.app.NotificationManager
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.app.SearchManager
import android.app.UiModeManager
import android.content.ClipboardManager
import android.content.res.Configuration
import android.media.RingtoneManager
import android.provider.MediaStore
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Runs commands on the phone. Each function returns a spoken response string.
 * All calls are fire-and-forget; nothing blocks the main thread long.
 */
object Actions {

    // ── Apps ──────────────────────────────────────────────────────────────────

    fun openApp(context: Context, name: String): String {
        val pm = context.packageManager
        val lower = name.lowercase()
        val resolved = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            PackageManager.MATCH_ALL,
        ).firstOrNull { it.loadLabel(pm).toString().lowercase().contains(lower) }
        if (resolved != null) {
            val launch = pm.getLaunchIntentForPackage(resolved.activityInfo.packageName)
            if (launch != null) {
                context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening ${resolved.loadLabel(pm)}"
            }
        }
        return "I couldn't find an app called \"$name\""
    }

    // ── Calls ─────────────────────────────────────────────────────────────────

    fun call(context: Context, name: String): String {
        val number = lookupContact(context.contentResolver, name)
        if (number != null) {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(intent)
                "Calling $name"
            } catch (_: SecurityException) {
                "I need the phone permission to make calls"
            }
        }
        return "I couldn't find \"$name\" in your contacts"
    }

    private fun lookupContact(cr: ContentResolver, name: String): String? {
        val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(name))
        cr.query(uri, arrayOf(ContactsContract.Contacts._ID), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val id = c.getString(0)
                cr.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                    arrayOf(id), null,
                )?.use { p -> if (p.moveToFirst()) return p.getString(0) }
            }
        }
        return null
    }

    // ── Flashlight ────────────────────────────────────────────────────────────

    fun flashlight(context: Context, on: Boolean): String {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull() ?: return "No camera found"
        cm.setTorchMode(id, on)
        return if (on) "Flashlight on" else "Flashlight off"
    }

    // ── Media ─────────────────────────────────────────────────────────────────

    fun mediaKey(context: Context, keyCode: Int): String {
        val am = context.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, keyCode))
        return when (keyCode) {
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> "Playing"
            android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> "Paused"
            android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> "Next track"
            android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "Previous track"
            else -> "Done"
        }
    }

    // ── Volume ────────────────────────────────────────────────────────────────

    fun volumeUp(context: Context): String {
        val am = context.getSystemService(AudioManager::class.java)
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
        return "Volume up"
    }

    fun volumeDown(context: Context): String {
        val am = context.getSystemService(AudioManager::class.java)
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        return "Volume down"
    }

    fun mute(context: Context): String {
        val am = context.getSystemService(AudioManager::class.java)
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
        return "Muted"
    }

    // ── Brightness ────────────────────────────────────────────────────────────

    fun brightnessUp(context: Context): String = adjustBrightness(context, 30)
    fun brightnessDown(context: Context): String = adjustBrightness(context, -30)

    private fun adjustBrightness(context: Context, delta: Int): String {
        if (!Settings.System.canWrite(context)) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return "Grant the \"Modify system settings\" permission first"
        }
        val current = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        val next = (current + delta).coerceIn(10, 255)
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, next)
        return if (delta > 0) "Brighter" else "Dimmer"
    }

    // ── Timer ─────────────────────────────────────────────────────────────────

    fun setTimer(context: Context, amount: Int, unit: String): String {
        val seconds = when {
            unit.startsWith("hour") || unit.startsWith("hr") -> amount * 3600
            unit.startsWith("min") -> amount * 60
            else -> amount
        }
        val baseIntent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Vox timer")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        // Try implicit intent first
        val resolved = baseIntent.resolveActivity(context.packageManager)
        if (resolved != null) {
            return try {
                context.startActivity(baseIntent)
                "Timer set for $amount $unit"
            } catch (_: Exception) { "" }
                .ifEmpty { tryTimerPackages(context, seconds, amount, unit) }
        }
        return tryTimerPackages(context, seconds, amount, unit)
    }

    private fun tryTimerPackages(context: Context, seconds: Int, amount: Int, unit: String): String {
        // Try explicit component intents for known clock apps
        val components = listOf(
            "com.android.deskclock" to "com.android.deskclock.HandleSetAlarmApiCalls",
            "com.google.android.deskclock" to "com.google.android.deskclock.HandleSetAlarmApiCalls",
            "com.sec.android.app.clockpackage" to "com.sec.android.app.clockpackage.timer.TimerActivity",
        )
        for ((pkg, cls) in components) {
            try {
                val intent = Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, "Vox timer")
                    .setComponent(ComponentName(pkg, cls))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return "Timer set for $amount $unit"
            } catch (_: Exception) { /* try next */ }
        }
        // Package-only fallback
        for (pkg in listOf("com.android.deskclock", "com.google.android.deskclock", "com.sec.android.app.clockpackage")) {
            try {
                val intent = Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    .setPackage(pkg)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return "Timer set for $amount $unit"
            } catch (_: Exception) { /* try next */ }
        }
        // Last resort: open clock app manually
        return try {
            val clockIntent = context.packageManager.getLaunchIntentForPackage("com.android.deskclock")
                ?: context.packageManager.getLaunchIntentForPackage("com.google.android.deskclock")
            if (clockIntent != null) {
                context.startActivity(clockIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opening clock — set a ${amount}-${unit} timer manually"
            } else {
                "Couldn't set a timer — no clock app found"
            }
        } catch (_: Exception) {
            "Couldn't set a timer — no clock app found"
        }
    }

    fun setAlarm(context: Context, query: String): String {
        // Try to parse "7:30 AM" or "7 30" from the query
        val timeMatch = Regex("(\\d{1,2})[:\\s]?(\\d{2})?\\s*(am|pm)?", RegexOption.IGNORE_CASE).find(query)
        if (timeMatch != null) {
            var hour = timeMatch.groupValues[1].toInt()
            val minute = timeMatch.groupValues[2].toIntOrNull() ?: 0
            val ampm = timeMatch.groupValues[3].lowercase()
            if (ampm == "pm" && hour < 12) hour += 12
            if (ampm == "am" && hour == 12) hour = 0
            val intent = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(intent)
                "Setting alarm for ${String.format("%d:%02d", hour, minute)}"
            } catch (_: Exception) {
                "Couldn't set an alarm"
            }
        }
        return "I didn't understand the time. Try \"alarm for 7:30 AM\""
    }

    // ── Info ──────────────────────────────────────────────────────────────────

    fun currentTime(): String {
        val fmt = SimpleDateFormat("h:mm a", Locale.getDefault())
        return "It's ${fmt.format(Date())}"
    }

    fun battery(context: Context): String {
        val bm = context.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return "Battery is at $pct percent"
    }

    // ── Settings ──────────────────────────────────────────────────────────────

    fun openWifiSettings(context: Context): String {
        context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opening Wi-Fi settings"
    }

    fun openBluetoothSettings(context: Context): String {
        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opening Bluetooth settings"
    }

    // ── Settings changes ─────────────────────────────────────────────────────

    fun setScreenTimeout(context: Context, amount: Int, unit: String): String {
        if (!Settings.System.canWrite(context)) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return "Grant the \"Modify system settings\" permission first"
        }
        val ms = when {
            unit.startsWith("hour") || unit.startsWith("hr") -> amount * 3_600_000
            unit.startsWith("sec") -> amount * 1_000
            else -> amount * 60_000 // minutes
        }
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, ms)
        return "Screen timeout set to $amount $unit"
    }

    /** Open a specific Android settings screen by name. */
    fun openSettings(context: Context, name: String): String {
        val lower = name.lowercase().trim()
        val action = when {
            "display" in lower || "screen" in lower -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" in lower || "audio" in lower || "volume" in lower -> Settings.ACTION_SOUND_SETTINGS
            "battery" in lower || "power" in lower -> Intent.ACTION_POWER_USAGE_SUMMARY
            "storage" in lower || "memory" in lower -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "app" in lower -> Settings.ACTION_APPLICATION_SETTINGS
            "location" in lower || "gps" in lower -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "security" in lower || "lock" in lower -> Settings.ACTION_SECURITY_SETTINGS
            "date" in lower || "time" in lower || "clock" in lower -> Settings.ACTION_DATE_SETTINGS
            "language" in lower || "keyboard" in lower || "input" in lower -> Settings.ACTION_INPUT_METHOD_SETTINGS
            "accessibility" in lower -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "developer" in lower || "dev" in lower -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            "about" in lower || "phone" in lower || "device" in lower -> Settings.ACTION_DEVICE_INFO_SETTINGS
            "network" in lower || "mobile" in lower || "data" in lower -> Settings.ACTION_DATA_ROAMING_SETTINGS
            "notification" in lower -> Settings.ACTION_APP_NOTIFICATION_SETTINGS
            "nfc" in lower -> Settings.ACTION_NFC_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening ${lower.replaceFirstChar { it.uppercase() }} settings"
        } catch (_: Exception) {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening Settings"
        }
    }

    // ── Name change ─────────────────────────────────────────────────────────────

    fun changeName(context: Context, newName: String): String {
        VoxPrefs.setWakeWord(context, newName)
        val clean = newName.trim()
        return "Call me $clean from now on. Say \"hey ${clean.lowercase()}\" to wake me up."
    }

    // ── Date ─────────────────────────────────────────────────────────────────

    fun currentDate(): String {
        val day = SimpleDateFormat("EEEE", Locale.getDefault()).format(Date())
        val date = SimpleDateFormat("MMMM d, yyyy", Locale.getDefault()).format(Date())
        return "Today is $day, $date"
    }

    // ── Do Not Disturb ───────────────────────────────────────────────────────

    fun setDnd(context: Context, on: Boolean): String {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return "Grant Do Not Disturb access first"
        }
        nm.setInterruptionFilter(
            if (on) NotificationManager.INTERRUPTION_FILTER_NONE
            else NotificationManager.INTERRUPTION_FILTER_ALL,
        )
        return if (on) "Do Not Disturb is on" else "Do Not Disturb is off"
    }

    // ── Airplane mode ────────────────────────────────────────────────────────

    fun airplaneMode(context: Context): String {
        context.startActivity(
            Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return "Opening airplane mode settings"
    }

    // ── Take photo ───────────────────────────────────────────────────────────

    fun takePhoto(context: Context, selfie: Boolean): String {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (selfie) intent.putExtra("android.intent.extras.CAMERA_FACING", 1)
        return try {
            context.startActivity(intent)
            if (selfie) "Opening camera for a selfie" else "Opening camera to take a photo"
        } catch (_: Exception) {
            "Couldn't open the camera"
        }
    }

    // ── Navigate ─────────────────────────────────────────────────────────────

    fun navigate(context: Context, destination: String): String {
        val uri = Uri.parse("google.navigation:q=${Uri.encode(destination)}")
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .setPackage("com.google.android.apps.maps")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            "Navigating to $destination"
        } catch (_: Exception) {
            val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=${Uri.encode(destination)}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(web)
            "Opening maps to $destination"
        }
    }

    // ── Reminder ─────────────────────────────────────────────────────────────

    fun setReminder(context: Context, text: String): String {
        val cal = Calendar.getInstance().apply { add(Calendar.MINUTE, 30) }
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, text)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, cal.timeInMillis)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, cal.timeInMillis + 30 * 60 * 1000)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Setting reminder: $text"
        } catch (_: Exception) {
            "Couldn't open the calendar"
        }
    }

    // ── Math ─────────────────────────────────────────────────────────────────

    fun doMath(query: String): String {
        val cleaned = query.lowercase()
            .replace("what's", "").replace("what is", "")
            .replace("calculate", "").replace("compute", "")
            .replace("plus", "+").replace("add", "+")
            .replace("minus", "-").replace("subtract", "-")
            .replace("times", "*").replace("multiply", "*").replace("multiplied by", "*").replace("x", "*")
            .replace("divided by", "/").replace("divide", "/").replace("over", "/")
            .replace("percent of", "* 0.01 *").replace("percentage", "%")
            .replace(Regex("[^0-9+\\-*/.()\\s]"), "")
            .trim()

        if (cleaned.isBlank()) return "I didn't understand the math. Try: what's 25 times 4"

        return try {
            val result = evalMath(cleaned)
            val formatted = if (result == result.toLong().toDouble()) result.toLong().toString()
            else String.format("%.2f", result)
            "$formatted"
        } catch (_: Exception) {
            "I couldn't calculate that. Try: what's 25 times 4"
        }
    }

    private fun evalMath(expr: String): Double {
        val tokens = expr.replace(" ", "")
        return evalAddSub(tokens, intArrayOf(0))
    }

    private fun evalAddSub(s: String, pos: IntArray): Double {
        var result = evalMulDiv(s, pos)
        while (pos[0] < s.length && s[pos[0]] in "+-") {
            val op = s[pos[0]++]
            val right = evalMulDiv(s, pos)
            result = if (op == '+') result + right else result - right
        }
        return result
    }

    private fun evalMulDiv(s: String, pos: IntArray): Double {
        var result = evalAtom(s, pos)
        while (pos[0] < s.length && s[pos[0]] in "*/") {
            val op = s[pos[0]++]
            val right = evalAtom(s, pos)
            result = if (op == '*') result * right else result / right
        }
        return result
    }

    private fun evalAtom(s: String, pos: IntArray): Double {
        if (pos[0] < s.length && s[pos[0]] == '(') {
            pos[0]++
            val result = evalAddSub(s, pos)
            if (pos[0] < s.length && s[pos[0]] == ')') pos[0]++
            return result
        }
        val start = pos[0]
        if (pos[0] < s.length && s[pos[0]] == '-') pos[0]++
        while (pos[0] < s.length && (s[pos[0]].isDigit() || s[pos[0]] == '.')) pos[0]++
        return s.substring(start, pos[0]).toDouble()
    }

    // ── Web search ───────────────────────────────────────────────────────────

    fun webSearch(context: Context, query: String): String {
        val intent = Intent(Intent.ACTION_WEB_SEARCH)
            .putExtra("query", query)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            "Searching for \"$query\""
        } catch (_: Exception) {
            val uri = Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}")
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Searching for \"$query\""
        }
    }

    // ── Rotation lock ────────────────────────────────────────────────────────

    fun toggleRotation(context: Context): String {
        if (!Settings.System.canWrite(context)) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return "Grant the \"Modify system settings\" permission first"
        }
        val current = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1)
        Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (current == 1) 0 else 1)
        return if (current == 1) "Rotation locked to portrait" else "Auto-rotate is on"
    }

    // ── Clear notifications ──────────────────────────────────────────────────

    fun clearNotifications(): String {
        VoiceAccessibilityService.clearNotifications()
        return "Notifications cleared"
    }

    // ── Play music ────────────────────────────────────────────────────────────

    fun playMusic(context: Context, query: String): String {
        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio")
            putExtra(SearchManager.QUERY, query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Playing $query"
        } catch (_: Exception) {
            webSearch(context, "$query music play")
        }
    }

    // ── Weather ─────────────────────────────────────────────────────────────

    fun weather(context: Context, location: String): String {
        val q = if (location.isBlank()) "weather today" else "weather in $location"
        return webSearch(context, q)
    }

    // ── Email ───────────────────────────────────────────────────────────────

    fun sendEmail(context: Context, query: String): String {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            if (query.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Opening email"
        } catch (_: Exception) {
            "No email app found"
        }
    }

    // ── Hotspot ─────────────────────────────────────────────────────────────

    fun hotspotSettings(context: Context): String {
        return try {
            context.startActivity(Intent("android.settings.TETHERING_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening hotspot settings"
        } catch (_: Exception) {
            context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening wireless settings"
        }
    }

    // ── Dark mode ───────────────────────────────────────────────────────────

    fun toggleDarkMode(context: Context): String {
        val current = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val um = context.getSystemService(UiModeManager::class.java)
        return if (current == Configuration.UI_MODE_NIGHT_YES) {
            um.nightMode = UiModeManager.MODE_NIGHT_NO
            "Light mode enabled"
        } else {
            um.nightMode = UiModeManager.MODE_NIGHT_YES
            "Dark mode enabled"
        }
    }

    // ── Power save ──────────────────────────────────────────────────────────

    fun powerSaveSettings(context: Context): String {
        return try {
            context.startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening battery saver settings"
        } catch (_: Exception) {
            context.startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening battery settings"
        }
    }

    // ── Location ────────────────────────────────────────────────────────────

    fun locationSettings(context: Context): String {
        context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opening location settings"
    }

    // ── Set volume level ────────────────────────────────────────────────────

    fun setVolumeLevel(context: Context, percent: Int): String {
        val am = context.getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val level = (max * percent.coerceIn(0, 100) / 100f).toInt()
        am.setStreamVolume(AudioManager.STREAM_MUSIC, level, AudioManager.FLAG_SHOW_UI)
        return "Volume set to $percent percent"
    }

    // ── Scan QR ─────────────────────────────────────────────────────────────

    fun scanQr(context: Context): String {
        val scanners = listOf(
            "com.google.android.gms.vision.barcode" to "com.google.android.gms/.vision.barcode.ui.BarcodeActivity",
            "com.google.zxing.client.android" to null,
        )
        for ((pkg, _) in scanners) {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "Opening QR scanner"
            }
        }
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            "Opening camera — point at the QR code"
        } catch (_: Exception) {
            "No QR scanner found"
        }
    }

    // ── Stopwatch ───────────────────────────────────────────────────────────

    fun stopwatch(context: Context): String {
        val intent = Intent(AlarmClock.ACTION_SHOW_TIMERS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            "Opening stopwatch"
        } catch (_: Exception) {
            openApp(context, "clock")
        }
    }

    // ── Silent mode ─────────────────────────────────────────────────────────

    fun silentMode(context: Context, vibrate: Boolean): String {
        val am = context.getSystemService(AudioManager::class.java)
        val mode = if (vibrate) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_SILENT
        return try {
            am.ringerMode = mode
            if (vibrate) "Phone set to vibrate" else "Phone set to silent"
        } catch (_: SecurityException) {
            setDnd(context, true)
        }
    }

    // ── Translate ───────────────────────────────────────────────────────────

    fun translate(context: Context, query: String): String {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://translate.google.com/?sl=auto&text=${Uri.encode(query)}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            "Translating: $query"
        } catch (_: Exception) {
            webSearch(context, "translate $query")
        }
    }

    // ── Define word ─────────────────────────────────────────────────────────

    fun defineWord(context: Context, word: String): String {
        return webSearch(context, "define $word")
    }

    // ── Record video ────────────────────────────────────────────────────────

    fun recordVideo(context: Context): String {
        val intent = Intent(MediaStore.ACTION_VIDEO_CAPTURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            "Opening camera to record video"
        } catch (_: Exception) {
            "Couldn't open video recorder"
        }
    }

    // ── Scroll ──────────────────────────────────────────────────────────────

    fun scrollDown(): String {
        if (!VoiceAccessibilityService.isEnabled) return "Enable accessibility service first"
        VoiceAccessibilityService.scrollDown()
        return "Done"
    }

    fun scrollUp(): String {
        if (!VoiceAccessibilityService.isEnabled) return "Enable accessibility service first"
        VoiceAccessibilityService.scrollUp()
        return "Done"
    }

    // ── Open camera ─────────────────────────────────────────────────────────

    fun openCamera(context: Context): String = openApp(context, "camera")

    // ── Clipboard ───────────────────────────────────────────────────────────

    fun readClipboard(context: Context): String {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val clip = cm.primaryClip
        if (clip != null && clip.itemCount > 0) {
            val text = clip.getItemAt(0).coerceToText(context).toString()
            return if (text.isNotBlank()) "You copied: $text" else "Clipboard is empty"
        }
        return "Clipboard is empty"
    }

    // ── Currency convert ────────────────────────────────────────────────────

    fun currencyConvert(context: Context, query: String): String =
        webSearch(context, "convert $query")

    // ── Find phone ──────────────────────────────────────────────────────────

    fun findPhone(context: Context): String {
        val am = context.getSystemService(AudioManager::class.java)
        am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        val alarm = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val ringtone = RingtoneManager.getRingtone(context, alarm)
        ringtone?.play()
        return "Playing loud alarm — here I am!"
    }

    // ── Lock screen ─────────────────────────────────────────────────────────

    fun lockScreen(): String {
        if (VoiceAccessibilityService.isEnabled) {
            VoiceAccessibilityService.lockScreen()
            return "Locking the screen"
        }
        return "Enable the Vox accessibility service first"
    }

    // ── App info ────────────────────────────────────────────────────────────

    fun appInfo(context: Context, name: String): String {
        val pm = context.packageManager
        val resolved = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            PackageManager.MATCH_ALL,
        ).firstOrNull { it.loadLabel(pm).toString().lowercase().contains(name.lowercase()) }
        if (resolved != null) {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${resolved.activityInfo.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return "Opening info for ${resolved.loadLabel(pm)}"
        }
        return "I couldn't find an app called \"$name\""
    }

    // ── Cast screen ─────────────────────────────────────────────────────────

    fun castScreen(context: Context): String {
        return try {
            context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening cast settings"
        } catch (_: Exception) {
            context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening wireless settings"
        }
    }

    // ── Font size ───────────────────────────────────────────────────────────

    fun adjustFontSize(context: Context, bigger: Boolean): String {
        if (!Settings.System.canWrite(context)) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return "Grant the \"Modify system settings\" permission first"
        }
        val current = Settings.System.getFloat(context.contentResolver, Settings.System.FONT_SCALE, 1.0f)
        val next = if (bigger) (current + 0.15f).coerceAtMost(2.0f) else (current - 0.15f).coerceAtLeast(0.7f)
        Settings.System.putFloat(context.contentResolver, Settings.System.FONT_SCALE, next)
        return if (bigger) "Text made bigger" else "Text made smaller"
    }

    // ── File manager ────────────────────────────────────────────────────────

    fun openFileManager(context: Context): String = openApp(context, "files")

    // ── Quick settings / notification panel ─────────────────────────────────

    fun quickSettings(): String {
        VoiceAccessibilityService.quickSettings()
        return "Opening quick settings"
    }

    fun notificationPanel(): String {
        VoiceAccessibilityService.notificationPanel()
        return "Opening notifications"
    }

    // ── Unit convert ────────────────────────────────────────────────────────

    fun unitConvert(query: String): String {
        val q = query.lowercase()
        val match = Regex("(\\d+\\.?\\d*)\\s*(miles?|km|kilometers?|fahrenheit|f|celsius|c|inches?|in|cm|centimeters?|feet|ft|meters?|m|pounds?|lbs?|kg|kilograms?|oz|ounces?|grams?|g|liters?|l|gallons?|gal)\\s*(?:to|in|into)?\\s*(.*)")
            .find(q)
        if (match != null) {
            val value = match.groupValues[1].toDoubleOrNull() ?: return doMath(query)
            val from = match.groupValues[2].trimEnd('s')
            val to = match.groupValues[3].trim()
            val result = convertUnit(value, from)
            if (result != null) return result
        }
        return doMath(query)
    }

    private fun convertUnit(v: Double, from: String): String? {
        val fmt = { d: Double -> if (d == d.toLong().toDouble()) d.toLong().toString() else String.format("%.2f", d) }
        return when (from) {
            "mile" -> "${fmt(v)} miles = ${fmt(v * 1.60934)} km"
            "km", "kilometer" -> "${fmt(v)} km = ${fmt(v / 1.60934)} miles"
            "fahrenheit", "f" -> "${fmt(v)} F = ${fmt((v - 32) * 5 / 9)} C"
            "celsius", "c" -> "${fmt(v)} C = ${fmt(v * 9 / 5 + 32)} F"
            "inch", "in" -> "${fmt(v)} in = ${fmt(v * 2.54)} cm"
            "cm", "centimeter" -> "${fmt(v)} cm = ${fmt(v / 2.54)} in"
            "feet", "ft", "foot" -> "${fmt(v)} ft = ${fmt(v * 0.3048)} m"
            "meter", "m" -> "${fmt(v)} m = ${fmt(v / 0.3048)} ft"
            "pound", "lb" -> "${fmt(v)} lbs = ${fmt(v * 0.453592)} kg"
            "kg", "kilogram" -> "${fmt(v)} kg = ${fmt(v / 0.453592)} lbs"
            "oz", "ounce" -> "${fmt(v)} oz = ${fmt(v * 28.3495)} g"
            "gram", "g" -> "${fmt(v)} g = ${fmt(v / 28.3495)} oz"
            "liter", "l" -> "${fmt(v)} L = ${fmt(v * 0.264172)} gal"
            "gallon", "gal" -> "${fmt(v)} gal = ${fmt(v / 0.264172)} L"
            else -> null
        }
    }

    // ── Open browser ─────────────────────────────────────────────────────────

    fun openBrowser(context: Context): String {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            "Opening browser"
        } catch (_: Exception) {
            openApp(context, "chrome")
        }
    }

    // ── Open gallery ───────────────────────────────────────────────────────────

    fun openGallery(context: Context): String {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            type = "image/*"
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Opening gallery"
        } catch (_: Exception) {
            openApp(context, "photos")
        }
    }

    // ── Open contacts ──────────────────────────────────────────────────────────

    fun openContacts(context: Context): String {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            data = ContactsContract.Contacts.CONTENT_URI
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Opening contacts"
        } catch (_: Exception) {
            openApp(context, "contacts")
        }
    }

    // ── Open calendar ──────────────────────────────────────────────────────────

    fun openCalendar(context: Context): String {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            data = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Opening calendar"
        } catch (_: Exception) {
            openApp(context, "calendar")
        }
    }

    // ── Create event ───────────────────────────────────────────────────────────

    fun createEvent(context: Context, query: String): String = setReminder(context, query)

    // ── Open maps ──────────────────────────────────────────────────────────────

    fun openMaps(context: Context): String = openApp(context, "maps")

    // ── Open YouTube ───────────────────────────────────────────────────────────

    fun openYouTube(context: Context): String = openApp(context, "youtube")

    // ── Screen record ──────────────────────────────────────────────────────────

    fun screenRecord(context: Context): String {
        return try {
            context.startActivity(Intent("com.android.systemui.screenrecord.RECORD")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Starting screen recording"
        } catch (_: Exception) {
            "Pull down quick settings and tap Screen Record"
        }
    }

    // ── Set wallpaper ──────────────────────────────────────────────────────────

    fun setWallpaper(context: Context): String {
        val intent = Intent(Intent.ACTION_SET_WALLPAPER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            "Opening wallpaper picker"
        } catch (_: Exception) {
            "Couldn't open wallpaper settings"
        }
    }

    // ── Set brightness level ───────────────────────────────────────────────────

    fun setBrightnessLevel(context: Context, percent: Int): String {
        if (!Settings.System.canWrite(context)) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return "Grant the \"Modify system settings\" permission first"
        }
        val level = (255 * percent.coerceIn(0, 100) / 100f).toInt().coerceIn(10, 255)
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, level)
        return "Brightness set to $percent percent"
    }

    // ── Split screen ───────────────────────────────────────────────────────────

    fun splitScreen(): String {
        if (VoiceAccessibilityService.isEnabled) {
            VoiceAccessibilityService.splitScreen()
            return "Opening split screen"
        }
        return "Enable the Vox accessibility service first"
    }

    // ── NFC settings ───────────────────────────────────────────────────────────

    fun nfcSettings(context: Context): String {
        context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opening NFC settings"
    }

    // ── Check storage ──────────────────────────────────────────────────────────

    fun checkStorage(context: Context): String {
        context.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opening storage info"
    }

    // ── Data usage ─────────────────────────────────────────────────────────────

    fun dataUsage(context: Context): String {
        return try {
            context.startActivity(Intent(Settings.ACTION_DATA_USAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening data usage"
        } catch (_: Exception) {
            context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening network settings"
        }
    }

    // ── Speed test ─────────────────────────────────────────────────────────────

    fun speedTest(context: Context): String = webSearch(context, "internet speed test")

    // ── What's my name ─────────────────────────────────────────────────────────

    fun whatsMyName(context: Context): String {
        val name = VoxPrefs.displayName(context)
        return if (name.isNotBlank()) "You call me $name" else "I don't have a name yet. Say \"change your name to\" something."
    }

    // ── Create note ────────────────────────────────────────────────────────────

    fun createNote(context: Context, text: String): String {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(Intent.createChooser(intent, "Save note").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening note: $text"
        } catch (_: Exception) {
            "Couldn't open a notes app"
        }
    }

    // ── Share text ─────────────────────────────────────────────────────────────

    fun shareText(context: Context, text: String): String {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(Intent.createChooser(intent, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening share menu"
        } catch (_: Exception) {
            "Couldn't share"
        }
    }

    // ── Read screen ────────────────────────────────────────────────────────────

    fun readScreen(): String {
        return "Reading screen isn't available yet — enable TalkBack in accessibility settings"
    }

    // ── Spell word ─────────────────────────────────────────────────────────────

    fun spellWord(word: String): String {
        val spelled = word.trim().uppercase().toList().joinToString(", ")
        return "$word: $spelled"
    }

    // ── Random number ──────────────────────────────────────────────────────────

    fun randomNumber(): String {
        val n = (1..100).random()
        return "Your random number is $n"
    }

    // ── Flip coin ──────────────────────────────────────────────────────────────

    fun flipCoin(): String = if (Math.random() < 0.5) "Heads!" else "Tails!"

    // ── Roll dice ──────────────────────────────────────────────────────────────

    fun rollDice(): String {
        val n = (1..6).random()
        return "You rolled a $n"
    }

    // ── Tell joke ──────────────────────────────────────────────────────────────

    fun tellJoke(): String {
        val jokes = listOf(
            "Why do programmers prefer dark mode? Because light attracts bugs.",
            "I told my phone a joke. It didn't laugh — it just vibrated.",
            "Why was the smartphone so smart? It had a lot of apps-titude.",
            "What do you call a phone that sings? A ring-tone.",
            "Why did the phone go to school? To improve its reception.",
        )
        return jokes.random()
    }

    // ── Goodbye ────────────────────────────────────────────────────────────────

    fun goodbye(): String {
        val responses = listOf("Goodbye!", "See you later!", "Bye! Call me anytime.", "Take care!")
        return responses.random()
    }

    // ── Good morning ───────────────────────────────────────────────────────────

    fun goodMorning(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            hour < 12 -> "Good morning! How can I help you today?"
            hour < 17 -> "Good afternoon! What can I do for you?"
            else -> "Good evening! Need anything?"
        }
    }

    // ── Compliment ─────────────────────────────────────────────────────────────

    fun compliment(): String {
        val responses = listOf(
            "Thank you! Happy to help.",
            "You're awesome too!",
            "Thanks! That means a lot.",
            "Glad I could help!",
        )
        return responses.random()
    }

    // ── Clear recent apps ──────────────────────────────────────────────────────

    fun clearRecent(): String {
        VoiceAccessibilityService.recents()
        return "Opening recent apps — swipe to clear them"
    }

    // ── Restart phone ──────────────────────────────────────────────────────────

    fun restartPhone(): String {
        if (VoiceAccessibilityService.isEnabled) {
            VoiceAccessibilityService.powerDialog()
            return "Opening power menu"
        }
        return "Hold the power button to restart"
    }

    // ── Video call ───────────────────────────────────────────────────────────

    fun videoCall(context: Context, name: String): String {
        val number = lookupContact(context.contentResolver, name)
        if (number != null) {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$number"))
                .putExtra("android.telecom.extra.START_CALL_WITH_VIDEO_STATE", 3)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(intent)
                "Starting video call with $name"
            } catch (_: Exception) {
                openApp(context, "duo").replace("Opening", "Opening for video call:")
            }
        }
        return "I couldn't find \"$name\" in your contacts"
    }

    // ── Voice note ──────────────────────────────────────────────────────────

    fun voiceNote(context: Context): String {
        val intent = Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            "Opening voice recorder"
        } catch (_: Exception) {
            openApp(context, "recorder")
        }
    }

    // ── Share location ──────────────────────────────────────────────────────

    fun shareLocation(context: Context): String {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Here's my location")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(Intent.createChooser(intent, "Share location").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening share to send your location"
        } catch (_: Exception) {
            "Couldn't share location"
        }
    }

    // ── Send file ───────────────────────────────────────────────────────────

    fun sendFile(context: Context): String {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(Intent.createChooser(intent, "Pick a file").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Pick a file to send"
        } catch (_: Exception) {
            "Couldn't open file picker"
        }
    }

    // ── Read email ──────────────────────────────────────────────────────────

    fun readEmail(context: Context): String {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage("com.google.android.gm")
                ?: context.packageManager.getLaunchIntentForPackage("com.microsoft.office.outlook")
            if (intent != null) {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opening your inbox"
            } else {
                openApp(context, "gmail")
            }
        } catch (_: Exception) {
            "No email app found"
        }
    }

    // ── Check schedule ──────────────────────────────────────────────────────

    fun checkSchedule(context: Context): String = openCalendar(context)

    // ── News ────────────────────────────────────────────────────────────────

    fun newsUpdate(context: Context): String = webSearch(context, "latest news today")

    // ── Sports ──────────────────────────────────────────────────────────────

    fun sportsScore(context: Context): String = webSearch(context, "latest sports scores")

    // ── Stocks ──────────────────────────────────────────────────────────────

    fun stockPrice(context: Context): String = webSearch(context, "stock market today")

    // ── Recipe ──────────────────────────────────────────────────────────────

    fun recipeSearch(context: Context, query: String): String = webSearch(context, "recipe for $query")

    // ── Clear cache ─────────────────────────────────────────────────────────

    fun clearCache(context: Context, name: String): String {
        if (name.isNotBlank()) return appInfo(context, name)
        context.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opening storage — tap an app to clear its cache"
    }

    // ── Default app ─────────────────────────────────────────────────────────

    fun defaultApp(context: Context): String {
        return try {
            context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening default app settings"
        } catch (_: Exception) {
            openSettings(context, "app")
        }
    }

    // ── Zoom ────────────────────────────────────────────────────────────────

    fun zoom(context: Context, zoomIn: Boolean): String {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return if (zoomIn) "Opening accessibility — enable magnification to zoom in"
        else "Opening accessibility — use magnification to zoom"
    }

    // ── Magnifier ───────────────────────────────────────────────────────────

    fun magnifier(context: Context): String {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opening accessibility for magnifier"
    }

    // ── Color filter ────────────────────────────────────────────────────────

    fun colorFilter(context: Context): String {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Opening accessibility for color filters"
    }

    // ── WhatsApp chat ───────────────────────────────────────────────────────

    fun openWhatsAppChat(context: Context, name: String): String {
        val number = lookupContact(context.contentResolver, name)
        if (number != null) {
            val clean = number.replace(Regex("[^0-9]"), "")
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$clean"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(intent)
                "Opening WhatsApp chat with $name"
            } catch (_: Exception) {
                "WhatsApp isn't installed"
            }
        }
        return openApp(context, "whatsapp")
    }

    // ── Check update ────────────────────────────────────────────────────────

    fun checkUpdate(context: Context): String {
        return try {
            context.startActivity(Intent("android.settings.SYSTEM_UPDATE_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Checking for system updates"
        } catch (_: Exception) {
            openSettings(context, "about")
        }
    }

    // ── Clear RAM ───────────────────────────────────────────────────────────

    fun clearRam(context: Context): String {
        VoiceAccessibilityService.recents()
        return "Opening recents — clear all to free memory"
    }

    // ── Morning routine ─────────────────────────────────────────────────────

    fun morningRoutine(context: Context): String {
        val time = currentTime()
        val date = currentDate()
        val batt = battery(context)
        return "Good morning! $time. $date. $batt."
    }

    // ── Bedtime routine ─────────────────────────────────────────────────────

    fun bedtimeRoutine(context: Context): String {
        setDnd(context, on = true)
        return "Goodnight! Do Not Disturb is on. Sweet dreams."
    }

    // ── Play video ──────────────────────────────────────────────────────────

    fun playVideo(context: Context, query: String): String {
        val intent = Intent(Intent.ACTION_SEARCH).apply {
            setPackage("com.google.android.youtube")
            putExtra("query", query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Searching YouTube for $query"
        } catch (_: Exception) {
            webSearch(context, "$query video")
        }
    }

    // ── World clock ─────────────────────────────────────────────────────────

    fun worldClock(context: Context): String {
        return try {
            context.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening clock app"
        } catch (_: Exception) {
            openApp(context, "clock")
        }
    }

    // ── Countdown ───────────────────────────────────────────────────────────

    fun countDown(): String {
        return "10, 9, 8, 7, 6, 5, 4, 3, 2, 1, Go!"
    }

    // ── Motivational quote ──────────────────────────────────────────────────

    fun motivateMe(): String {
        val quotes = listOf(
            "Believe you can and you're halfway there.",
            "The only way to do great work is to love what you do.",
            "Every day is a new opportunity to grow and improve.",
            "You are stronger than you think.",
            "Don't watch the clock. Do what it does — keep going.",
            "Success is not final. Failure is not fatal. It is the courage to continue that counts.",
            "Your potential is limitless. Never stop pushing forward.",
        )
        return quotes.random()
    }

    // ── Identify song ───────────────────────────────────────────────────────

    fun identifySong(context: Context): String {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage("com.shazam.android")
            if (intent != null) {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Opening Shazam — listening for the song"
            } else {
                webSearch(context, "what song is this")
            }
        } catch (_: Exception) {
            "Install Shazam to identify songs"
        }
    }

    // ── Messaging ──────────────────────────────────────────────────────────────

    /**
     * Parse "mom I'll be late" or "mom saying I'll be late" into contact + message.
     * The split word is "saying", "that", "tell", or just the first word as the contact.
     */
    private fun parseContactAndMessage(query: String): Pair<String, String>? {
        if (query.isBlank()) return null
        // Try split on "saying", "that", "tell them"
        for (sep in listOf(" saying ", " that ", " tell them ", " say ")) {
            val idx = query.lowercase().indexOf(sep)
            if (idx > 0) {
                return query.substring(0, idx).trim() to query.substring(idx + sep.length).trim()
            }
        }
        // Otherwise: first word is contact, rest is message
        val parts = query.split(Regex("\\s+"), limit = 2)
        return if (parts.size == 2) parts[0] to parts[1] else null
    }

    fun sendSms(context: Context, query: String): String {
        val (contact, message) = parseContactAndMessage(query) ?: return "Say: message [name] [your message]"
        val number = lookupContact(context.contentResolver, contact)
        if (number != null) {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(intent)
                "Opening message to $contact"
            } catch (_: Exception) {
                "Couldn't open the messaging app"
            }
        }
        return "I couldn't find \"$contact\" in your contacts"
    }

    fun sendWhatsApp(context: Context, query: String): String {
        val (contact, message) = parseContactAndMessage(query) ?: return "Say: whatsapp [name] [your message]"
        val number = lookupContact(context.contentResolver, contact)
        if (number != null) {
            // WhatsApp uses the phone number in international format without + or spaces
            val clean = number.replace(Regex("[^0-9]"), "")
            val url = "https://wa.me/$clean?text=${Uri.encode(message)}"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(intent)
                "Opening WhatsApp to $contact"
            } catch (_: Exception) {
                "WhatsApp isn't installed"
            }
        }
        // No contact found: try opening WhatsApp with just the text to pick a contact
        return try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                setPackage("com.whatsapp")
                putExtra(Intent.EXTRA_TEXT, "$contact $message")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Opening WhatsApp — pick a contact"
        } catch (_: Exception) {
            "WhatsApp isn't installed"
        }
    }
}
