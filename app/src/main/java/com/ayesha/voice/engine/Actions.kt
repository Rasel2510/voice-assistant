package com.ayesha.voice.engine

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import java.text.SimpleDateFormat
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
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            "Timer set for $amount $unit"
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
