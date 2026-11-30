package app.featherlauncher

import org.robolectric.RuntimeEnvironment
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Calendar
import java.util.TimeZone

/**
 * App limits as the lock screen and the notification listener see them: whether an app is
 * locked at a given moment, until when, and what's held. Run in New York, where the clocks change.
 */
@RunWith(RobolectricTestRunner::class)
class AppLimitsTest {
    private val zone = "America/New_York"
    private lateinit var saved: TimeZone
    private lateinit var limits: AppLimits

    @Before fun setUp() {
        saved = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        limits = AppLimits.get(RuntimeEnvironment.getApplication())
        limits.limits.forEach { limits.remove(it.id) }
    }

    @After fun tearDown() {
        limits.limits.forEach { limits.remove(it.id) }
        TimeZone.setDefault(saved)
    }

    private fun at(text: String) = LocalDateTime.parse(text).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
    private fun template(name: String) = AppLimits.templates().first { it.first == name }.third

    private val messages = "com.google.android.apps.messaging"
    private val chrome = "com.android.chrome"

    @Test fun bedtimeLocksOvernightAndHoldsNotificationsUntilMorning() {
        limits.put(template("Bedtime").copy(id = 1, apps = setOf(messages)))
        assertFalse(limits.isLocked(messages, at("2026-11-30T22:59")))
        assertTrue(limits.isLocked(messages, at("2026-11-30T23:00")))
        assertTrue(limits.isLocked(messages, at("2026-12-01T03:00")))
        assertEquals(at("2026-12-01T06:00"), limits.holdNotificationsUntil(messages, at("2026-12-01T03:00")))
        assertFalse(limits.isLocked(messages, at("2026-12-01T06:00")))
        assertNull(limits.holdNotificationsUntil(messages, at("2026-12-01T06:00")))
        // Apps it doesn't cover stay open.
        assertFalse(limits.isLocked(chrome, at("2026-12-01T03:00")))
    }

    @Test fun endsOnTimeWhenClocksGoForward() {
        // 14 March 2027: 2 AM becomes 3 AM, so the night is an hour shorter.
        limits.put(AppLimit(1, "Night", apps = setOf(messages), start = 22 * 60, end = 7 * 60, strictness = Strictness.BLOCK))
        assertTrue(limits.isLocked(messages, at("2027-03-14T06:30")))
        assertEquals(at("2027-03-14T07:00"), limits.find(1)!!.endsAt(at("2027-03-14T06:30")))
        assertFalse(limits.isLocked(messages, at("2027-03-14T07:00")))
        assertFalse(limits.isLocked(messages, at("2027-03-14T07:30")))
    }

    @Test fun endsOnTimeWhenClocksGoBack() {
        // 7 November 2027: 2 AM becomes 1 AM again, so the night is an hour longer.
        limits.put(AppLimit(1, "Night", apps = setOf(messages), start = 22 * 60, end = 7 * 60, strictness = Strictness.BLOCK))
        assertTrue(limits.isLocked(messages, at("2027-11-07T06:30")))
        assertEquals(at("2027-11-07T07:00"), limits.find(1)!!.endsAt(at("2027-11-07T06:30")))
        assertFalse(limits.isLocked(messages, at("2027-11-07T07:00")))
    }

    @Test fun daysCountByTheDayItStarts() {
        // Focus: Sunday to Thursday, 9 to 5. 3 December 2026 is a Thursday.
        limits.put(template("Focus").copy(id = 1, apps = setOf(chrome)))
        assertTrue(limits.isLocked(chrome, at("2026-12-03T10:00")))
        assertFalse(limits.isLocked(chrome, at("2026-12-04T10:00")))
        // A Thursday night limit still holds early Friday morning, but not early Saturday.
        limits.put(AppLimit(2, "Thursday nights", apps = setOf(messages), start = 22 * 60, end = 7 * 60,
            days = setOf(Calendar.THURSDAY), strictness = Strictness.BLOCK))
        assertTrue(limits.isLocked(messages, at("2026-12-04T02:00")))
        assertFalse(limits.isLocked(messages, at("2026-12-05T02:00")))
    }

    @Test fun waitLimitOpensForAFewMinutes() {
        // Slow down: all day, wait 30 seconds, then open for 10 minutes.
        val slow = template("Slow down").copy(id = 1, apps = setOf(chrome))
        limits.put(slow)
        val now = at("2026-12-01T12:00")
        assertTrue(limits.isLocked(chrome, now))
        limits.open(chrome, slow, now)
        assertFalse(limits.isLocked(chrome, now + 9 * 60_000))
        assertTrue(limits.isLocked(chrome, now + 10 * 60_000))
        // Notifications aren't held by a limit that doesn't hold them.
        assertNull(limits.holdNotificationsUntil(chrome, now + 20 * 60_000))
    }

    @Test fun blockingBeatsWaiting() {
        limits.put(template("Slow down").copy(id = 1, apps = setOf(chrome)))
        limits.put(template("Bedtime").copy(id = 2, apps = setOf(chrome)))
        val night = at("2026-12-01T01:00")
        assertEquals(Strictness.BLOCK, limits.lockFor(chrome, night)!!.strictness)
        // Opened from the wait screen, the block still holds.
        limits.open(chrome, limits.find(1)!!, night)
        assertTrue(limits.isLocked(chrome, night + 60_000))
    }

    @Test fun turnedOffLimitLocksNothing() {
        limits.put(template("Bedtime").copy(id = 1, apps = setOf(messages)))
        limits.put(limits.find(1)!!.copy(enabled = false))
        assertFalse(limits.isLocked(messages, at("2026-12-01T03:00")))
        assertNull(limits.nextChange(at("2026-12-01T03:00")))
    }

    @Test fun nextChangeIsTheSoonestStartOrEnd() {
        limits.put(template("Bedtime").copy(id = 1, apps = setOf(messages)))
        assertEquals(at("2026-11-30T23:00"), limits.nextChange(at("2026-11-30T20:00")))
        assertEquals(at("2026-12-01T06:00"), limits.nextChange(at("2026-12-01T03:00")))
    }

    @Test fun limitsSavedByEarlierVersionsStillLoad() {
        // Exactly as Feather saves a limit today (from a phone's limits.xml). People's saved
        // limits must keep working after an update.
        val json = """{"id":1796002854394,"name":"Bedtime","enabled":true,"apps":["com.google.android.apps.messaging"],"start":1380,"end":420,"days":[1,2,3,4,5,6,7],"strictness":"BLOCK","wait":30,"open":5,"cooldown":1,"holdNotifications":true,"message":"It's late. Is this worth staying up for?"}"""
        val limit = AppLimit.fromJson(JSONObject(json))!!
        assertEquals(AppLimit(1796002854394, "Bedtime", true, setOf(messages), 23 * 60, 7 * 60, AppLimits.ALL_DAYS,
            Strictness.BLOCK, 30, 5, 1, true, "It's late. Is this worth staying up for?"), limit)
        // And what's saved now reads back the same.
        assertEquals(limit, AppLimit.fromJson(limit.toJson()))
    }
}
