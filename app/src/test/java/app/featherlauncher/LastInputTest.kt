package app.featherlauncher

import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Whether the home screen shows the keypad highlight on coming back: not after the Back button
 * at the bottom of the screen or any other touch, always after a key, and always when Feather
 * can't tell.
 */
@RunWith(RobolectricTestRunner::class)
class LastInputTest {
    @Before fun setUp() = LastInput.reset()
    @After fun tearDown() = LastInput.reset()

    /** Back as the phone sends it: from the screen's Back button (virtual) or from the keypad. */
    private fun back(virtual: Boolean, action: Int = KeyEvent.ACTION_DOWN) = KeyEvent(
        0, 0, action, KeyEvent.KEYCODE_BACK, 0, 0,
        if (virtual) KeyCharacterMap.VIRTUAL_KEYBOARD else 1, 0,
        KeyEvent.FLAG_FROM_SYSTEM or if (virtual) KeyEvent.FLAG_VIRTUAL_HARD_KEY else 0,
        InputDevice.SOURCE_KEYBOARD,
    )

    @Test fun nothingYetShowsTheHighlight() {
        assertFalse(LastInput.byTouch(1_000))
    }

    @Test fun screenBackButtonCountsAsATouch() {
        LastInput.key(back(virtual = true), now = 1_000)
        assertTrue(LastInput.byTouch(1_200))
    }

    @Test fun keypadBackShowsTheHighlight() {
        LastInput.key(back(virtual = true), now = 1_000)
        LastInput.key(back(virtual = false), now = 5_000)
        assertFalse(LastInput.byTouch(5_200))
    }

    @Test fun onlyTheKeyGoingDownCounts() {
        LastInput.key(back(virtual = false), now = 1_000)
        LastInput.key(back(virtual = true, action = KeyEvent.ACTION_UP), now = 1_100)
        assertFalse(LastInput.byTouch(1_200))
    }

    @Test fun withoutTheServiceAnOldTouchIsForgotten() {
        // Keys pressed in other apps meanwhile weren't seen, so it can't be trusted any more.
        LastInput.key(back(virtual = true), now = 1_000)
        assertFalse(LastInput.byTouch(4_000))
    }

    @Test fun withTheServiceATouchCountsUntilAKey() {
        LastInput.watching = true
        LastInput.pressed(now = 1_000)
        LastInput.touched(now = 2_000)
        assertTrue(LastInput.byTouch(60_000))
        LastInput.pressed(now = 61_000)
        assertFalse(LastInput.byTouch(61_100))
    }

    @Test fun withTheServiceFeathersScreensLeaveItToTheService() {
        // A keypad whose Back is marked virtual: the service already counted the real press.
        LastInput.watching = true
        LastInput.pressed(now = 1_000)
        LastInput.key(back(virtual = true), now = 1_001)
        assertFalse(LastInput.byTouch(1_100))
    }

    /** The keyboard: keys on the screen after a touch, only the bar after a key, its own rule when unsure. */
    @Test fun keyboardOnlyTrustsTheWatcher() {
        LastInput.touched(now = 1_000)
        assertNull(LastInput.lastWasTouch())
        LastInput.watching = true
        assertEquals(true, LastInput.lastWasTouch())
        LastInput.pressed(now = 1_100)
        assertEquals(false, LastInput.lastWasTouch())
    }

    @Test fun keyboardCantTellBeforeAnything() {
        LastInput.watching = true
        assertNull(LastInput.lastWasTouch())
    }
}
