package com.ayesha.voice.engine

import android.content.Context

object VoxPrefs {
    private const val PREFS = "vox_prefs"
    private const val KEY_WAKE_WORD = "wake_word"
    private const val KEY_ALWAYS_LISTEN = "always_listen"
    private const val KEY_DISPLAY_NAME = "display_name"

    fun wakeWord(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_WAKE_WORD, "hey vox") ?: "hey vox"

    fun setWakeWord(context: Context, word: String) {
        val clean = word.lowercase().trim()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WAKE_WORD, clean)
            .putString(KEY_DISPLAY_NAME, word.trim())
            .apply()
    }

    fun displayName(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DISPLAY_NAME, "Vox") ?: "Vox"

    fun alwaysListen(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ALWAYS_LISTEN, false)

    fun setAlwaysListen(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ALWAYS_LISTEN, enabled)
            .apply()
    }
}
