package com.siddiq.vero

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
    private lateinit var tvHeardLive: TextView
    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvVoiceStatus: TextView
    private lateinit var etGasUrl: EditText
    private lateinit var etGasToken: EditText
    private lateinit var etTtsApiKey: EditText
    private lateinit var etTtsVoiceId: EditText
    private lateinit var etWakePhrases: EditText
    private lateinit var switchWakeWord: SwitchCompat
    private lateinit var btnTtsProvider: Button
    private lateinit var btnVoicePreset: Button
    private lateinit var btnVoiceSpeed: Button
    private lateinit var btnOverlayPermission: Button

    private var voiceManager: VeroVoiceManager? = null
    private var suppressSwitchCallback = false
    private val speedOptions = listOf(1.00f, 1.08f, 1.15f)

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val status = intent?.getStringExtra("status")
            if (!status.isNullOrEmpty()) {
                tvServiceStatus.text = status
            }
            val heard = intent?.getStringExtra("heard")
            if (!heard.isNullOrEmpty()) {
                tvHeardLive.text = "👂 Terakhir terdengar: \"$heard\""
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        tvHeardLive = findViewById(R.id.tvHeardLive)
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvVoiceStatus = findViewById(R.id.tvVoiceStatus)
        etGasUrl = findViewById(R.id.etGasUrl)
        etGasToken = findViewById(R.id.etGasToken)
        etTtsApiKey = findViewById(R.id.etTtsApiKey)
        etTtsVoiceId = findViewById(R.id.etTtsVoiceId)
        etWakePhrases = findViewById(R.id.etWakePhrases)
        switchWakeWord = findViewById(R.id.switchWakeWord)
        btnTtsProvider = findViewById(R.id.btnTtsProvider)
        btnVoicePreset = findViewById(R.id.btnVoicePreset)
        btnVoiceSpeed = findViewById(R.id.btnVoiceSpeed)
        btnOverlayPermission = findViewById(R.id.btnOverlayPermission)

        etGasUrl.setText(VeroPrefs.getGasUrl(this))
        etGasToken.setText(VeroPrefs.getGasToken(this))
        etTtsApiKey.setText(VeroPrefs.getTtsApiKey(this))
        etTtsVoiceId.setText(VeroPrefs.getTtsVoiceId(this))
        etWakePhrases.setText(VeroPrefs.getWakePhrasesRaw(this))

        suppressSwitchCallback = true
        switchWakeWord.isChecked = VeroPrefs.isWakeEnabled(this)
        suppressSwitchCallback = false

        voiceManager = VeroVoiceManager(this) { statusLabel ->
            tvVoiceStatus.text = statusLabel
        }

        updateTtsProviderLabel()
        updateVoicePresetLabel()
        updateVoiceSpeedLabel()
        updateOverlayStatusUi()
        requestNeededPermissions()

        findViewById<Button>(R.id.btnTestPopup).setOnClickListener {
            val intent = Intent(this, AssistActivity::class.java).apply {
                putExtra("FROM_WAKE_WORD", true)
            }
            startActivity(intent)
        }

        btnOverlayPermission.setOnClickListener {
            openOverlayPermissionSettings()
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

        btnTtsProvider.setOnClickListener {
            val nextProvider = (VeroPrefs.getTtsProvider(this) + 1) % 3
            VeroPrefs.setTtsProvider(this, nextProvider)
            updateTtsProviderLabel()
            voiceManager?.updateStatusSummary()
        }

        btnVoicePreset.setOnClickListener {
            val presets = VeroPrefs.ELEVENLABS_MALE_PRESETS
            val currentId = etTtsVoiceId.text.toString().trim()
            val idx = presets.indexOfFirst { it.id == currentId }
            val next = presets[(idx + 1) % presets.size]
            etTtsVoiceId.setText(next.id)
            saveCurrentInputsToPrefs(switchWakeWord.isChecked)
            updateVoicePresetLabel()
            voiceManager?.updateStatusSummary()
        }

        btnVoiceSpeed.setOnClickListener {
            val current = VeroPrefs.getTtsSpeed(this)
            val idx = speedOptions.indexOfFirst { kotlin.math.abs(it - current) < 0.02f }
            val nextSpeed = speedOptions[(idx + 1) % speedOptions.size]
            VeroPrefs.setTtsSpeed(this, nextSpeed)
            updateVoiceSpeedLabel()
        }

        findViewById<Button>(R.id.btnTestVoice).setOnClickListener {
            saveCurrentInputsToPrefs(switchWakeWord.isChecked)
            updateVoicePresetLabel()
            voiceManager?.updateStatusSummary()
            voiceManager?.speak(
                "Halo Siddiq! Pengeluaran kopi dua puluh lima ribu rupiah sudah tercatat di rekening Mandiri. Saldo kamu masih aman."
            )
        }

        switchWakeWord.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallback) return@setOnCheckedChangeListener
            saveCurrentInputsToPrefs(isChecked)
            if (isChecked) {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(
                        this,
                        "Aktifkan izin 'Tampilkan di atas aplikasi lain' agar popup Vero bisa muncul otomatis!",
                        Toast.LENGTH_LONG
                    ).show()
                    openOverlayPermissionSettings()
                }
                stopService(Intent(this, VeroWakeService::class.java))
                startWakeService()
            } else {
                stopWakeService()
            }
        }

        findViewById<Button>(R.id.btnSaveSettings).setOnClickListener {
            val wake = switchWakeWord.isChecked
            saveCurrentInputsToPrefs(wake)
            updateVoicePresetLabel()
            voiceManager?.updateStatusSummary()
            if (wake) {
                if (!Settings.canDrawOverlays(this)) {
                    openOverlayPermissionSettings()
                }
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

    private fun saveCurrentInputsToPrefs(wakeEnabled: Boolean) {
        VeroPrefs.saveSettings(
            this,
            etGasUrl.text.toString(),
            etGasToken.text.toString(),
            etWakePhrases.text.toString(),
            wakeEnabled,
            etTtsApiKey.text.toString(),
            etTtsVoiceId.text.toString()
        )
    }

    private fun openOverlayPermissionSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun updateOverlayStatusUi() {
        val granted = Settings.canDrawOverlays(this)
        if (granted) {
            tvOverlayStatus.text = "🪟 Izin Muncul di Atas Aplikasi: ✅ Aktif (Siap Popup)"
            tvOverlayStatus.setTextColor(Color.parseColor("#34D399"))
            btnOverlayPermission.text = "✅ Izin Muncul di Atas Aplikasi Sudah Aktif"
            btnOverlayPermission.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#1E293B"))
            btnOverlayPermission.setTextColor(Color.parseColor("#34D399"))
        } else {
            tvOverlayStatus.text = "🪟 Izin Muncul di Atas Aplikasi: ⚠️ BELUM AKTIF (Penyebab popup terblokir!)"
            tvOverlayStatus.setTextColor(Color.parseColor("#FBBF24"))
            btnOverlayPermission.text = "🪟 Izinkan Muncul di Atas Aplikasi (Wajib untuk 'Hey Vero')"
            btnOverlayPermission.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#F59E0B"))
            btnOverlayPermission.setTextColor(Color.parseColor("#0B1120"))
        }
    }

    private fun updateTtsProviderLabel() {
        btnTtsProvider.text = when (VeroPrefs.getTtsProvider(this)) {
            1 -> "🧠 Engine: OpenAI TTS (Onyx)"
            2 -> "📱 Engine: Suara Lokal HP"
            else -> "🧠 Engine: ElevenLabs AI"
        }
    }

    private fun updateVoicePresetLabel() {
        val currentId = etTtsVoiceId.text.toString().trim()
        val preset = VeroPrefs.ELEVENLABS_MALE_PRESETS.firstOrNull { it.id == currentId }
        btnVoicePreset.text = if (preset != null) {
            "🎭 ${preset.label.substringBefore(" (")}"
        } else {
            "🎭 Custom Voice ID"
        }
    }

    private fun updateVoiceSpeedLabel() {
        val spd = VeroPrefs.getTtsSpeed(this)
        btnVoiceSpeed.text = String.format(java.util.Locale.US, "⚡ Tempo: %.2fx", spd)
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
        updateOverlayStatusUi()
        voiceManager?.updateStatusSummary()
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        voiceManager?.shutdown()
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
