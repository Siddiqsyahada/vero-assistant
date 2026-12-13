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
    private lateinit var etGasUrl: EditText
    private lateinit var etGasToken: EditText
    private lateinit var etWakePhrases: EditText
    private lateinit var switchWakeWord: SwitchCompat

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
        etGasUrl = findViewById(R.id.etGasUrl)
        etGasToken = findViewById(R.id.etGasToken)
        etWakePhrases = findViewById(R.id.etWakePhrases)
        switchWakeWord = findViewById(R.id.switchWakeWord)

        etGasUrl.setText(VeroPrefs.getGasUrl(this))
        etGasToken.setText(VeroPrefs.getGasToken(this))
        etWakePhrases.setText(VeroPrefs.getWakePhrasesRaw(this))
        switchWakeWord.isChecked = VeroPrefs.isWakeEnabled(this)

        requestNeededPermissions()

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

        findViewById<Button>(R.id.btnSaveSettings).setOnClickListener {
            val url = etGasUrl.text.toString().trim()
            val token = etGasToken.text.toString().trim()
            val phrases = etWakePhrases.text.toString().trim()
            val wake = switchWakeWord.isChecked

            VeroPrefs.saveSettings(this, url, token, phrases, wake)
            if (wake) {
                // Restart service supaya grammar kata pemicu terbaru langsung diterapkan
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

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: Exception) {}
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
