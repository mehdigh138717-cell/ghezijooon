package ir.ghezijoon.app

import ir.ghezijoon.app.data.Medication
import ir.ghezijoon.app.domain.DoseStatus
import ir.ghezijoon.app.domain.ScheduleCalculator
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class SchedulingTest {
    @Test fun weekdaysAndDateWindowAreApplied() {
        // Monday and Wednesday only, beginning Wednesday and ending that Friday.
        val m = Medication(name="دارو", times="08:00,20:00", startDate="2026-01-07", endDate="2026-01-09", weekdays=(1 shl ((DayOfWeek.MONDAY.value + 1) % 7)) or (1 shl ((DayOfWeek.WEDNESDAY.value + 1) % 7)))
        val occurrences = ScheduleCalculator.occurrences(m, LocalDate.parse("2026-01-05"), 8, ZoneId.of("Europe/Amsterdam"), 0L)
        assertEquals(2, occurrences.size) // Only the two Wednesday dose times fall inside the date window
    }

    @Test fun parsedTimesAreSortedAndMalformedEntriesIgnored() {
        val m=Medication(name="a",times="20:00,08:00,bad",startDate="2026-01-01")
        assertEquals(listOf("08:00","20:00"),m.timeList())
    }

    @Test fun duplicateInputsProduceUniqueTimestampOccurrences() {
        val m=Medication(name="a",times="08:00,08:00",startDate="2026-01-05",weekdays=127)
        val result=ScheduleCalculator.occurrences(m,LocalDate.parse("2026-01-05"),0,ZoneId.of("UTC"),0)
        assertEquals(1,result.size)
    }

    @Test fun alreadyElapsedOccurrencesAreNotScheduled() {
        val m=Medication(name="a",times="08:00",startDate="2026-01-05",weekdays=127)
        val today=LocalDate.parse("2026-01-05")
        val after=today.atTime(9,0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertTrue(ScheduleCalculator.occurrences(m,today,0,ZoneId.of("UTC"),after).isEmpty())
    }

    @Test fun allSevenPersianWeekdayBitsMapIndependently() {
        val orderedDays = listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
        orderedDays.forEachIndexed { bit, selected ->
            val medication = Medication(name = "weekday", times = "08:00", startDate = "2026-01-01", weekdays = 1 shl bit)
            orderedDays.forEach { day -> assertEquals("bit=$bit day=$day", day == selected, medication.activeOn(day)) }
        }
    }

    @Test fun localWallClockScheduleUsesZoneRulesAcrossDaylightSaving() {
        val medication = Medication(name = "DST", times = "08:00", startDate = "2026-03-29", weekdays = 1 shl 1)
        val date = LocalDate.parse("2026-03-29")
        val at = ScheduleCalculator.occurrences(medication, date, 0, ZoneId.of("Europe/Amsterdam"), 0L).single()
        assertEquals(Instant.parse("2026-03-29T06:00:00Z").toEpochMilli(), at)
    }

    @Test fun statusAndSnoozeRulesAreStable() {
        assertTrue(DoseStatus.canTransition("PENDING","TAKEN"))
        assertTrue(DoseStatus.canTransition("PENDING","DECLINED"))
        assertFalse(DoseStatus.canTransition("TAKEN","DECLINED"))
        assertEquals("12_123",DoseStatus.occurrenceKey(12,123))
        assertEquals(600_000L,DoseStatus.snoozeAt(0,10))
        assertNull(DoseStatus.snoozeAt(0,7))
    }
}
