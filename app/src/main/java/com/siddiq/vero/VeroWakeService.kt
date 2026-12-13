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
    private var isPausedForPopup: Boolean = false
    private var popupConfirmedOpen: Boolean = false
    private val serviceHandler = Handler(Looper.getMainLooper())

    // Sliding window buffer untuk menggabungkan kata yang terpotong jeda (misal "hay" lalu "zero"/"vera")
    private var previousChunkText: String = ""
    private var previousChunkTime: Long = 0L

    private val veroSecondWordPhonetics = listOf(
        "vero", "vera", "very", "zero", "hero", "arrow", "bureau", "pharaoh",
        "ferry", "berry", "barry", "larry", "terry", "jerry", "perry", "carol",
        "barrel", "viral", "bro", "pro", "row", "rose", "road", "role", "roll",
        "will", "well", "where", "wear", "fair", "fear", "four", "for", "free",
        "from", "world", "word", "work", "there", "you", "your", "go", "no",
        "know", "so", "show", "low", "law", "raw", "draw", "jarvis"
    )

    private val wakePrefixes = listOf("hey", "hi", "hay", "a", "eh", "okay", "ok")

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
                    previousChunkText = ""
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

    private fun buildWakeGrammarJson(): String {
        val candidates = LinkedHashSet<String>()
        for (phrase in wakePhrases) {
            candidates.add(phrase)
            for (word in phrase.split(" ")) {
                if (word.isNotBlank()) candidates.add(word.trim())
            }
        }
        for (prefix in wakePrefixes) {
            candidates.add(prefix)
            for (second in veroSecondWordPhonetics) {
                candidates.add("$prefix $second")
            }
        }
        // [unk] menangkap kata di luar kamus Inggris (seperti nama "vero" dengan logat Indonesia)
        candidates.add("[unk]")

        val arr = JSONArray()
        for (item in candidates) {
            arr.put(item)
        }
        return arr.toString()
    }

    private fun startVoskListening() {
        val activeModel = model ?: return
        releaseMicrophoneCompletely()
        try {
            val recognizer = try {
                Recognizer(activeModel, 16000.0f, buildWakeGrammarJson())
            } catch (_: Exception) {
                Recognizer(activeModel, 16000.0f)
            }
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

    private fun isWakePhraseDetected(rawText: String): Boolean {
        val clean = rawText.lowercase().replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return false

        // 1. Cek pola "hey/hi/hay + [unk]" (Vosk menangkap "hey" + nama "vero" non-Inggris)
        val usesDefaultVero = wakePhrases.any { it.contains("vero") }
        if (usesDefaultVero) {
            if (Regex("\\b(hey|hi|hay|eh|a)\\s+\\[unk\\]").containsMatchIn(clean)) {
                return true
            }
        }

        val normalized = clean
            .replace("[unk]", " ")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (normalized.isEmpty()) return false

        // 2. Cocokkan frasa custom user secara langsung
        if (wakePhrases.any { phrase -> normalized.contains(phrase) }) {
            return true
        }

        // 3. Cocokkan kombinasi awalan "hey/hai/hi" + kemiripan fonetik "vero"
        if (usesDefaultVero) {
            for (prefix in wakePrefixes) {
                for (second in veroSecondWordPhonetics) {
                    if (normalized.contains("$prefix $second")) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun checkAndTrigger(jsonHypothesis: String, key: String, isFinal: Boolean) {
        if (isPausedForPopup || jsonHypothesis.isBlank()) return
        try {
            val text = JSONObject(jsonHypothesis).optString(key, "").trim()
            if (text.isEmpty()) return

            val displayClean = text.replace("[unk]", "(vero?)").trim()
            broadcastHeard(displayClean)

            val now = System.currentTimeMillis()
            val combinedWindow = if (previousChunkText.isNotEmpty() && (now - previousChunkTime) < 2600L) {
                "$previousChunkText $text"
            } else {
                text
            }

            if (isFinal) {
                previousChunkText = text
                previousChunkTime = now
            }

            if (isWakePhraseDetected(text) || isWakePhraseDetected(combinedWindow)) {
                if (now - lastTriggerTime < 2200L) return
                lastTriggerTime = now
                previousChunkText = ""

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
        if (hypothesis != null) checkAndTrigger(hypothesis, "partial", false)
    }

    override fun onResult(hypothesis: String?) {
        if (hypothesis != null) checkAndTrigger(hypothesis, "text", true)
    }

    override fun onFinalResult(hypothesis: String?) {
        if (hypothesis != null) checkAndTrigger(hypothesis, "text", true)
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
