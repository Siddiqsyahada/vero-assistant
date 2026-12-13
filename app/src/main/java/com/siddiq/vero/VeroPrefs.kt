package com.siddiq.vero

import android.content.Context
import java.io.File

object VeroPrefs {
    private const val PREF_NAME = "vero_assistant_prefs"
    private const val KEY_GAS_URL = "gas_url"
    private const val KEY_GAS_TOKEN = "gas_token"
    private const val KEY_PICOVOICE = "picovoice_key"
    private const val KEY_WAKE_ENABLED = "wake_enabled"
    private const val KEY_PPN_NAME = "ppn_filename"

    fun getGasUrl(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GAS_URL, "")?.trim().orEmpty()

    fun getGasToken(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_GAS_TOKEN, "VERO_RAHASIA_2026")?.trim().orEmpty()
            .ifEmpty { "VERO_RAHASIA_2026" }

    fun getPicovoiceKey(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PICOVOICE, "")?.trim().orEmpty()

    fun isWakeEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_WAKE_ENABLED, false)

    fun setWakeEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_WAKE_ENABLED, enabled).apply()
    }

    fun getPpnDisplayName(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PPN_NAME, "")?.trim().orEmpty()

    fun setPpnDisplayName(ctx: Context, name: String) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_PPN_NAME, name).apply()
    }

    fun saveSettings(ctx: Context, url: String, token: String, picoKey: String, wakeEnabled: Boolean) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GAS_URL, url.trim())
            .putString(KEY_GAS_TOKEN, token.trim().ifEmpty { "VERO_RAHASIA_2026" })
            .putString(KEY_PICOVOICE, picoKey.trim())
            .putBoolean(KEY_WAKE_ENABLED, wakeEnabled)
            .apply()
    }

    fun getInternalPpnFile(ctx: Context): File = File(ctx.filesDir, "hey_vero_android.ppn")

    fun hasPpnModel(ctx: Context): Boolean {
        if (getInternalPpnFile(ctx).exists()) return true
        return try {
            ctx.assets.list("")?.contains("hey_vero_android.ppn") == true
        } catch (e: Exception) {
            false
        }
    }
}
