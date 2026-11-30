package app.featherlauncher

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/**
 * The events the Calendar and Clock widgets show, read from a stand-in for the phone's calendar
 * holding events the way Android stores them: all-day ones from midnight to midnight in UTC.
 */
@RunWith(RobolectricTestRunner::class)
class CalendarEventsTest {
    /** The phone's calendar, as the widgets read it (CalendarContract.Instances). */
    class PhoneCalendar : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor =
            MatrixCursor(projection).apply { events.forEach { addRow(it) } }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

        companion object {
            /** id, title, begin, end, all day, color, location: the columns Feather asks for, in its order. */
            val events = ArrayList<Array<Any?>>()
        }
    }

    private lateinit var saved: TimeZone

    @Before fun setUp() {
        saved = TimeZone.getDefault()
        PhoneCalendar.events.clear()
        Robolectric.setupContentProvider(PhoneCalendar::class.java, CalendarContract.AUTHORITY)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.READ_CALENDAR)
        // Feather keeps what it read for a while; each test starts fresh.
        ClockInfo::class.java.getDeclaredField("kept").apply { isAccessible = true }.set(null, null)
    }

    @After fun tearDown() = TimeZone.setDefault(saved)

    private fun allDay(id: Long, title: String, date: String) {
        val day = LocalDate.parse(date)
        PhoneCalendar.events += arrayOf(id, title, utcMidnight(day), utcMidnight(day.plusDays(1)), 1, 0, null)
    }

    private fun timed(id: Long, title: String, start: String, minutes: Long, zone: String) {
        val begin = LocalDateTime.parse(start).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
        PhoneCalendar.events += arrayOf(id, title, begin, begin + minutes * 60_000, 0, 0, null)
    }

    private fun utcMidnight(day: LocalDate) = day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun shown(zone: String, now: String, days: Long = 4): List<Pair<String, LocalDate>> {
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        val from = LocalDateTime.parse(now).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
        return ClockInfo(RuntimeEnvironment.getApplication()).events(from, from + days * 24 * 3_600_000, 10)
            .map { it.title to java.time.Instant.ofEpochMilli(it.begin).atZone(ZoneId.of(zone)).toLocalDate() }
    }

    private fun addWeek() {
        allDay(1, "Sunday all day", "2026-11-29")
        allDay(2, "Monday all day", "2026-11-30")
        timed(3, "Tuesday 10 AM", "2026-12-01T10:00", 60, "America/New_York")
        allDay(4, "Wednesday all day", "2026-12-02")
    }

    @Test fun allDayEventsOnTheirOwnDayInTheEveningWestOfUtc() {
        // 7:52 PM Sunday in New York is already Monday in UTC.
        addWeek()
        assertEquals(
            listOf(
                "Sunday all day" to LocalDate.parse("2026-11-29"),
                "Monday all day" to LocalDate.parse("2026-11-30"),
                "Tuesday 10 AM" to LocalDate.parse("2026-12-01"),
                "Wednesday all day" to LocalDate.parse("2026-12-02"),
            ),
            shown("America/New_York", "2026-11-29T19:52"),
        )
    }

    @Test fun allDayEventsOnTheirOwnDayEastOfUtc() {
        // Just after midnight Monday in Jerusalem is still Sunday in UTC.
        addWeek()
        assertEquals(
            listOf("Monday all day", "Tuesday 10 AM", "Wednesday all day"),
            shown("Asia/Jerusalem", "2026-11-30T00:30").map { it.first },
        )
    }

    @Test fun eachDayListsAllDayEventsFirst() {
        timed(1, "Monday 8 AM", "2026-11-30T08:00", 30, "America/New_York")
        allDay(2, "Monday all day", "2026-11-30")
        timed(3, "Sunday 9 PM", "2026-11-29T21:00", 30, "America/New_York")
        assertEquals(
            listOf("Sunday 9 PM", "Monday all day", "Monday 8 AM"),
            shown("America/New_York", "2026-11-29T20:00").map { it.first },
        )
    }

    @Test fun finishedEventsAreLeftOut() {
        timed(1, "Earlier today", "2026-11-29T09:00", 60, "America/New_York")
        timed(2, "Still going", "2026-11-29T19:00", 120, "America/New_York")
        assertEquals(listOf("Still going"), shown("America/New_York", "2026-11-29T20:00").map { it.first })
    }
}
