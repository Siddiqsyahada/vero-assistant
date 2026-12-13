package com.siddiq.vero

import android.content.Context

object VeroPrefs {
    private const val PREF_NAME = "vero_assistant_prefs"
    private const val KEY_GAS_URL = "gas_url"
    private const val KEY_GAS_TOKEN = "gas_token"
    private const val KEY_WAKE_PHRASES = "wake_phrases"
    private const val KEY_WAKE_ENABLED = "wake_enabled"
    private const val KEY_VOICE_STYLE = "voice_style" // 0 = JARVIS (tenang), 1 = NATURAL, 2 = CEPAT

    fun getGasUrl(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GAS_URL, "")?.trim().orEmpty()

    fun getGasToken(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GAS_TOKEN, "VERO_RAHASIA_2026")?.trim().orEmpty()
            .ifEmpty { "VERO_RAHASIA_2026" }

    fun getWakePhrasesRaw(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_WAKE_PHRASES, "hey vero, hai vero")?.trim().orEmpty()
            .ifEmpty { "hey vero, hai vero" }

    fun getWakePhraseList(ctx: Context): List<String> =
        getWakePhrasesRaw(ctx)
            .split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf("hey vero", "hai vero") }

    fun isWakeEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_WAKE_ENABLED, false)

    fun getVoiceStyle(ctx: Context): Int =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_VOICE_STYLE, 0)

    fun setVoiceStyle(ctx: Context, style: Int) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_VOICE_STYLE, style)
            .apply()
    }

    fun saveSettings(ctx: Context, url: String, token: String, phrases: String, wakeEnabled: Boolean) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GAS_URL, url.trim())
            .putString(KEY_GAS_TOKEN, token.trim().ifEmpty { "VERO_RAHASIA_2026" })
            .putString(KEY_WAKE_PHRASES, phrases.trim().ifEmpty { "hey vero, hai vero" })
            .putBoolean(KEY_WAKE_ENABLED, wakeEnabled)
            .apply()
    }
}
