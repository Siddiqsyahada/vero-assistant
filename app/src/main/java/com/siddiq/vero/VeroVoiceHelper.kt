package com.siddiq.vero

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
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
        val msg = when {
            provider == 0 && apiKey.isNotEmpty() ->
                "🎙️ Suara Aktif: ElevenLabs Neural AI (Bahasa Indonesia)"
            provider == 1 && apiKey.isNotEmpty() ->
                "🎙️ Suara Aktif: OpenAI Neural AI - Onyx (Bahasa Indonesia)"
            else ->
                "🎙️ Suara Aktif: Lokal HP (Isi API Key di bawah untuk suara AI manusiawi)"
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

        if ((provider == 0 || provider == 1) && apiKey.isNotEmpty()) {
            thread {
                val audioFile = try {
                    if (provider == 0) {
                        fetchElevenLabsAudio(cleanText, apiKey, VeroPrefs.getTtsVoiceId(context))
                    } else {
                        fetchOpenAiAudio(cleanText, apiKey)
                    }
                } catch (e: Exception) {
                    mainHandler.post {
                        onStatusUpdate?.invoke("⚠️ API Suara gagal (${e.message}), beralih ke suara lokal")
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

    private fun fetchElevenLabsAudio(text: String, apiKey: String, voiceId: String): File? {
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

        val payload = JSONObject().apply {
            put("text", text)
            put("model_id", "eleven_flash_v2_5")
            put("voice_settings", JSONObject().apply {
                put("stability", 0.55)
                put("similarity_boost", 0.78)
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

    private fun fetchOpenAiAudio(text: String, apiKey: String): File? {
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
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    it.release()
                    if (mediaPlayer === it) mediaPlayer = null
                }
                setOnErrorListener { mp, _, _ ->
                    mp.release()
                    if (mediaPlayer === mp) mediaPlayer = null
                    speakWithLocalTts(fallbackText)
                    true
                }
                prepare()
                start()
            }
        } catch (_: Exception) {
            speakWithLocalTts(fallbackText)
        }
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
        // Pitch 0.98 agar tidak terdengar logam/robot seperti saat diturunkan terlalu rendah
        tts.setPitch(0.98f)
        tts.setSpeechRate(1.03f)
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
        try {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.stop()
            }
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null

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
