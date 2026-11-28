package ir.ghezijoon.app.alarm

import android.content.Context
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Lightweight persistent state plus a consistent Logcat trail for alarm diagnosis. */
object AlarmDiagnostics {
    const val TAG = "GHEZI_JOON_ALARM"
    private const val PREFS = "ghezi_alarm_diagnostics"

    fun record(context: Context, event: String, key: String? = null, detail: String? = null) {
        val safeKey = key ?: "-"
        val safeDetail = detail ?: ""
        val line = "$event key=$safeKey $safeDetail".trim()
        Log.i(TAG, line)
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("last_event", event)
                .putString("last_key", safeKey)
                .putString("last_detail", safeDetail)
                .putLong("last_at", System.currentTimeMillis())
                .putLong("count", context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("count", 0L) + 1L)
                .apply()
        }.onFailure { Log.e(TAG, "diagnostic persistence failed event=$event", it) }
    }

    fun error(context: Context, event: String, key: String? = null, error: Throwable) {
        Log.e(TAG, "$event key=${key ?: "-"}: ${error.message}", error)
        record(context, "ERROR:$event", key, error.javaClass.simpleName + ": " + (error.message ?: "no message"))
    }

    fun snapshot(context: Context): String {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val at = p.getLong("last_at", 0L)
        val time = if (at == 0L) "هرگز" else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(at))
        return "آخرین رویداد: ${p.getString("last_event", "-")}\nدارو/کلید: ${p.getString("last_key", "-")}\nزمان: $time\nکل رویدادها: ${p.getLong("count", 0L)}\nجزئیات: ${p.getString("last_detail", "-")}"
    }
}
