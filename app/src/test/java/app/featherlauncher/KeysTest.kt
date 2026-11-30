package app.featherlauncher

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ComponentName
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * Key presses through Feather's accessibility service, as on a keypad phone: an app comes to the
 * front, keys go down and up, and the test checks whether Feather took the key (true) or left it
 * to the app (false), and which shortcut ran.
 */
@RunWith(RobolectricTestRunner::class)
class KeysTest {
    private lateinit var service: LauncherService
    private lateinit var shortcuts: KeyShortcuts

    private val chrome = "com.android.chrome"
    private val chromeMain = "com.google.android.apps.chrome.Main"
    private val notifications = KeyAction(ActionType.NOTIFICATIONS)
    private val quickSettings = KeyAction(ActionType.QUICK_SETTINGS)

    @Before fun setUp() {
        service = Robolectric.setupService(LauncherService::class.java)
        shortcuts = KeyShortcuts.get(service)
        shortcuts.list.forEach { shortcuts.remove(it) }
        AppLimits.get(service).let { limits -> limits.limits.forEach { limits.remove(it.id) } }
        LauncherService.capturing = false
        shadowOf(service.packageManager).addActivityIfNotPresent(ComponentName(chrome, chromeMain))
    }

    @After fun tearDown() {
        LauncherService.capturing = false
    }

    // region Driving the service

    /** An app's screen comes to the front, as Android tells the service. */
    private fun open(pkg: String, cls: String) {
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = pkg
            className = cls
        })
    }

    private fun openChrome() = open(chrome, chromeMain)

    private val onKeyEvent = AccessibilityService::class.java.getDeclaredMethod("onKeyEvent", KeyEvent::class.java).apply { isAccessible = true }
    private var downAt = 0L

    /** True when Feather took the key, false when it went on to the app. */
    private fun down(code: Int): Boolean {
        downAt = SystemClock.uptimeMillis()
        return onKeyEvent.invoke(service, KeyEvent(downAt, downAt, KeyEvent.ACTION_DOWN, code, 0)) as Boolean
    }

    private fun up(code: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        return onKeyEvent.invoke(service, KeyEvent(downAt, now, KeyEvent.ACTION_UP, code, 0)) as Boolean
    }

    private fun after(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** A press and release, [ms] apart. */
    private fun tap(code: Int, ms: Long = 80): Boolean = down(code).also { after(ms); up(code) }

    private fun hold(code: Int): Boolean = down(code).also { after(1_000); up(code) }

    private fun ran(): List<Int> = shadowOf(service).globalActionsPerformed

    private fun lockScreen(locked: Boolean) =
        shadowOf(service.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(locked)

    private fun add(keyCode: Int, press: Press, action: KeyAction, scope: Scope = Scope.ALL, app: String? = null) =
        shortcuts.put(KeyShortcut(keyCode, press, action, scope, app = app))

    // endregion

    @Test fun numberInAnotherAppIsTheApps() {
        openChrome()
        assertFalse(down(KeyEvent.KEYCODE_2))
        assertFalse(up(KeyEvent.KEYCODE_2))
        assertEquals(emptyList<Int>(), ran())
    }

    @Test fun heldNumberRunsItsShortcutInAnyApp() {
        add(KeyEvent.KEYCODE_9, Press.LONG, notifications)
        openChrome()
        assertTrue(hold(KeyEvent.KEYCODE_9))
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS), ran())
    }

    @Test fun numberPressedBrieflyDoesNotRunTheHoldShortcut() {
        add(KeyEvent.KEYCODE_9, Press.LONG, notifications)
        openChrome()
        tap(KeyEvent.KEYCODE_9)
        after(1_000)
        assertEquals(emptyList<Int>(), ran())
    }

    @Test fun numbersTypeInFeathersOwnScreens() {
        // Feather's settings (Search for a city) is in front while the home screen isn't running:
        // the number is for the text box, not taken for the home screen waking up.
        open(service.packageName, SettingsActivity::class.java.name)
        assertFalse(down(KeyEvent.KEYCODE_2))
    }

    @Test fun numberRightAfterWakingIsKeptForTheHomeScreen() {
        // The home screen is in front but not ready yet, just as the screen turns on.
        open(service.packageName, HomeActivity::class.java.name)
        assertTrue(down(KeyEvent.KEYCODE_2))
    }

    @Test fun lockScreenGetsNumbersForThePin() {
        add(KeyEvent.KEYCODE_9, Press.LONG, notifications)
        openChrome()
        lockScreen(true)
        // A quick press goes to the PIN and does nothing else.
        assertFalse(tap(KeyEvent.KEYCODE_9))
        after(1_000)
        assertEquals(emptyList<Int>(), ran())
        // Held, the all-apps shortcut runs as well.
        assertFalse(down(KeyEvent.KEYCODE_9))
        after(1_000)
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS), ran())
    }

    @Test fun whileChoosingAKeyEveryKeyGoesThrough() {
        add(KeyEvent.KEYCODE_STAR, Press.SHORT, notifications)
        openChrome()
        LauncherService.capturing = true
        assertFalse(tap(KeyEvent.KEYCODE_STAR))
        assertEquals(emptyList<Int>(), ran())
        // Once settings stops waiting for a key, the shortcut works again.
        LauncherService.capturing = false
        assertTrue(tap(KeyEvent.KEYCODE_STAR))
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS), ran())
    }

    @Test fun doublePressAndSinglePress() {
        add(KeyEvent.KEYCODE_STAR, Press.SHORT, notifications)
        add(KeyEvent.KEYCODE_STAR, Press.DOUBLE, quickSettings)
        openChrome()
        tap(KeyEvent.KEYCODE_STAR)
        after(100)
        tap(KeyEvent.KEYCODE_STAR)
        after(1_000)
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS), ran())
        // One press waits to see that no second one follows, then does its own shortcut.
        tap(KeyEvent.KEYCODE_STAR)
        after(1_000)
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS), ran())
    }

    @Test fun shortcutForOneAppOnlyWorksThere() {
        add(KeyEvent.KEYCODE_POUND, Press.SHORT, quickSettings, Scope.APP, app = chrome)
        open("com.android.settings", "com.android.settings.Settings")
        assertFalse(tap(KeyEvent.KEYCODE_POUND))
        openChrome()
        assertTrue(tap(KeyEvent.KEYCODE_POUND))
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS), ran())
    }

    @Test fun twoKeysTogether() {
        shortcuts.put(KeyShortcut(KeyEvent.KEYCODE_1, Press.SHORT, notifications, keyCode2 = KeyEvent.KEYCODE_3))
        openChrome()
        // 1 goes to the app as usual; 3 pressed while 1 is down sets off the shortcut.
        assertFalse(down(KeyEvent.KEYCODE_1))
        assertTrue(down(KeyEvent.KEYCODE_3))
        assertEquals(listOf(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS), ran())
    }

    @Test fun lockedAppOpensTheLimitScreen() {
        AppLimits.get(service).put(AppLimit(1, "All day", apps = setOf(chrome), strictness = Strictness.BLOCK, message = "Not now"))
        openChrome()
        val shown = shadowOf(service).nextStartedActivity
        assertEquals(LimitActivity::class.java.name, shown.component?.className)
        // Another app opens as usual.
        open("com.android.settings", "com.android.settings.Settings")
        assertNull(shadowOf(service).nextStartedActivity)
    }
}
