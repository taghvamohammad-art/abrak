package ir.abrak.parent

import ir.abrak.core.ApiException
import ir.abrak.core.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.time.LocalDate

class FormatTest {
    private val now = Instant.parse("2026-11-12T10:00:00Z")

    @Test
    fun parsesGoTimestamps() {
        assertEquals(Instant.parse("2026-11-12T06:53:08.930246Z"), Format.parseTime("2026-11-12T10:23:08.930246+03:30"))
        assertEquals(Instant.parse("2026-11-12T10:00:00Z"), Format.parseTime("2026-11-12T10:00:00Z"))
        assertNull(Format.parseTime("0001-01-01T00:00:00Z"))
        assertNull(Format.parseTime(""))
        assertNull(Format.parseTime("yesterday"))
    }

    @Test
    fun relativeTime() {
        assertEquals("همین الان", Format.ago("2026-11-12T09:59:30Z", now))
        assertEquals("۵ دقیقه پیش", Format.ago("2026-11-12T09:55:00Z", now))
        assertEquals("۳ ساعت پیش", Format.ago("2026-11-12T06:10:00Z", now))
        assertEquals("۲ روز پیش", Format.ago("2026-11-10T09:00:00Z", now))
        assertEquals("همین الان", Format.ago("2026-11-12T10:05:00Z", now)) // phone clock behind the server
        assertEquals("نامشخص", Format.ago("0001-01-01T00:00:00Z", now))
    }

    @Test
    fun minutesUntilRoundsUp() {
        assertEquals(10, Format.minutesUntil("2026-11-12T10:10:00Z", now))
        assertEquals(1, Format.minutesUntil("2026-11-12T10:00:20Z", now))
        assertEquals(0, Format.minutesUntil("2026-11-12T09:00:00Z", now))
    }

    @Test
    fun timeInput() {
        assertEquals("07:30", Format.time("7", "30"))
        assertEquals("22:00", Format.time("۲۲", ""))
        assertNull(Format.time("24", "00"))
        assertNull(Format.time("12", "60"))
        assertNull(Format.time("", "10"))
        assertTrue(Format.validTime("23:59"))
        assertFalse(Format.validTime("7:30"))
    }

    @Test
    fun scheduleText() {
        assertEquals("هر روز", Format.days(emptyList()))
        assertEquals("هر روز", Format.days(listOf(0, 1, 2, 3, 4, 5, 6)))
        // Saturday (6) comes first in a Persian week, Friday (5) last.
        assertEquals("ش ی ج", Format.days(listOf(5, 0, 6)))
        assertEquals("۲۲:۰۰ تا ۰۷:۰۰ (تا فردا) · هر روز", Format.scheduleLine(Schedule(start = "22:00", end = "07:00")))
        assertEquals("۰۸:۰۰ تا ۱۳:۰۰ · ش ی", Format.scheduleLine(Schedule(start = "08:00", end = "13:00", days = listOf(6, 0))))
    }

    @Test
    fun birthYear() {
        val today = LocalDate.of(2026, 11, 12)
        assertEquals(0, Format.birthYearFromInput("", today))
        assertEquals(2015, Format.birthYearFromInput("۱۳۹۴", today))
        assertNull(Format.birthYearFromInput("1350", today)) // 50 years old: not a child
        assertNull(Format.birthYearFromInput("2015", today)) // Gregorian typed by mistake
        assertNull(Format.birthYearFromInput("abc", today))
        assertEquals("۱۳۹۴", Format.birthYearToInput(2015))
        assertEquals("", Format.birthYearToInput(0))
        assertEquals(11, Format.age(2015, today))
        assertNull(Format.age(0, today))
    }

    @Test
    fun errors() {
        assertEquals("خطای سرور (۵۰۰)", Format.error(ApiException(500, "x")))
        assertTrue(Format.error(IOException("timeout")).contains("اینترنت"))
        assertTrue(Format.alertSerious("tamper"))
        assertFalse(Format.alertSerious("back_online"))
        assertEquals("هشدار", Format.alertTitle("something_new"))
    }

    @Test
    fun phoneNumbers() {
        assertEquals("09121234567", Format.phone("۰۹۱۲ ۱۲۳-۴۵۶۷"))
        assertEquals("+989121234567", Format.phone("+98 912 123 4567"))
        assertNull(Format.phone("12"))
        assertNull(Format.phone(""))
        assertEquals("۱۳:۴۵", Format.clock("2026-11-12T10:15:00Z", java.time.ZoneId.of("Asia/Tehran")))
    }

    @Test
    fun dayPlan() {
        val sleep = Schedule(kind = "sleep", start = "22:00", end = "07:00")
        val school = Schedule(kind = "school", start = "07:30", end = "13:00", days = listOf(6, 0, 1, 2, 3))
        // Saturday (6): both apply; the overnight window is split at midnight.
        assertEquals(
            listOf(Triple(1320, 1440, "sleep"), Triple(0, 420, "sleep"), Triple(450, 780, "school")),
            Format.dayParts(listOf(sleep, school), 6),
        )
        // Friday (5): no school.
        assertEquals(2, Format.dayParts(listOf(sleep, school), 5).size)
        // A broken entry from an older server is skipped, not a crash.
        assertTrue(Format.dayParts(listOf(Schedule(start = "9", end = "10:00")), 1).isEmpty())
        assertEquals("صبح بخیر", Format.greeting(8))
        assertEquals("شب بخیر", Format.greeting(23))
        assertEquals("شب بخیر", Format.greeting(2))
    }
}
