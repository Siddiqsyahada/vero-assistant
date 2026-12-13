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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import androidx.core.app.NotificationCompat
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
    private var isPausedForPopup: Boolean = false
    private var popupConfirmedOpen: Boolean = false
    private val serviceHandler = Handler(Looper.getMainLooper())

    private val defaultPhoneticAliases = listOf(
        "hey vero", "hai vero", "hi vero", "hey vera", "hai vera", "hi vera",
        "hey very", "hai very", "hi very", "a very", "hay very", "eh very",
        "hey hero", "hai hero", "hi hero", "a hero",
        "hey zero", "hai zero", "hi zero", "a zero",
        "hey pharaoh", "hi pharaoh", "hey faro", "hi faro", "hey varo", "hi varo",
        "hey fero", "hi fero", "hey ferro", "hi ferro",
        "hey beryl", "hi beryl", "hey bureau", "hi bureau",
        "hey viral", "hey barrel", "hey arrow", "hey peril", "hey carol",
        "a vero", "a vera", "hay vero", "eh vero", "hey bro"
    )

    private val phoneticVeroRegex = Regex("\\b(hey|hai|hi|hay|eh|a)\\s+(v|f|b|h|z|ph)[aeiou]{1,2}[rl][aeiouy]{1,2}\\b")

    private val popupWatchdogRunnable = Runnable {
        if (isPausedForPopup && !popupConfirmedOpen) {
            isPausedForPopup = false
            broadcastStatus("⚠️ Popup terblokir! Aktifkan 'Muncul di Atas Aplikasi'")
            if (model != null && speechService == null) {
                startVoskListening()
            }
        }
    }

    private val controlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "com.siddiq.vero.PAUSE_WAKE" -> {
                    isPausedForPopup = true
                    releaseMicrophoneCompletely()
                }
                "com.siddiq.vero.POPUP_OPENED" -> {
                    popupConfirmedOpen = true
                    isPausedForPopup = true
                    serviceHandler.removeCallbacks(popupWatchdogRunnable)
                    releaseMicrophoneCompletely()
                }
                "com.siddiq.vero.RESUME_WAKE" -> {
                    isPausedForPopup = false
                    popupConfirmedOpen = false
                    serviceHandler.removeCallbacks(popupWatchdogRunnable)
                    if (model != null && speechService == null) {
                        startVoskListening()
                    }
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
            addAction("com.siddiq.vero.POPUP_OPENED")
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
        val popupChannelId = "vero_popup_trigger_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    "Vero Voice Listener",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    popupChannelId,
                    "Vero Popup Trigger",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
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
                if (!isPausedForPopup) {
                    startVoskListening()
                }
            },
            { exception ->
                broadcastStatus("⚠️ Gagal memuat model: ${exception.message}")
                stopSelf()
            }
        )
    }

    private fun startVoskListening() {
        val activeModel = model ?: return
        releaseMicrophoneCompletely()
        try {
            val recognizer = Recognizer(activeModel, 16000.0f)
            speechService = SpeechService(recognizer, 16000.0f)
            speechService?.startListening(this)
            broadcastStatus("🟢 Aktif mendengarkan '${wakePhrases.first()}'")
        } catch (e: Exception) {
            broadcastStatus("⚠️ Error mic offline: ${e.message}")
            stopSelf()
        }
    }

    private fun releaseMicrophoneCompletely() {
        try {
            speechService?.stop()
            speechService?.shutdown()
        } catch (_: Exception) {}
        speechService = null
    }

    private fun isWakePhraseDetected(spokenText: String): Boolean {
        val normalized = spokenText.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (normalized.isEmpty()) return false

        if (wakePhrases.any { phrase -> normalized.contains(phrase) }) {
            return true
        }

        val usesDefaultVero = wakePhrases.any { it.contains("vero") }
        if (usesDefaultVero) {
            if (defaultPhoneticAliases.any { alias -> normalized.contains(alias) }) {
                return true
            }
            if (phoneticVeroRegex.containsMatchIn(normalized)) {
                return true
            }
        }
        return false
    }

    private fun checkAndTrigger(jsonHypothesis: String, key: String) {
        if (isPausedForPopup || jsonHypothesis.isBlank()) return
        try {
            val text = JSONObject(jsonHypothesis).optString(key, "").trim()
            if (text.isNotEmpty()) {
                broadcastHeard(text)
            }
            if (isWakePhraseDetected(text)) {
                val now = System.currentTimeMillis()
                if (now - lastTriggerTime < 2200L) return
                lastTriggerTime = now

                isPausedForPopup = true
                popupConfirmedOpen = false
                releaseMicrophoneCompletely()

                val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(60)
                }

                launchAssistPopup()
                serviceHandler.removeCallbacks(popupWatchdogRunnable)
                serviceHandler.postDelayed(popupWatchdogRunnable, 1600L)
            }
        } catch (_: Exception) {}
    }

    private fun launchAssistPopup() {
        val popupIntent = Intent(applicationContext, AssistActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            putExtra("FROM_WAKE_WORD", true)
        }

        try {
            startActivity(popupIntent)
        } catch (_: Exception) {}

        if (!Settings.canDrawOverlays(this)) {
            try {
                val pendingPopup = PendingIntent.getActivity(
                    this,
                    99,
                    popupIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val fullNotif = NotificationCompat.Builder(this, "vero_popup_trigger_channel")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle("✨ Vero Mendengarkan")
                    .setContentText("Ketuk untuk membuka asisten suara Vero")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_CALL)
                    .setFullScreenIntent(pendingPopup, true)
                    .setAutoCancel(true)
                    .build()
                getSystemService(NotificationManager::class.java).notify(2, fullNotif)
            } catch (_: Exception) {}
        }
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

    private fun broadcastHeard(heardText: String) {
        sendBroadcast(Intent("com.siddiq.vero.SERVICE_STATUS").apply {
            setPackage(packageName)
            putExtra("heard", heardText)
        })
    }

    override fun onDestroy() {
        serviceHandler.removeCallbacksAndMessages(null)
        try {
            unregisterReceiver(controlReceiver)
        } catch (_: Exception) {}
        releaseMicrophoneCompletely()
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
