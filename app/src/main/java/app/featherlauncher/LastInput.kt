package app.featherlauncher

import android.content.Context
import android.graphics.PixelFormat
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

/**
 * Whether the last thing done on the phone was a touch or a key press.
 *
 * Android leaves keypad mode only for a touch on the app in front. A touch on the Back or Home
 * button at the bottom of the screen, or the back swipe, belongs to the phone itself, so after
 * using the keypad the phone stays in keypad mode and the home screen would show the keypad
 * highlight to someone using their finger. This tells them apart.
 *
 * With the key service on, it sees every key press, and a watcher it adds (see [watch]) sees
 * every touch anywhere. Without it, Feather only sees its own screens: there the Back button at
 * the bottom of the screen sends a key marked as coming from the screen, and only that counts.
 */
object LastInput {
    private var touchAt = NEVER
    private var keyAt = NEVER

    /** The key service is watching every touch and key press. */
    @Volatile var watching = false

    /** A touch anywhere. */
    fun touched(now: Long = SystemClock.uptimeMillis()) {
        touchAt = now
    }

    /** A key press seen by the key service: from a real key, whatever Android marks it as. */
    fun pressed(now: Long = SystemClock.uptimeMillis()) {
        keyAt = now
    }

    /**
     * A key press seen by one of Feather's own screens. The Back button at the bottom of the
     * screen sends one too, marked as virtual; that's a touch. When the key service is watching it
     * has already counted the press (or the touch on the button), so this adds nothing.
     */
    fun key(event: KeyEvent, now: Long = SystemClock.uptimeMillis()) {
        if (watching || event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return
        if (event.flags and KeyEvent.FLAG_VIRTUAL_HARD_KEY != 0) touched(now) else pressed(now)
    }

    /**
     * The last thing done was a touch, so the keypad highlight shouldn't show. When unsure, false:
     * the highlight shows as before, so keypad users never lose track of where they are. Without
     * the watcher Feather can miss keys pressed in other apps, so a touch only counts just after it.
     */
    fun byTouch(now: Long = SystemClock.uptimeMillis()): Boolean {
        if (touchAt == NEVER || touchAt <= keyAt) return false
        return watching || now - touchAt < RECENT_MS
    }

    /**
     * For the keyboard: true after a touch, false after a key press, null when it can't be told.
     * Only with the watcher, which sees both everywhere; without it, keys pressed in other apps
     * are missed.
     */
    fun lastWasTouch(): Boolean? {
        if (!watching || touchAt == NEVER && keyAt == NEVER) return null
        return touchAt > keyAt
    }

    /** Forgets everything (the tests start each one fresh). */
    internal fun reset() {
        touchAt = NEVER
        keyAt = NEVER
        watching = false
    }

    /**
     * Starts watching every touch from the key service: an invisible window one pixel big that
     * takes no touches but is told when one happens anywhere else. It learns nothing about where
     * or in which app. Returns the window, to remove when the service stops; null if Android
     * refused it.
     */
    fun watch(context: Context): View? {
        val view = object : View(context) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) touched()
                return false
            }
        }
        val params = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSPARENT).apply { gravity = Gravity.TOP or Gravity.START }
        return runCatching {
            context.getSystemService(WindowManager::class.java).addView(view, params)
            watching = true
            view
        }.getOrNull()
    }

    /** Stops watching (the key service was turned off). */
    fun stopWatching(context: Context, view: View?) {
        watching = false
        if (view != null) runCatching { context.getSystemService(WindowManager::class.java).removeView(view) }
    }

    private const val NEVER = Long.MIN_VALUE

    /** How long after a touch Feather trusts it without the watcher: coming back takes well under this. */
    private const val RECENT_MS = 2_000L
}
