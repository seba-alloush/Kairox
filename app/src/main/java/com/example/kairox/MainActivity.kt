package com.example.kairox

import android.Manifest
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private val prefs by lazy { getSharedPreferences("kairox_timer", Context.MODE_PRIVATE) }
    @Volatile private var exactAlarmPromptShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        requestNotificationPermission()
        webView = WebView(this)
        setContentView(webView)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.mediaPlaybackRequiresUserGesture = false
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                syncTimerToWebView()
            }
        }
        webView.addJavascriptInterface(KairoxNative(), "KairoxNative")
        webView.loadUrl("file:///android_asset/index.html")
    }

    override fun onResume() {
        super.onResume()
        syncTimerToWebView()
    }

    private fun syncTimerToWebView() {
        if (!::webView.isInitialized) return
        val completionId = prefs.getString(KEY_PENDING_COMPLETION_ID, null)
        if (!completionId.isNullOrBlank()) {
            val completedMode = prefs.getString(KEY_PENDING_COMPLETION_MODE, "focus") ?: "focus"
            val minutes = prefs.getInt(KEY_PENDING_COMPLETION_MINUTES, 25).coerceAtLeast(1)
            webView.post {
                webView.evaluateJavascript(
                    "window.onNativeTimerCompleted && window.onNativeTimerCompleted('$completionId', $minutes, '$completedMode')",
                    null
                )
            }
            return
        }
        val end = prefs.getLong(KEY_END, 0L)
        if (end <= 0L) return
        val mode = prefs.getString(KEY_MODE, "focus") ?: "focus"
        webView.post {
            webView.evaluateJavascript(
                "window.onNativeTimerSync && window.onNativeTimerSync($end, ${System.currentTimeMillis()}, '$mode')",
                null
            )
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    private fun canScheduleExactAlarms(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return try {
            (getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
        } catch (_: Exception) {
            false
        }
    }

    private fun showExactAlarmFallbackPrompt() {
        if (exactAlarmPromptShown || isFinishing || isDestroyed) return
        exactAlarmPromptShown = true
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            AlertDialog.Builder(this)
                .setTitle("السماح بالمنبّهات الدقيقة")
                .setMessage("تم ضبط منبّه بديل، لكن Android قد يؤخره. للسماح بوصول المنبّه في موعده، فعّلي «السماح بضبط المنبّهات» لتطبيق Kairox من الإعدادات.")
                .setPositiveButton("فتح الإعدادات") { _, _ ->
                    try {
                        if (Build.VERSION.SDK_INT >= 31) {
                            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:$packageName")))
                        }
                    } catch (_: Exception) {
                        Toast.makeText(this, "افتحي إعدادات Kairox وفعّلي المنبّهات الدقيقة", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("متابعة بالمنبّه البديل", null)
                .show()
        }
    }

    inner class KairoxNative {
        @JavascriptInterface
        fun scheduleAlarm(endTimeMs: Long, mode: String, focusMinutes: Int): Boolean {
            if (endTimeMs <= System.currentTimeMillis()) return false
            val safeMode = if (mode == "focus") "focus" else "break"
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pending = alarmPendingIntent(safeMode)
            prefs.edit().putLong(KEY_END, endTimeMs).putString(KEY_MODE, safeMode).putInt(KEY_FOCUS_MINUTES, focusMinutes.coerceIn(1, 240)).apply()

            var exactScheduled = canScheduleExactAlarms()
            val scheduled = try {
                if (Build.VERSION.SDK_INT >= 23) {
                    if (Build.VERSION.SDK_INT >= 31 && !exactScheduled) {
                        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endTimeMs, pending)
                    } else {
                        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endTimeMs, pending)
                    }
                } else {
                    alarmManager.setExact(AlarmManager.RTC_WAKEUP, endTimeMs, pending)
                }
                true
            } catch (_: SecurityException) {
                exactScheduled = false
                try {
                    if (Build.VERSION.SDK_INT >= 23) {
                        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endTimeMs, pending)
                    } else {
                        alarmManager.set(AlarmManager.RTC_WAKEUP, endTimeMs, pending)
                    }
                    true
                } catch (_: Exception) {
                    false
                }
            } catch (_: Exception) {
                false
            }

            runOnUiThread {
                if (scheduled && exactScheduled) {
                    Toast.makeText(this@MainActivity, "تم ضبط المنبّه", Toast.LENGTH_SHORT).show()
                } else if (scheduled) {
                    Toast.makeText(this@MainActivity, "تم ضبط منبّه بديل؛ قد يتأخر", Toast.LENGTH_LONG).show()
                    showExactAlarmFallbackPrompt()
                } else {
                    Toast.makeText(this@MainActivity, "تعذّر ضبط المنبّه. تحققي من أذونات التطبيق.", Toast.LENGTH_LONG).show()
                }
            }
            if (!scheduled) prefs.edit().remove(KEY_END).remove(KEY_MODE).apply()
            return scheduled
        }

        @JavascriptInterface
        fun acknowledgeCompletion(completionId: String): Boolean {
            if (prefs.getString(KEY_PENDING_COMPLETION_ID, null) != completionId) return false
            prefs.edit().remove(KEY_PENDING_COMPLETION_ID)
                .remove(KEY_PENDING_COMPLETION_MODE)
                .remove(KEY_PENDING_COMPLETION_MINUTES).apply()
            return true
        }

        @JavascriptInterface
        fun cancelAlarm(): Boolean {
            val hadAlarm = prefs.contains(KEY_END)
            val manager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val cancelled = try {
                manager.cancel(alarmPendingIntent("focus"))
                manager.cancel(alarmPendingIntent("break"))
                true
            } catch (_: Exception) {
                false
            }
            prefs.edit().remove(KEY_END).remove(KEY_MODE).apply()
            if (hadAlarm) runOnUiThread {
                Toast.makeText(this@MainActivity,
                    if (cancelled) "تم إلغاء المنبّه" else "تعذّر إلغاء المنبّه",
                    Toast.LENGTH_SHORT).show()
            }
            return cancelled
        }
    }

    private fun alarmPendingIntent(mode: String): PendingIntent {
        val intent = Intent(this, AlarmReceiver::class.java).putExtra(AlarmReceiver.EXTRA_MODE, mode)
        return PendingIntent.getBroadcast(
            this, if (mode == "focus") 4102 else 4104, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        )
    }

    companion object {
        const val KEY_END = "end_time_ms"
        const val KEY_MODE = "timer_mode"
        const val KEY_FOCUS_MINUTES = "focus_minutes"
        const val KEY_PENDING_COMPLETION_ID = "pending_completion_id"
        const val KEY_PENDING_COMPLETION_MODE = "pending_completion_mode"
        const val KEY_PENDING_COMPLETION_MINUTES = "pending_completion_minutes"
        private const val REQUEST_NOTIFICATIONS = 1001
    }
}
