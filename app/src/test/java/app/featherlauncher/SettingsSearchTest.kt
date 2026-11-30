package app.featherlauncher

import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Finding Feather's settings: by name, by the words people use for them, with the number keys
 * (T9) and with a letter wrong. The same list is searched in Settings and in Smart Search.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsSearchTest {
    private fun first(query: String) = SettingsIndex.search(query).firstOrNull()?.id
    private fun found(query: String) = SettingsIndex.search(query).map { it.id }

    @Test fun findsByName() {
        assertEquals("theme", first("theme"))
        assertEquals("dock", first("dock"))
        assertEquals("candle_minutes", first("candle"))
        assertTrue("next_candles" in found("candle"))
    }

    @Test fun findsByTheWordsPeopleUse() {
        assertEquals("theme", first("dark"))
        assertEquals("number_keys", first("speed dial"))
        assertTrue("app_names" in found("font"))
        assertTrue("glance_parsha" in found("sedra"))
        assertTrue("hidden_pin" in found("password"))
    }

    @Test fun findsWithTheNumberKeys() {
        // 8436 is "them" on the keys.
        assertEquals("theme", first("8436"))
        // 3625 is "dock".
        assertEquals("dock", first("3625"))
    }

    @Test fun forgivesALetterWrong() {
        assertEquals("theme", first("thmee"))
        assertTrue("notification_filters" in found("notifcation"))
        // Too short to guess from.
        assertTrue(found("thm").none { it == "theme" })
    }

    @Test fun numberKeysNeedTheRightKeys() {
        // One key off "8436" would match far too much with only eight keys.
        assertTrue("theme" !in found("8437"))
    }

    @Test fun nothingForNothing() {
        assertTrue(SettingsIndex.search("").isEmpty())
        assertTrue(SettingsIndex.search("zzzzzz").isEmpty())
    }

    @Test fun everySettingHasItsOwnId() {
        val ids = SettingsIndex.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        ids.forEach { assertEquals(it, SettingsIndex.find(it)?.id) }
    }

    @Test fun smartSearchFindsFeatherSettings() {
        val search = SmartSearch(RuntimeEnvironment.getApplication()) {}
        val dock = search.settings("dock").first()
        assertEquals("feather:dock", dock.id)
        assertTrue(dock.subtitle!!.endsWith("Home screen"))
        search.close()
    }
}
