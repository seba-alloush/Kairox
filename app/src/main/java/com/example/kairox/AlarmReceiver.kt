package com.example.kairox

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val mode = if (intent.getStringExtra(EXTRA_MODE) == "focus") "focus" else "break"
        val channelId = CHANNEL_ID
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val channel = NotificationChannel(
                channelId, "Kairox timer alarms", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Focus and break timer completion"
                setSound(alarmSound, audioAttributes)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 250, 500, 250, 700)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(true)
            }
            notificationManager.createNotificationChannel(channel)
        }

        val openApp = PendingIntent.getActivity(
            context, 4103,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        )
        val title = if (mode == "focus") "انتهى وقت التركيز" else "انتهى وقت الاستراحة"
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Kairox")
            .setContentText(title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(title))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .setFullScreenIntent(openApp, true)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            builder.setSound(alarmSound)
                .setVibrate(longArrayOf(0, 500, 250, 500, 250, 700))
                .setDefaults(NotificationCompat.DEFAULT_LIGHTS)
        }

        try {
            NotificationManagerCompat.from(context).notify(
                if (mode == "focus") 4102 else 4104, builder.build()
            )
        } catch (_: SecurityException) {
            // Notification permission is controlled by the user; do not crash the receiver.
        }

        try {
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 250, 500, 250, 700), -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(longArrayOf(0, 500, 250, 500, 250, 700), -1)
            }
        } catch (_: Exception) {
        }

        val prefs = context.getSharedPreferences("kairox_timer", Context.MODE_PRIVATE)
        val completedAt = prefs.getLong(MainActivity.KEY_END, 0L)
        if (mode == "focus" && completedAt > 0L) {
            val minutes = prefs.getInt(MainActivity.KEY_FOCUS_MINUTES, 25).coerceAtLeast(1)
            prefs.edit()
                .putString(MainActivity.KEY_PENDING_COMPLETION_ID, completedAt.toString())
                .putString(MainActivity.KEY_PENDING_COMPLETION_MODE, mode)
                .putInt(MainActivity.KEY_PENDING_COMPLETION_MINUTES, minutes)
                .remove(MainActivity.KEY_END)
                .remove(MainActivity.KEY_MODE)
                .apply()
        } else {
            prefs.edit().remove(MainActivity.KEY_END).remove(MainActivity.KEY_MODE).apply()
        }
    }

    companion object {
        const val EXTRA_MODE = "mode"
        private const val CHANNEL_ID = "kairox_timer_alarm_v3"
    }
}
