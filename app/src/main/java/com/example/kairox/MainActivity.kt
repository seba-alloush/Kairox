package com.example.kairox

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private val prefs by lazy { getSharedPreferences("kairox_timer", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        checkExactAlarmCapability()
    }


    private fun syncTimerToWebView() {
        if (!::webView.isInitialized) return
        val end = prefs.getLong(KEY_END, 0L)
        if (end <= 0L) return
        val mode = prefs.getString(KEY_MODE, "focus") ?: "focus"
        webView.post {
            webView.evaluateJavascript(
                "window.onNativeTimerSync && window.onNativeTimerSync($end, ${System.currentTimeMillis()}, '${mode}')",
                null
            )
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
    }

    // Read-only capability check: never launches Settings or blocks app startup.
    private fun checkExactAlarmCapability(): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return try {
            (getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
        } catch (_: Exception) { false }
    }

    inner class KairoxNative {
        @JavascriptInterface
        fun scheduleAlarm(endTimeMs: Long, mode: String) {
            if (endTimeMs <= System.currentTimeMillis()) return
            val safeMode = if (mode == "focus") "focus" else "break"
            prefs.edit().putLong(KEY_END, endTimeMs).putString(KEY_MODE, safeMode).apply()
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pending = alarmPendingIntent(safeMode)
            try {
                if (Build.VERSION.SDK_INT >= 23) {
                    if (Build.VERSION.SDK_INT >= 31 && !checkExactAlarmCapability()) {
                        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endTimeMs, pending)
                    } else {
                        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endTimeMs, pending)
                    }
                } else {
                    alarmManager.setExact(AlarmManager.RTC_WAKEUP, endTimeMs, pending)
                }
            } catch (_: SecurityException) {
                try { alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endTimeMs, pending) }
                catch (_: Exception) { alarmManager.set(AlarmManager.RTC_WAKEUP, endTimeMs, pending) }
            } catch (_: Exception) {
                try { alarmManager.set(AlarmManager.RTC_WAKEUP, endTimeMs, pending) } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun cancelAlarm() {
            val manager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            try { manager.cancel(alarmPendingIntent(prefs.getString(KEY_MODE, "focus") ?: "focus")) } catch (_: Exception) {}
            try { manager.cancel(alarmPendingIntent("focus")) } catch (_: Exception) {}
            try { manager.cancel(alarmPendingIntent("break")) } catch (_: Exception) {}
            prefs.edit().remove(KEY_END).remove(KEY_MODE).apply()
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
    }
}
