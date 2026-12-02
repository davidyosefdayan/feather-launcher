package app.featherlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone
import kotlin.math.abs

/**
 * Sunrise, sunset, alos and tzeis against an outside source (sun-times.csv, from astral), in
 * six places north and south through the year, including Tromsø, where some days the sun
 * never rises or never sets. Every zman is worked out from these.
 */
@RunWith(RobolectricTestRunner::class)
class ZmanimTest {
    private class Row(val place: ClockInfo.Place, val date: LocalDate, val event: String, val time: LocalTime?)

    private val rows: List<Row> by lazy {
        javaClass.getResource("/sun-times.csv")!!.readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line ->
                val (name, lat, lon, zone, date, event, time) = line.split(',')
                Row(ClockInfo.Place(name, lat.toDouble(), lon.toDouble(), TimeZone.getTimeZone(zone)), LocalDate.parse(date), event,
                    time.takeIf { it != "none" }?.let(LocalTime::parse))
            }
    }

    private operator fun <T> List<T>.component6() = this[5]
    private operator fun <T> List<T>.component7() = this[6]

    /** Noon on [date] where [place] is: a time inside the day, as Zmanim takes it. */
    private fun noon(place: ClockInfo.Place, date: LocalDate) =
        ZonedDateTime.of(date, LocalTime.NOON, ZoneId.of(place.zone.id)).toInstant().toEpochMilli()

    private fun local(place: ClockInfo.Place, time: Long) = java.time.Instant.ofEpochMilli(time).atZone(ZoneId.of(place.zone.id))

    @Test fun matchesReferenceTimes() {
        val zenith = mapOf("sunrise" to Zmanim.SUNRISE, "sunset" to Zmanim.SUNRISE, "alos" to 106.1, "tzeis" to 98.5)
        val wrong = ArrayList<String>()
        for (row in rows) {
            val rising = row.event == "sunrise" || row.event == "alos"
            val got = Zmanim.sun(noon(row.place, row.date), row.place, zenith.getValue(row.event), rising)?.let { local(row.place, it) }
            val want = row.time
            val ok = when {
                want == null || got == null -> want == null && got == null
                // Within a minute: what's shown is rounded to the minute.
                else -> got.toLocalDate() == row.date && abs(got.toLocalTime().toSecondOfDay() - want.toSecondOfDay()) <= 60
            }
            if (!ok) wrong += "${row.place.name} ${row.date} ${row.event}: expected $want, got ${got?.toLocalTime()}"
        }
        if (wrong.isNotEmpty()) fail("${wrong.size} sun times off:\n" + wrong.joinToString("\n"))
    }

    private val newYork = ClockInfo.Place("New York", 40.7128, -74.006, TimeZone.getTimeZone("America/New_York"))

    @Test fun dayInOrder() {
        // Friday 4 December 2026, the day before Chanukah's first Shabbos.
        val list = Zmanim.forDay(noon(newYork, LocalDate.of(2026, 12, 4)), newYork, magenAvraham = false, candleMinutes = 18)
        assertEquals(
            listOf("Alos hashachar", "Misheyakir", "Netz", "Sof zman Shema", "Sof zman Tefila", "Chatzos", "Mincha gedola",
                "Mincha ketana", "Plag hamincha", "Candle lighting", "Shkiah", "Tzeis"),
            list.map { it.name },
        )
        val at = list.associate { it.name to it.time }
        // Candle lighting is 18 minutes before shkiah, and chatzos is halfway between netz and shkiah.
        assertEquals(at.getValue("Shkiah") - 18 * 60_000L, at.getValue("Candle lighting"))
        assertEquals(((at.getValue("Netz") + at.getValue("Shkiah")) / 2).toDouble(), at.getValue("Chatzos").toDouble(), 1_000.0)
    }

    @Test fun magenAvrahamIsEarlier() {
        val day = noon(newYork, LocalDate.of(2026, 6, 21))
        fun shema(ma: Boolean) = Zmanim.forDay(day, newYork, ma, 18).first { it.name == "Sof zman Shema" }.time
        val gra = shema(false)
        val ma = shema(true)
        // The Magen Avraham's day starts 72 minutes before netz, and its "hours" are longer, so
        // the three hours end 36 minutes earlier than the Gra's.
        assertEquals(36 * 60_000.0, (gra - ma).toDouble(), 60_000.0)
        assertTrue(Zmanim.forDay(day, newYork, false, 18).none { it.name == "Candle lighting" })
    }

    @Test fun nextLooksIntoTomorrow() {
        // 11:30 PM, after tzeis: the next one is tomorrow's alos.
        val late = ZonedDateTime.of(LocalDate.of(2026, 12, 3), LocalTime.of(23, 30), ZoneId.of("America/New_York")).toInstant().toEpochMilli()
        val next = Zmanim.next(late, newYork, false, 18)!!
        assertEquals("Alos hashachar", next.name)
        assertEquals(LocalDate.of(2026, 12, 4), local(newYork, next.time).toLocalDate())
    }
}
