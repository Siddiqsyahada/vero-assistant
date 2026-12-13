package com.siddiq.vero

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

class VeroVoiceManager(
    private val context: Context,
    private val onStatusUpdate: ((String) -> Unit)? = null
) {
    private var localTts: TextToSpeech? = null
    private var localTtsReady = false
    private var pendingLocalSpeech: String? = null
    private var mediaPlayer: MediaPlayer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        initLocalFallbackTts()
    }

    private fun initLocalFallbackTts() {
        localTts = TextToSpeech(
            context.applicationContext,
            { status ->
                if (status == TextToSpeech.SUCCESS) {
                    localTts?.let { configureLocalIndonesianVoice(it) }
                    localTtsReady = true
                    updateStatusSummary()
                    val queued = pendingLocalSpeech
                    if (!queued.isNullOrEmpty()) {
                        pendingLocalSpeech = null
                        speakWithLocalTts(queued)
                    }
                } else {
                    updateStatusSummary()
                }
            },
            "com.google.android.tts"
        )
    }

    fun updateStatusSummary() {
        val provider = VeroPrefs.getTtsProvider(context)
        val apiKey = VeroPrefs.getTtsApiKey(context)
        val voiceId = VeroPrefs.getTtsVoiceId(context)
        val presetName = VeroPrefs.ELEVENLABS_MALE_PRESETS.firstOrNull { it.id == voiceId }?.label ?: "Custom"
        val msg = when {
            provider == 0 && apiKey.isNotEmpty() ->
                "🎙️ Suara Aktif: ElevenLabs Multilingual v2 • $presetName"
            provider == 1 && apiKey.isNotEmpty() ->
                "🎙️ Suara Aktif: OpenAI Neural AI - Onyx (Volume Boost)"
            else ->
                "🎙️ Suara Aktif: Lokal HP (Isi API Key untuk suara AI natural)"
        }
        mainHandler.post { onStatusUpdate?.invoke(msg) }
    }

    fun speak(text: String) {
        val cleanText = text
            .replace(Regex("[*_`#]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleanText.isEmpty()) return

        stop()

        val provider = VeroPrefs.getTtsProvider(context)
        val apiKey = VeroPrefs.getTtsApiKey(context)
        val speed = VeroPrefs.getTtsSpeed(context)

        if ((provider == 0 || provider == 1) && apiKey.isNotEmpty()) {
            thread {
                val audioFile = try {
                    if (provider == 0) {
                        fetchElevenLabsAudio(cleanText, apiKey, VeroPrefs.getTtsVoiceId(context), speed)
                    } else {
                        fetchOpenAiAudio(cleanText, apiKey, speed)
                    }
                } catch (e: Exception) {
                    mainHandler.post {
                        onStatusUpdate?.invoke("⚠️ API Suara gagal (${e.message}), beralih ke lokal")
                    }
                    null
                }

                if (audioFile != null && audioFile.exists() && audioFile.length() > 100) {
                    mainHandler.post { playMp3File(audioFile, cleanText) }
                } else {
                    mainHandler.post { speakWithLocalTts(cleanText) }
                }
            }
        } else {
            speakWithLocalTts(cleanText)
        }
    }

    private fun fetchElevenLabsAudio(text: String, apiKey: String, voiceId: String, speed: Float): File? {
        val url = URL("https://api.elevenlabs.io/v1/text-to-speech/$voiceId")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("xi-api-key", apiKey)
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "audio/mpeg")
            doOutput = true
            connectTimeout = 10000
            readTimeout = 20000
        }

        val clampedSpeed = speed.coerceIn(0.75f, 1.20f)
        val payload = JSONObject().apply {
            put("text", text)
            // eleven_multilingual_v2 adalah model paling natural & stabil untuk Bahasa Indonesia
            put("model_id", "eleven_multilingual_v2")
            put("voice_settings", JSONObject().apply {
                put("stability", 0.45)
                put("similarity_boost", 0.80)
                put("style", 0.15)
                put("use_speaker_boost", true)
                put("speed", clampedSpeed.toDouble())
            })
        }.toString()

        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

        if (conn.responseCode != 200) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP ${conn.responseCode}"
            throw RuntimeException("ElevenLabs ${conn.responseCode}: ${err.take(60)}")
        }

        val outFile = File(context.cacheDir, "vero_neural_tts.mp3")
        conn.inputStream.use { input ->
            outFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        return outFile
    }

    private fun fetchOpenAiAudio(text: String, apiKey: String, speed: Float): File? {
        val url = URL("https://api.openai.com/v1/audio/speech")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            doOutput = true
            connectTimeout = 10000
            readTimeout = 20000
        }

        val payload = JSONObject().apply {
            put("model", "tts-1")
            put("input", text)
            put("voice", "onyx")
            put("speed", speed.coerceIn(0.80f, 1.30f).toDouble())
            put("response_format", "mp3")
        }.toString()

        conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

        if (conn.responseCode != 200) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP ${conn.responseCode}"
            throw RuntimeException("OpenAI ${conn.responseCode}: ${err.take(60)}")
        }

        val outFile = File(context.cacheDir, "vero_neural_tts.mp3")
        conn.inputStream.use { input ->
            outFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        return outFile
    }

    private fun playMp3File(file: File, fallbackText: String) {
        try {
            releaseMediaResources()
            val player = MediaPlayer().apply {
                // Gunakan USAGE_MEDIA agar memakai jalur volume penuh HP (bukan jalur assistant yang dipelankan sistem)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build()
                )
                setDataSource(file.absolutePath)
                setVolume(1.0f, 1.0f)
                setOnCompletionListener {
                    releaseMediaResources()
                }
                setOnErrorListener { _, _, _ ->
                    releaseMediaResources()
                    speakWithLocalTts(fallbackText)
                    true
                }
                prepare()
            }

            // Tambahkan penguat volume (+4.5 dB) agar suara AI lantang & jelas di speaker HP
            try {
                loudnessEnhancer = LoudnessEnhancer(player.audioSessionId).apply {
                    setTargetGain(450)
                    enabled = true
                }
            } catch (_: Exception) {}

            mediaPlayer = player
            player.start()
        } catch (_: Exception) {
            releaseMediaResources()
            speakWithLocalTts(fallbackText)
        }
    }

    private fun releaseMediaResources() {
        try {
            loudnessEnhancer?.release()
        } catch (_: Exception) {}
        loudnessEnhancer = null

        try {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.stop()
            }
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
    }

    private fun speakWithLocalTts(text: String) {
        val engine = localTts
        if (engine != null && localTtsReady) {
            configureLocalIndonesianVoice(engine)
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "VERO_LOCAL_TTS")
        } else {
            pendingLocalSpeech = text
        }
    }

    private fun configureLocalIndonesianVoice(tts: TextToSpeech) {
        tts.setPitch(0.98f)
        tts.setSpeechRate(VeroPrefs.getTtsSpeed(context))
        tts.setLanguage(Locale("id", "ID"))

        val indoVoices = try {
            tts.voices?.filter {
                val lang = it.locale?.language?.lowercase().orEmpty()
                lang == "id" || lang == "in"
            }.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        val bestMale = indoVoices.maxByOrNull { voice ->
            val name = voice.name.lowercase()
            var score = 0
            if (name.contains("ide")) score += 120
            else if (name.contains("idc")) score += 110
            else if (name.contains("male") || name.contains("man")) score += 100
            if (voice.quality >= Voice.QUALITY_HIGH) score += 25
            if (voice.isNetworkConnectionRequired) score += 15
            if (voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true) score -= 200
            score
        }
        if (bestMale != null) {
            tts.voice = bestMale
        }
    }

    fun stop() {
        releaseMediaResources()
        try {
            localTts?.stop()
        } catch (_: Exception) {}
    }

    fun shutdown() {
        stop()
        try {
            localTts?.shutdown()
        } catch (_: Exception) {}
        localTts = null
    }
}
