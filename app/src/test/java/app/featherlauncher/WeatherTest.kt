package app.featherlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * What the Weather widget shows from weather loaded a while ago, as when the phone has been
 * offline: hours that have passed drop off, and after three hours it shows nothing rather than
 * old weather.
 */
@RunWith(RobolectricTestRunner::class)
class WeatherTest {
    private fun at(text: String) = LocalDateTime.parse(text).atZone(ZoneId.of("America/New_York")).toInstant().toEpochMilli()

    /** Loaded at 8 PM Sunday: hourly from 9 PM, and Sunday's and Monday's highs and lows. */
    private val loadedAt = at("2026-11-29T20:00")
    private val loaded = Weather.Now(
        temperature = 47, high = 56, low = 40, description = "Cloudy", sky = Sky.CLOUDY, night = true,
        hours = (21..30).map { h -> Weather.Hour(at("2026-11-29T21:00") + (h - 21) * 3_600_000L, 40 + h % 10, Sky.CLOUDY, true) },
        days = listOf(
            Weather.Day(at("2026-11-29T00:00"), 56, 40, Sky.CLOUDY, rain = 10),
            Weather.Day(at("2026-11-30T00:00"), 60, 45, Sky.RAIN, rain = 90),
        ),
        rainChance = 10,
    )

    private fun hoursShown(time: Long) = Weather.shown(loadedAt, loaded, time)!!.hours.map { it.time }

    @Test fun nothingHasPassedYet() {
        assertSame(loaded, Weather.shown(loadedAt, loaded, at("2026-11-29T20:30")))
    }

    @Test fun passedHoursDropOff() {
        // Two hours offline: 9 and 10 PM are over.
        assertEquals(at("2026-11-29T23:00"), hoursShown(at("2026-11-29T22:05")).first())
        assertEquals(8, hoursShown(at("2026-11-29T22:05")).size)
    }

    @Test fun afterMidnightTodayIsTheNewDay() {
        // Loaded at 10 PM, looked at 12:30 AM: Sunday's high and low are gone, Monday's are shown.
        val now = Weather.shown(at("2026-11-29T22:00"), loaded, at("2026-11-30T00:30"))!!
        assertEquals(60, now.high)
        assertEquals(45, now.low)
        assertEquals(90, now.rainChance)
        assertEquals(1, now.days.size)
    }

    @Test fun oldWeatherIsNotShownAtAll() {
        assertEquals(loaded.temperature, Weather.shown(loadedAt, loaded, at("2026-11-29T23:00"))!!.temperature)
        assertNull(Weather.shown(loadedAt, loaded, at("2026-11-29T23:01")))
    }
}
