package com.govorun.lite.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.govorun.lite.R

/**
 * Keeps the microphone available when the keyboard window disappears: Android 12+ mutes a
 * recording as soon as the app stops being in the foreground. Started only while the
 * «Фоновая диктовка» setting is on.
 */
class BackgroundDictationService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null


    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, notification())
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Диктовка", NotificationManager.IMPORTANCE_LOW)
                .apply { setSound(null, null); enableVibration(false) })
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_bird_24)
            .setContentTitle("Говорун слушает")
            .setContentText("Запись идёт, даже когда клавиатура скрыта")
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "govorun_dictation"
        private const val NOTIFICATION_ID = 4242

        /** A refused start leaves the previous behaviour: the recording ends with the window. */
        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, BackgroundDictationService::class.java))
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BackgroundDictationService::class.java))
        }
    }
}
