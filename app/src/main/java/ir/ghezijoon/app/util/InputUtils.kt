package ir.ghezijoon.app.util

import java.time.LocalDate
import java.util.Locale

/** Pure (Android-free) helpers for reading what the user types: Persian digits, Persian comma, Jalali dates. */
object InputUtils {
    private val TIME = Regex("^(\\d{1,2}):(\\d{2})$")
    private val DATE = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$")
    private val JALALI_LEAP_REMAINDERS = setOf(1, 5, 9, 13, 17, 22, 26, 30)

    /** Persian/Arabic-Indic digits -> ASCII, Persian comma/semicolon -> ',', invisible RTL marks removed. */
    fun normalize(text: String): String = buildString(text.length) {
        for (c in text) {
            when (c) {
                in '۰'..'۹' -> append('0' + (c - '۰'))
                in '٠'..'٩' -> append('0' + (c - '٠'))
                '،', '٬', '؛', ';' -> append(',')
                '٫', '：' -> append(':')
                '​', '‌', '‍', '‎', '‏' -> Unit
                else -> append(c)
            }
        }
    }.trim()

    /** "8:30، ۲۰:۰۰" -> ["08:30", "20:00"] (sorted, unique); null when any entry is invalid or none given. */
    fun parseTimes(text: String): List<String>? {
        val parts = normalize(text).replace(Regex("\\s+"), ",").split(',').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val result = sortedSetOf<String>()
        for (part in parts) {
            val match = TIME.matchEntire(part) ?: return null
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            if (hour !in 0..23 || minute !in 0..59) return null
            result += String.format(Locale.ROOT, "%02d:%02d", hour, minute)
        }
        return result.toList()
    }

    /** Accepts Gregorian (2026-11-27) or Jalali (1405/09/06, Persian digits allowed); null when invalid. */
    fun parseDate(text: String): LocalDate? {
        val cleaned = normalize(text).replace('/', '-').replace('.', '-')
        val match = DATE.matchEntire(cleaned) ?: return null
        val year = match.groupValues[1].toInt()
        val month = match.groupValues[2].toInt()
        val day = match.groupValues[3].toInt()
        return try {
            if (year < 1700) jalaliToGregorian(year, month, day) else LocalDate.of(year, month, day)
        } catch (e: Exception) { null }
    }

    /** 33-year-cycle rule; matches the official calendar for years 1178..1633. */
    fun isJalaliLeap(year: Int): Boolean = (year % 33) in JALALI_LEAP_REMAINDERS

    fun jalaliToGregorian(jy: Int, jm: Int, jd: Int): LocalDate {
        require(jy in 1200..1699 && jm in 1..12)
        val monthLength = when {
            jm <= 6 -> 31
            jm <= 11 -> 30
            else -> if (isJalaliLeap(jy)) 30 else 29
        }
        require(jd in 1..monthLength)
        // Anchor: 1 Farvardin 1405 = 2026-03-21.
        var days = 0L
        if (jy >= 1405) {
            for (y in 1405 until jy) days += if (isJalaliLeap(y)) 366 else 365
        } else {
            for (y in jy until 1405) days -= if (isJalaliLeap(y)) 366 else 365
        }
        for (m in 1 until jm) days += if (m <= 6) 31 else 30
        days += jd - 1
        return LocalDate.of(2026, 3, 21).plusDays(days)
    }
}
