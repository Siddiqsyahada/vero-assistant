package com.siddiq.vero

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

class VeroWakeService : Service(), RecognitionListener {

    private var model: Model? = null
    private var speechService: SpeechService? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wakePhrases: List<String> = listOf("hey vero", "hai vero")
    private var lastTriggerTime: Long = 0L

    private val controlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "com.siddiq.vero.PAUSE_WAKE" -> {
                    try {
                        speechService?.setPause(true)
                    } catch (_: Exception) {}
                }
                "com.siddiq.vero.RESUME_WAKE" -> {
                    try {
                        speechService?.setPause(false)
                    } catch (_: Exception) {}
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        wakePhrases = VeroPrefs.getWakePhraseList(this)
        startForegroundNotification()
        acquireLightWakeLock()
        registerControlReceiver()
        initVoskOfflineModel()
    }

    private fun registerControlReceiver() {
        val filter = IntentFilter().apply {
            addAction("com.siddiq.vero.PAUSE_WAKE")
            addAction("com.siddiq.vero.RESUME_WAKE")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(controlReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(controlReceiver, filter)
        }
    }

    private fun startForegroundNotification() {
        val channelId = "vero_wake_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Vero Voice Listener",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Vero Siaga (Offline)")
            .setContentText("Mendengarkan panggilan '${wakePhrases.first()}'")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notif)
        }
    }

    private fun acquireLightWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Vero::WakeWordLock").apply {
                acquire()
            }
        } catch (_: Exception) {}
    }

    private fun initVoskOfflineModel() {
        broadcastStatus("⏳ Menyiapkan model suara offline...")
        StorageService.unpack(
            this,
            "model-en-us",
            "model",
            { unpackedModel ->
                this.model = unpackedModel
                startVoskListening()
            },
            { exception ->
                broadcastStatus("⚠️ Gagal memuat model: ${exception.message}")
                stopSelf()
            }
        )
    }

    private fun startVoskListening() {
        val activeModel = model ?: return
        try {
            // Gunakan grammar terbatas agar hemat RAM dan fokus pada frasa pemicu + [unk]
            val grammarArray = JSONArray()
            for (phrase in wakePhrases) {
                grammarArray.put(phrase)
            }
            grammarArray.put("[unk]")

            val recognizer = Recognizer(activeModel, 16000.0f, grammarArray.toString())
            speechService = SpeechService(recognizer, 16000.0f)
            speechService?.startListening(this)
            broadcastStatus("🟢 Aktif mendengarkan '${wakePhrases.first()}'")
        } catch (e: Exception) {
            broadcastStatus("⚠️ Error mic offline: ${e.message}")
            stopSelf()
        }
    }

    private fun checkAndTrigger(jsonHypothesis: String, key: String) {
        if (jsonHypothesis.isBlank()) return
        try {
            val text = JSONObject(jsonHypothesis).optString(key, "").lowercase().trim()
            if (text.isEmpty()) return

            val matched = wakePhrases.any { phrase -> text.contains(phrase) }
            if (matched) {
                val now = System.currentTimeMillis()
                if (now - lastTriggerTime < 2200L) return
                lastTriggerTime = now

                // Jeda Vosk segera agar AssistActivity bisa memakai mikrofon
                try {
                    speechService?.setPause(true)
                } catch (_: Exception) {}

                val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(60)
                }

                val popup = Intent(applicationContext, AssistActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("FROM_WAKE_WORD", true)
                }
                startActivity(popup)
            }
        } catch (_: Exception) {}
    }

    override fun onPartialResult(hypothesis: String?) {
        if (hypothesis != null) checkAndTrigger(hypothesis, "partial")
    }

    override fun onResult(hypothesis: String?) {
        if (hypothesis != null) checkAndTrigger(hypothesis, "text")
    }

    override fun onFinalResult(hypothesis: String?) {
        if (hypothesis != null) checkAndTrigger(hypothesis, "text")
    }

    override fun onError(exception: Exception?) {
        broadcastStatus("⚠️ Error listener: ${exception?.message}")
    }

    override fun onTimeout() {}

    private fun broadcastStatus(msg: String) {
        sendBroadcast(Intent("com.siddiq.vero.SERVICE_STATUS").apply {
            setPackage(packageName)
            putExtra("status", msg)
        })
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(controlReceiver)
        } catch (_: Exception) {}
        try {
            speechService?.stop()
            speechService?.shutdown()
        } catch (_: Exception) {}
        try {
            model?.close()
        } catch (_: Exception) {}
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
