package com.siddiq.vero

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

object VeroVoiceHelper {

    data class VoiceConfigResult(
        val isIndonesianAvailable: Boolean,
        val isMaleVoiceSelected: Boolean,
        val selectedVoiceName: String,
        val summaryLabel: String
    )

    fun createIndonesianTts(
        context: Context,
        onReady: (TextToSpeech, VoiceConfigResult) -> Unit
    ): TextToSpeech {
        var ttsRef: TextToSpeech? = null
        val listener = TextToSpeech.OnInitListener { status ->
            val engine = ttsRef ?: return@OnInitListener
            if (status == TextToSpeech.SUCCESS) {
                val result = configureJarvisIndonesianVoice(context, engine)
                onReady(engine, result)
            } else {
                onReady(
                    engine,
                    VoiceConfigResult(
                        isIndonesianAvailable = false,
                        isMaleVoiceSelected = false,
                        selectedVoiceName = "none",
                        summaryLabel = "⚠️ Mesin suara gagal dimulai"
                    )
                )
            }
        }
        // Paksa gunakan Google Speech Services agar tidak dibajak mesin bawaan OEM yang hanya bahasa Inggris
        ttsRef = TextToSpeech(context.applicationContext, listener, "com.google.android.tts")
        return ttsRef
    }

    fun configureJarvisIndonesianVoice(context: Context, tts: TextToSpeech): VoiceConfigResult {
        val style = VeroPrefs.getVoiceStyle(context)
        val (pitch, rate) = when (style) {
            1 -> 1.00f to 1.04f   // Natural Standar
            2 -> 0.94f to 1.18f   // Cepat & Ringkas
            else -> 0.91f to 1.01f // J.A.R.V.I.S. (Tenang, dalam & berwibawa)
        }
        tts.setPitch(pitch)
        tts.setSpeechRate(rate)

        val indoLocale = Locale("id", "ID")
        val langSupport = tts.setLanguage(indoLocale)

        val allVoices = try {
            tts.voices?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        // Perhatikan: Java Locale lama memakai "in" untuk bahasa Indonesia, Android baru memakai "id"
        val indoVoices = allVoices.filter { voice ->
            val lang = voice.locale?.language?.lowercase().orEmpty()
            lang == "id" || lang == "in"
        }

        if (indoVoices.isNotEmpty()) {
            // Prioritas suara LAKI-LAKI Indonesia Google:
            // id-id-x-ide (laki-laki dalam) & id-id-x-idc (laki-laki jernih), utamakan versi network/neural bila online
            val bestMaleVoice = indoVoices.maxByOrNull { voice ->
                scoreIndonesianVoice(voice)
            }

            if (bestMaleVoice != null) {
                tts.voice = bestMaleVoice
                val lowerName = bestMaleVoice.name.lowercase()
                val isMale = isMaleVoiceName(lowerName)
                val qualityTag = if (bestMaleVoice.isNetworkConnectionRequired) "Neural HD" else "Offline"
                val genderTag = if (isMale) "Laki-laki" else "Standar"

                return VoiceConfigResult(
                    isIndonesianAvailable = true,
                    isMaleVoiceSelected = isMale,
                    selectedVoiceName = bestMaleVoice.name,
                    summaryLabel = "🎙️ Suara Aktif: Indonesia $genderTag ($qualityTag)"
                )
            }
        }

        val hasIndoData = langSupport != TextToSpeech.LANG_MISSING_DATA &&
                langSupport != TextToSpeech.LANG_NOT_SUPPORTED

        return if (hasIndoData) {
            VoiceConfigResult(
                isIndonesianAvailable = true,
                isMaleVoiceSelected = false,
                selectedVoiceName = "default-id",
                summaryLabel = "🎙️ Suara Aktif: Bahasa Indonesia Default"
            )
        } else {
            VoiceConfigResult(
                isIndonesianAvailable = false,
                isMaleVoiceSelected = false,
                selectedVoiceName = "fallback-en",
                summaryLabel = "⚠️ Paket suara Bahasa Indonesia belum terunduh di HP!"
            )
        }
    }

    private fun isMaleVoiceName(lowerName: String): Boolean {
        return lowerName.contains("ide") ||
                lowerName.contains("idc") ||
                lowerName.contains("male") ||
                lowerName.contains("man")
    }

    private fun scoreIndonesianVoice(voice: Voice): Int {
        val name = voice.name.lowercase()
        var score = 0

        // Suara laki-laki Indonesia Google TTS (IDE = laki-laki deep/calm, IDC = laki-laki crisp)
        if (name.contains("ide")) score += 120
        else if (name.contains("idc")) score += 110
        else if (name.contains("male") || name.contains("man")) score += 100

        // Kualitas tinggi & intonasi neural alami
        if (voice.quality >= Voice.QUALITY_HIGH) score += 25
        if (voice.isNetworkConnectionRequired) score += 15 // Neural network voice lebih natural

        // Hindari suara yang butuh download terpisah jika belum siap
        if (voice.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true) {
            score -= 200
        }

        return score
    }
}
