package com.siddiq.vero

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

class AssistActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var tvStatus: TextView
    private lateinit var tvUserSpeech: TextView
    private lateinit var tvReply: TextView
    private lateinit var btnAudioMode: Button
    private lateinit var btnMic: ImageButton
    private lateinit var etInput: EditText
    private lateinit var btnSend: Button

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var lastSpeechText: String = ""
    private var triggeredByVoice: Boolean = true

    // 0 = AUTO (ikut mode HP / earphone), 1 = SELALU SUARA, 2 = BISU (TEKS SAJA)
    private var audioMode = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Pastikan popup bisa muncul di atas layar kunci
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            km.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        setContentView(R.layout.activity_assist)

        tvStatus = findViewById(R.id.tvStatus)
        tvUserSpeech = findViewById(R.id.tvUserSpeech)
        tvReply = findViewById(R.id.tvReply)
        btnAudioMode = findViewById(R.id.btnAudioMode)
        btnMic = findViewById(R.id.btnMic)
        etInput = findViewById(R.id.etInput)
        btnSend = findViewById(R.id.btnSend)

        // Tutup popup jika area gelap di luar kartu disentuh
        findViewById<View>(R.id.rootOverlay).setOnClickListener { finish() }

        tts = TextToSpeech(this, this)
        triggeredByVoice = intent?.getBooleanExtra("FROM_WAKE_WORD", false) ?: false

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
        }

        // Tombol siklus mode suara: AUTO -> SUARA -> BISU
        btnAudioMode.setOnClickListener {
            audioMode = (audioMode + 1) % 3
            updateAudioButtonLabel()
            if (audioMode == 2) {
                tts?.stop()
            } else if (audioMode == 1 && lastSpeechText.isNotEmpty()) {
                speakOut(lastSpeechText)
            }
        }

        btnMic.setOnClickListener {
            triggeredByVoice = true
            tts?.stop()
            startListening()
        }

        btnSend.setOnClickListener {
            val text = etInput.text.toString().trim()
            if (text.isNotEmpty()) {
                triggeredByVoice = false // Ketik manual = otomatis hening di mode AUTO
                etInput.setText("")
                tvUserSpeech.visibility = View.VISIBLE
                tvUserSpeech.text = ""$text""
                kirimKeAppsScript(text)
            }
        }

        etInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                btnSend.performClick()
                true
            } else false
        }

        // Shortcut chip untuk 1-tap tanpa suara di tempat ramai
        findViewById<TextView>(R.id.chipToday).setOnClickListener {
            triggeredByVoice = false
            kirimKeAppsScript("rekap hari ini")
        }
        findViewById<TextView>(R.id.chipSaldo).setOnClickListener {
            triggeredByVoice = false
            kirimKeAppsScript("cek saldo sekarang")
        }
        findViewById<TextView>(R.id.chipMonth).setOnClickListener {
            triggeredByVoice = false
            kirimKeAppsScript("analisis transaksi bulan ini")
        }

        if (triggeredByVoice || intent?.action == Intent.ACTION_ASSIST) {
            triggeredByVoice = true
            startListening()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("FROM_WAKE_WORD", false) || intent.action == Intent.ACTION_ASSIST) {
            triggeredByVoice = true
            tts?.stop()
            startListening()
        }
    }

    private fun updateAudioButtonLabel() {
        btnAudioMode.text = when (audioMode) {
            1 -> "🔊 SUARA"
            2 -> "🔇 BISU"
            else -> "🔄 AUTO"
        }
    }

    private fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            tvStatus.text = "⚠️ Mesin suara tidak tersedia"
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                tvStatus.text = "🎙️ Silakan bicara..."
            }
            override fun onBeginningOfSpeech() {
                tvStatus.text = "👂 Mendengarkan..."
            }
            override fun onPartialResults(partial: Bundle?) {
                val list = partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!list.isNullOrEmpty()) {
                    tvUserSpeech.visibility = View.VISIBLE
                    tvUserSpeech.text = ""${list[0]}""
                }
            }
            override fun onResults(results: Bundle?) {
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val finalText = list?.firstOrNull()?.trim().orEmpty()
                if (finalText.isNotEmpty()) {
                    tvUserSpeech.visibility = View.VISIBLE
                    tvUserSpeech.text = ""$finalText""
                    kirimKeAppsScript(finalText)
                } else {
                    tvStatus.text = "✨ Vero siap"
                }
            }
            override fun onError(error: Int) {
                tvStatus.text = "✨ Ketuk mic atau ketik di bawah"
            }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        speechRecognizer?.startListening(intent)
    }

    private fun kirimKeAppsScript(pesan: String) {
        val gasUrl = VeroPrefs.getGasUrl(this)
        val gasToken = VeroPrefs.getGasToken(this)

        if (gasUrl.isEmpty()) {
            tvStatus.text = "⚠️ URL Apps Script Belum Diisi"
            tvReply.text = "Buka aplikasi Vero dari layar utama lalu tempel URL Web App Google Apps Script kamu terlebih dahulu."
            return
        }

        tvStatus.text = "⏳ Vero memproses..."
        thread {
            try {
                val body = JSONObject().apply {
                    put("source", "vero_apk")
                    put("token", gasToken)
                    put("message", pesan)
                }.toString()

                val responseStr = postWithRedirect(gasUrl, body)
                val json = JSONObject(responseStr)
                val replyText = json.optString("text", "Selesai.")
                val speechText = json.optString("speech", replyText)

                runOnUiThread {
                    tvStatus.text = "✨ Vero"
                    tvReply.text = replyText
                    lastSpeechText = speechText
                    if (shouldSpeakOut()) {
                        speakOut(speechText)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvStatus.text = "⚠️ Gagal terhubung"
                    tvReply.text = "Cek koneksi internet atau URL Apps Script: ${e.message}"
                }
            }
        }
    }

    private fun postWithRedirect(targetUrl: String, jsonBody: String): String {
        val url = URL(targetUrl)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            instanceFollowRedirects = false
            doOutput = true
            connectTimeout = 15000
            readTimeout = 25000
        }
        conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }

        val code = conn.responseCode
        if (code in 301..303) {
            val redirectUrl = conn.getHeaderField("Location")
            conn.disconnect()
            val getConn = (URL(redirectUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 25000
            }
            return getConn.inputStream.bufferedReader().use { it.readText() }
        }
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    private fun shouldSpeakOut(): Boolean {
        if (audioMode == 1) return true   // Dipaksa Suara
        if (audioMode == 2) return false  // Dipaksa Bisu

        // Mode AUTO: cek apakah memakai earphone / TWS
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val hasHeadset = devices.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (hasHeadset) return true

        // Jika HP Silent / Getar / Volume media 0 -> jangan bersuara di keramaian
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) return false

        // Jika user mengetik / menekan chip -> cukup teks saja
        return triggeredByVoice
    }

    private fun speakOut(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "VERO_UTTERANCE")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("id", "ID")
            tts?.setSpeechRate(1.05f)
        }
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
