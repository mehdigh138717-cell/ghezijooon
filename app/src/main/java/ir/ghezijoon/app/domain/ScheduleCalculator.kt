package ir.ghezijoon.app.domain

import ir.ghezijoon.app.data.Medication
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Pure schedule calculation: device-local wall-clock times are converted using the current zone. */
object ScheduleCalculator {
    fun occurrences(m: Medication, fromDate: LocalDate, days: Int, zone: ZoneId, afterMillis: Long): List<Long> {
        if (!m.enabled || days < 0) return emptyList()
        val result = sortedSetOf<Long>()
        for (offset in 0..days) {
            val date = fromDate.plusDays(offset.toLong())
            if (date.toString() < m.startDate || (m.endDate.isNotBlank() && date.toString() > m.endDate) || !m.activeOn(date.dayOfWeek)) continue
            m.timeList().forEach { text ->
                val time = runCatching { LocalTime.parse(text) }.getOrNull() ?: return@forEach
                val instant = runCatching { date.atTime(time).atZone(zone).toInstant().toEpochMilli() }.getOrNull() ?: return@forEach
                if (instant > afterMillis) result += instant
            }
        }
        return result.toList()
    }
}

object DoseStatus {
    const val PENDING = "PENDING"
    const val TAKEN = "TAKEN"
    const val DECLINED = "DECLINED"
    const val CANCELLED = "CANCELLED"
    fun canTransition(current: String, target: String): Boolean = current == PENDING && target in setOf(TAKEN, DECLINED)
    fun occurrenceKey(medicationId: Long, scheduledAt: Long) = "${medicationId}_${scheduledAt}"
    fun snoozeAt(nowMillis: Long, minutes: Int): Long? = if (minutes in setOf(5, 10, 15, 30)) nowMillis + minutes * 60_000L else null
}
