package ir.ghezijoon.app.util

import java.time.*
import java.util.Locale

object DateUtils {
    fun time(millis: Long): String = java.text.SimpleDateFormat("HH:mm", Locale("fa", "IR")).format(java.util.Date(millis))
    fun time(context: android.content.Context, millis: Long): String = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(millis))
    fun dayRange(date: LocalDate = LocalDate.now()): Pair<Long, Long> {
        val zone = ZoneId.systemDefault()
        return date.atStartOfDay(zone).toInstant().toEpochMilli() to date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    /** Today in the Persian (Jalali) calendar, e.g. «جمعه ۶ آذر ۱۴۰۵». java.util.Calendar has no Persian calendar on Android, ICU does. */
    fun jalaliToday(): String = try {
        android.icu.text.SimpleDateFormat("EEEE d MMMM yyyy", android.icu.util.ULocale("fa_IR@calendar=persian")).format(java.util.Date())
    } catch (_: Exception) { "امروز" }
}
