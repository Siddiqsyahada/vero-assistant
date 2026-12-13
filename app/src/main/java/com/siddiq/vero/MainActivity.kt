package com.siddiq.vero

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvServiceStatus: TextView
    private lateinit var tvVoiceStatus: TextView
    private lateinit var etGasUrl: EditText
    private lateinit var etGasToken: EditText
    private lateinit var etWakePhrases: EditText
    private lateinit var switchWakeWord: SwitchCompat
    private lateinit var btnVoiceStyle: Button

    private var previewTts: TextToSpeech? = null

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val status = intent?.getStringExtra("status") ?: return
            tvServiceStatus.text = status
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        tvVoiceStatus = findViewById(R.id.tvVoiceStatus)
        etGasUrl = findViewById(R.id.etGasUrl)
        etGasToken = findViewById(R.id.etGasToken)
        etWakePhrases = findViewById(R.id.etWakePhrases)
        switchWakeWord = findViewById(R.id.switchWakeWord)
        btnVoiceStyle = findViewById(R.id.btnVoiceStyle)

        etGasUrl.setText(VeroPrefs.getGasUrl(this))
        etGasToken.setText(VeroPrefs.getGasToken(this))
        etWakePhrases.setText(VeroPrefs.getWakePhrasesRaw(this))
        switchWakeWord.isChecked = VeroPrefs.isWakeEnabled(this)
        updateVoiceStyleLabel()

        requestNeededPermissions()
        initPreviewTts()

        findViewById<Button>(R.id.btnTestPopup).setOnClickListener {
            val intent = Intent(this, AssistActivity::class.java).apply {
                putExtra("FROM_WAKE_WORD", true)
            }
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnSetDefaultAssist).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }

        findViewById<Button>(R.id.btnBatteryOpt).setOnClickListener {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        btnVoiceStyle.setOnClickListener {
            val nextStyle = (VeroPrefs.getVoiceStyle(this) + 1) % 3
            VeroPrefs.setVoiceStyle(this, nextStyle)
            updateVoiceStyleLabel()
            previewTts?.let {
                val res = VeroVoiceHelper.configureJarvisIndonesianVoice(this, it)
                tvVoiceStatus.text = res.summaryLabel
            }
        }

        findViewById<Button>(R.id.btnTestVoice).setOnClickListener {
            val tts = previewTts ?: return@setOnClickListener
            val res = VeroVoiceHelper.configureJarvisIndonesianVoice(this, tts)
            tvVoiceStatus.text = res.summaryLabel
            tts.speak(
                "Selamat datang kembali, Siddiq. Seluruh sistem keuangan terhubung dan siap menerima perintah.",
                TextToSpeech.QUEUE_FLUSH,
                null,
                "VERO_TEST_VOICE"
            )
        }

        findViewById<Button>(R.id.btnInstallIndonesianVoice).setOnClickListener {
            try {
                val installIntent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                    setPackage("com.google.android.tts")
                }
                startActivity(installIntent)
            } catch (_: Exception) {
                try {
                    startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
        }

        findViewById<Button>(R.id.btnSaveSettings).setOnClickListener {
            val url = etGasUrl.text.toString().trim()
            val token = etGasToken.text.toString().trim()
            val phrases = etWakePhrases.text.toString().trim()
            val wake = switchWakeWord.isChecked

            VeroPrefs.saveSettings(this, url, token, phrases, wake)
            if (wake) {
                stopService(Intent(this, VeroWakeService::class.java))
                startWakeService()
            } else {
                stopWakeService()
            }
            Toast.makeText(this, "Pengaturan Vero tersimpan!", Toast.LENGTH_SHORT).show()
        }

        if (VeroPrefs.isWakeEnabled(this)) {
            startWakeService()
        }
    }

    private fun initPreviewTts() {
        previewTts?.shutdown()
        previewTts = VeroVoiceHelper.createIndonesianTts(this) { _, result ->
            runOnUiThread {
                tvVoiceStatus.text = result.summaryLabel
            }
        }
    }

    private fun updateVoiceStyleLabel() {
        btnVoiceStyle.text = when (VeroPrefs.getVoiceStyle(this)) {
            1 -> "🎭 Gaya: Natural Standar"
            2 -> "🎭 Gaya: Cepat & Ringkas"
            else -> "🎭 Gaya: J.A.R.V.I.S. (Tenang)"
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter("com.siddiq.vero.SERVICE_STATUS")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(statusReceiver, filter)
        }
    }

    override fun onResume() {
        super.onResume()
        // Refresh status suara jika user baru saja mengunduh paket suara Bahasa Indonesia
        initPreviewTts()
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        previewTts?.stop()
        previewTts?.shutdown()
        super.onDestroy()
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 100)
        }
    }

    private fun startWakeService() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions()
            return
        }
        val svc = Intent(this, VeroWakeService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svc)
        } else {
            startService(svc)
        }
    }

    private fun stopWakeService() {
        stopService(Intent(this, VeroWakeService::class.java))
        tvServiceStatus.text = "⚪ Listener 'Hey Vero': Nonaktif"
    }
}
