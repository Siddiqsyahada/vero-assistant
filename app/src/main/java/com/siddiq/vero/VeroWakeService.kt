package com.siddiq.vero

import ai.picovoice.porcupine.PorcupineManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat

class VeroWakeService : Service() {

    private var porcupineManager: PorcupineManager? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        acquireLightWakeLock()
        initWakeWord()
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
            .setContentTitle("Vero Siaga")
            .setContentText("Mendengarkan panggilan 'Hey Vero'")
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

    private fun initWakeWord() {
        val picoKey = VeroPrefs.getPicovoiceKey(this)
        val internalPpn = VeroPrefs.getInternalPpnFile(this)
        val keywordPath = if (internalPpn.exists()) internalPpn.absolutePath else "hey_vero_android.ppn"

        if (picoKey.isEmpty()) {
            broadcastStatus("⚠️ Gagal: Picovoice AccessKey kosong")
            stopSelf()
            return
        }

        try {
            porcupineManager = PorcupineManager.Builder()
                .setAccessKey(picoKey)
                .setKeywordPath(keywordPath)
                .setSensitivity(0.65f)
                .build(applicationContext) {
                    // Getar singkat 60ms saat kata kunci terdeteksi
                    val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vibrator.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(60)
                    }

                    // Munculkan popup Vero di atas layar kunci
                    val popup = Intent(applicationContext, AssistActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        putExtra("FROM_WAKE_WORD", true)
                    }
                    startActivity(popup)
                }
            porcupineManager?.start()
            broadcastStatus("🟢 Aktif mendengarkan 'Hey Vero'")
        } catch (e: Exception) {
            broadcastStatus("⚠️ Error Wake Word: ${e.message}")
            stopSelf()
        }
    }

    private fun broadcastStatus(msg: String) {
        sendBroadcast(Intent("com.siddiq.vero.SERVICE_STATUS").apply {
            setPackage(packageName)
            putExtra("status", msg)
        })
    }

    override fun onDestroy() {
        try {
            porcupineManager?.stop()
            porcupineManager?.delete()
        } catch (_: Exception) {}
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
