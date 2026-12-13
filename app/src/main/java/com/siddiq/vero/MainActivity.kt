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
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvServiceStatus: TextView
    private lateinit var tvPpnStatus: TextView
    private lateinit var etGasUrl: EditText
    private lateinit var etGasToken: EditText
    private lateinit var etPicovoiceKey: EditText
    private lateinit var switchWakeWord: SwitchCompat

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val status = intent?.getStringExtra("status") ?: return
            tvServiceStatus.text = status
        }
    }

    private val pickPpnLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            try {
                val destFile = VeroPrefs.getInternalPpnFile(this)
                contentResolver.openInputStream(uri)?.use { input ->
                    destFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                val fileName = getFileNameFromUri(uri)
                VeroPrefs.setPpnDisplayName(this, fileName)
                refreshPpnLabel()
                Toast.makeText(this, "Model '$fileName' berhasil disimpan!", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Gagal menyalin file: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        tvPpnStatus = findViewById(R.id.tvPpnStatus)
        etGasUrl = findViewById(R.id.etGasUrl)
        etGasToken = findViewById(R.id.etGasToken)
        etPicovoiceKey = findViewById(R.id.etPicovoiceKey)
        switchWakeWord = findViewById(R.id.switchWakeWord)

        // Muat pengaturan tersimpan
        etGasUrl.setText(VeroPrefs.getGasUrl(this))
        etGasToken.setText(VeroPrefs.getGasToken(this))
        etPicovoiceKey.setText(VeroPrefs.getPicovoiceKey(this))
        switchWakeWord.isChecked = VeroPrefs.isWakeEnabled(this)
        refreshPpnLabel()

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

        findViewById<Button>(R.id.btnPickPpn).setOnClickListener {
            pickPpnLauncher.launch("*/*")
        }

        findViewById<Button>(R.id.btnSaveSettings).setOnClickListener {
            val url = etGasUrl.text.toString().trim()
            val token = etGasToken.text.toString().trim()
            val pico = etPicovoiceKey.text.toString().trim()
            val wake = switchWakeWord.isChecked

            if (wake && (pico.isEmpty() || !VeroPrefs.hasPpnModel(this))) {
                Toast.makeText(
                    this,
                    "Isi Picovoice AccessKey & pilih file .ppn dulu untuk mengaktifkan 'Hey Vero'.",
                    Toast.LENGTH_LONG
                ).show()
                switchWakeWord.isChecked = false
                VeroPrefs.saveSettings(this, url, token, pico, false)
                stopWakeService()
                return@setOnClickListener
            }

            VeroPrefs.saveSettings(this, url, token, pico, wake)
            if (wake) {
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

    private fun refreshPpnLabel() {
        if (VeroPrefs.hasPpnModel(this)) {
            val name = VeroPrefs.getPpnDisplayName(this).ifEmpty { "hey_vero_android.ppn" }
            tvPpnStatus.text = "✅ File Wake Word: $name"
        } else {
            tvPpnStatus.text = "❌ File Wake Word (.ppn): Belum dipilih"
        }
    }

    private fun getFileNameFromUri(uri: Uri): String {
        var result = "hey_vero_android.ppn"
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                result = cursor.getString(idx)
            }
        }
        return result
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
