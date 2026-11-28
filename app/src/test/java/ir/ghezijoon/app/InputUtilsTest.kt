package ir.ghezijoon.app

import ir.ghezijoon.app.util.InputUtils
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class InputUtilsTest {
    @Test fun persianDigitsAndCommaAreAcceptedForTimes() {
        assertEquals(listOf("08:30", "20:00"), InputUtils.parseTimes("۸:۳۰، ۲۰:۰۰"))
    }
    @Test fun timesAreSortedUniqueAndValidated() {
        assertEquals(listOf("08:00", "20:00"), InputUtils.parseTimes("20:00,08:00,08:00"))
        assertNull(InputUtils.parseTimes("25:00"))
        assertNull(InputUtils.parseTimes("bad"))
        assertNull(InputUtils.parseTimes(""))
    }
    @Test fun jalaliDatesConvertToGregorian() {
        assertEquals(LocalDate.of(2026, 11, 27), InputUtils.parseDate("۱۴۰۵/۰۹/۰۶"))
        assertEquals(LocalDate.of(2026, 3, 21), InputUtils.parseDate("1405-01-01"))
        assertEquals(LocalDate.of(2024, 3, 20), InputUtils.parseDate("1403/01/01"))
        assertEquals(LocalDate.of(2021, 3, 20), InputUtils.parseDate("1399/12/30"))
        assertEquals(LocalDate.of(2025, 3, 20), InputUtils.parseDate("1403/12/30"))
        assertNull(InputUtils.parseDate("1404/12/30")) // 1404 is not a leap year
    }
    @Test fun gregorianDatesStillWork() {
        assertEquals(LocalDate.of(2026, 11, 27), InputUtils.parseDate("2026-11-27"))
        assertEquals(LocalDate.of(2026, 11, 27), InputUtils.parseDate("2026/11/27"))
        assertNull(InputUtils.parseDate("2026-13-01"))
        assertNull(InputUtils.parseDate("abc"))
    }
}
