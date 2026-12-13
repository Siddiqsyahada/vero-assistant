package com.siddiq.vero

import android.content.Context

object VeroPrefs {
    private const val PREF_NAME = "vero_assistant_prefs"
    private const val KEY_GAS_URL = "gas_url"
    private const val KEY_GAS_TOKEN = "gas_token"
    private const val KEY_WAKE_PHRASES = "wake_phrases"
    private const val KEY_WAKE_ENABLED = "wake_enabled"
    private const val KEY_TTS_PROVIDER = "tts_provider" // 0 = ElevenLabs AI, 1 = OpenAI TTS (Onyx), 2 = Lokal HP
    private const val KEY_TTS_API_KEY = "tts_api_key"
    private const val KEY_TTS_VOICE_ID = "tts_voice_id"
    private const val KEY_TTS_SPEED = "tts_speed"

    // Brian: Deep, resonant, natural, #1 most popular assistant voice on ElevenLabs
    const val DEFAULT_ELEVENLABS_VOICE_ID = "nPczCjzI2devNBz1zQrb"

    data class VoicePreset(val label: String, val id: String)

    val ELEVENLABS_MALE_PRESETS = listOf(
        VoicePreset("Brian (Natural & Berwibawa)", "nPczCjzI2devNBz1zQrb"),
        VoicePreset("Adam (Tegas, Jelas & Populer)", "pNInz6obpgDQGcFmaJgB"),
        VoicePreset("Liam (Muda, Responsif & Modern)", "TX3LPaxmHKxFdv7VOQHJ"),
        VoicePreset("Charlie (Santai & Manusiawi)", "IKne3meq5aSn9XLyUdCD")
    )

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

    fun getTtsProvider(ctx: Context): Int =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_TTS_PROVIDER, 0)

    fun setTtsProvider(ctx: Context, provider: Int) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_TTS_PROVIDER, provider)
            .apply()
    }

    fun getTtsApiKey(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TTS_API_KEY, "")?.trim().orEmpty()

    fun getTtsVoiceId(ctx: Context): String {
        val saved = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TTS_VOICE_ID, DEFAULT_ELEVENLABS_VOICE_ID)?.trim().orEmpty()
        // Auto-upgrade old slow Daniel default to Brian
        return if (saved.isEmpty() || saved == "onwK4e9ZLuTAKqWW03F9") {
            DEFAULT_ELEVENLABS_VOICE_ID
        } else {
            saved
        }
    }

    fun getTtsSpeed(ctx: Context): Float =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getFloat(KEY_TTS_SPEED, 1.08f)

    fun setTtsSpeed(ctx: Context, speed: Float) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_TTS_SPEED, speed)
            .apply()
    }

    fun saveSettings(
        ctx: Context,
        url: String,
        token: String,
        phrases: String,
        wakeEnabled: Boolean,
        ttsApiKey: String,
        ttsVoiceId: String
    ) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_GAS_URL, url.trim())
            .putString(KEY_GAS_TOKEN, token.trim().ifEmpty { "VERO_RAHASIA_2026" })
            .putString(KEY_WAKE_PHRASES, phrases.trim().ifEmpty { "hey vero, hai vero" })
            .putBoolean(KEY_WAKE_ENABLED, wakeEnabled)
            .putString(KEY_TTS_API_KEY, ttsApiKey.trim())
            .putString(KEY_TTS_VOICE_ID, ttsVoiceId.trim().ifEmpty { DEFAULT_ELEVENLABS_VOICE_ID })
            .apply()
    }
}
