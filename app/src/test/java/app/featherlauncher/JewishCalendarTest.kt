package app.featherlauncher

import android.icu.util.HebrewCalendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/**
 * The Jewish calendar against an outside source: every day from 2020 to 2040 is checked with
 * jewish-calendar.csv, written from pyluach. Mistakes here go straight to frum users' screens
 * (a wrong parsha, a missed fast, candle lighting on the wrong night), so the whole span is
 * checked, not a few days.
 */
@RunWith(RobolectricTestRunner::class)
class JewishCalendarTest {
    private val first = LocalDate.of(2020, 1, 1)
    private val last = LocalDate.of(2040, 12, 31)

    /** (date, kind) to value, from the file. */
    private val expected: Map<Pair<LocalDate, String>, String> by lazy {
        javaClass.getResource("/jewish-calendar.csv")!!.readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line ->
                val (date, kind, value) = line.split(',', limit = 3)
                (LocalDate.parse(date) to kind) to value
            }
    }

    private fun days() = generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }
    private fun day(date: LocalDate) = date.toEpochDay()
    private fun day(date: String) = LocalDate.parse(date).toEpochDay()

    /** Fails once with every mismatch listed, so a broken rule shows all the days it gets wrong. */
    private fun check(what: String, mismatches: List<String>) {
        if (mismatches.isNotEmpty()) fail("$what wrong on ${mismatches.size} days:\n" + mismatches.take(40).joinToString("\n"))
    }

    @Test fun parshaEveryShabbos() {
        val wrong = ArrayList<String>()
        for (date in days().filter { it.dayOfWeek == java.time.DayOfWeek.SATURDAY }) {
            for ((where, israel) in listOf("da" to false, "il" to true)) {
                val want = expected[date to "parsha-$where"]?.takeIf { it != "-" }
                val got = JewishCalendar.parsha(day(date), israel)
                if (got != want) wrong += "$date $where: expected $want, got $got"
            }
        }
        check("Parsha", wrong)
    }

    @Test fun yomTovEveryDay() {
        val wrong = ArrayList<String>()
        for (date in days()) {
            for ((where, israel) in listOf("da" to false, "il" to true)) {
                val want = expected.containsKey(date to "yomtov-$where")
                val got = JewishCalendar.isYomTov(day(date), israel)
                if (got != want) wrong += "$date $where: expected ${if (want) "Yom Tov" else "not Yom Tov"}"
            }
        }
        check("Yom Tov", wrong)
    }

    @Test fun fastsEveryDay() {
        val names = mapOf(
            "Tzom Gedalia" to "Tzom Gedaliah", "10 of Teves" to "Asarah B'Teves", "Taanis Esther" to "Taanis Esther",
            "17 of Tamuz" to "Shiva Asar B'Tammuz", "9 of Av" to "Tisha B'Av",
        )
        val wrong = ArrayList<String>()
        for (date in days()) {
            val want = expected[date to "fast"]?.let { names.getValue(it) }
            for (israel in listOf(false, true)) {
                val got = JewishCalendar.holidays(day(date), israel).firstOrNull { it in names.values }
                if (got != want) wrong += "$date: expected $want, got $got"
            }
        }
        check("Fasts", wrong)
    }

    @Test fun chanukahEveryDay() {
        val wrong = ArrayList<String>()
        for (date in days()) {
            val want = expected[date to "chanukah"]
            val got = JewishCalendar.holidays(day(date), false).firstOrNull { it.startsWith("Chanukah · day ") }?.substringAfterLast(' ')
            if (got != want) wrong += "$date: expected day $want, got $got"
        }
        check("Chanukah", wrong)
    }

    @Test fun purimEveryDay() {
        val wrong = ArrayList<String>()
        for (date in days()) {
            val want = expected[date to "purim"]
            val got = JewishCalendar.holidays(day(date), false).firstOrNull { it == "Purim" || it == "Shushan Purim" }
            if (got != want) wrong += "$date: expected $want, got $got"
        }
        check("Purim", wrong)
    }

    @Test fun hebrewDates() {
        assertEquals(JewishCalendar.HDate(5787, HebrewCalendar.KISLEV, 19), JewishCalendar.hebrew(day("2026-11-29")))
        assertEquals(JewishCalendar.HDate(5787, HebrewCalendar.TISHRI, 1), JewishCalendar.hebrew(day("2026-09-12")))
        // 5787 is a leap year: Purim is in the second Adar.
        assertEquals(JewishCalendar.HDate(5787, HebrewCalendar.ADAR, 14), JewishCalendar.hebrew(day("2027-03-23")))
        assertEquals(JewishCalendar.HDate(5787, HebrewCalendar.ADAR_1, 14), JewishCalendar.hebrew(day("2027-02-21")))
        assertEquals(listOf("Purim Katan"), JewishCalendar.holidays(day("2027-02-21"), false))
    }

    @Test fun secondDaysOnlyOutsideEretzYisrael() {
        // Shavuos 5786: Friday 22 May 2026, and Shabbos 23 May outside Eretz Yisrael only.
        assertEquals(listOf("Shavuos"), JewishCalendar.holidays(day("2026-05-23"), false))
        assertEquals(emptyList<String>(), JewishCalendar.holidays(day("2026-05-23"), true))
        assertNull(JewishCalendar.parsha(day("2026-05-23"), false))
        assertEquals("Nasso", JewishCalendar.parsha(day("2026-05-23"), true))
    }

    @Test fun omer() {
        assertNull(JewishCalendar.omer(day("2026-04-02")))
        assertEquals(1, JewishCalendar.omer(day("2026-04-03")))
        assertEquals(33, JewishCalendar.omer(day("2026-05-05")))
        assertEquals(listOf("Lag Ba'omer"), JewishCalendar.holidays(day("2026-05-05"), false))
        assertEquals(49, JewishCalendar.omer(day("2026-05-21")))
        assertNull(JewishCalendar.omer(day("2026-05-22")))
    }

    @Test fun dafYomi() {
        // The 13th cycle ended and the 14th began on 4 and 5 January 2020; the 15th begins 8 June 2027.
        assertEquals("Niddah 73", JewishCalendar.dafYomi(day("2020-01-04")))
        assertEquals("Berachos 2", JewishCalendar.dafYomi(day("2020-01-05")))
        assertEquals("Niddah 73", JewishCalendar.dafYomi(day("2027-06-07")))
        assertEquals("Berachos 2", JewishCalendar.dafYomi(day("2027-06-08")))
        assertNull(JewishCalendar.dafYomi(day("1975-06-23")))
    }
}
