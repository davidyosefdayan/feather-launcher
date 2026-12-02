package app.featherlauncher.keyboard

import android.annotation.TargetApi
import android.app.Dialog
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

/**
 * Back while typing on a phone with number keys, for apps on Android 13 and later that take Back
 * through callbacks instead of key presses (predictive back): the keyboard never sees the key
 * there, so it takes Back with a callback of its own while there's something to delete.
 *
 * A press calls [onDelete] once. Held (Android 14 and later tell when Back went down), it keeps
 * calling it until Back is let go, as holding the key does elsewhere.
 */
class BackKey(private val onDelete: () -> Unit) {
    private var dispatcher: OnBackInvokedDispatcher? = null
    private var callback: OnBackInvokedCallback? = null
    private val handler = Handler(Looper.getMainLooper())
    /** Back is down: the callback stays until it's let go, or letting go would go back. */
    private var down = false
    /** Whether Back should be taken, as last asked: let go of, the callback goes if it shouldn't. */
    private var wanted = false
    private var held = false
    private val repeat: Runnable = object : Runnable {
        override fun run() {
            held = true
            onDelete()
            handler.postDelayed(this, REPEAT_MS)
        }
    }

    /** Takes Back in [window] while [take] is true. */
    fun update(window: Dialog?, take: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        wanted = take && window != null
        if (wanted) register(window!!) else if (!down) unregister()
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private fun register(window: Dialog) {
        val d = window.onBackInvokedDispatcher
        if (callback != null && dispatcher === d) return
        unregister()
        val cb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) object : OnBackAnimationCallback {
            override fun onBackStarted(backEvent: BackEvent) {
                down = true
                held = false
                handler.postDelayed(repeat, HOLD_MS)
            }

            override fun onBackCancelled() = released()
            override fun onBackInvoked() = invoked()
        } else OnBackInvokedCallback { invoked() }
        d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
        dispatcher = d
        callback = cb
    }

    private fun invoked() {
        val wasHeld = held
        stop()
        if (!wasHeld) onDelete()
        released()
    }

    /** Back let go: the callback goes if the text ran out while it was held. */
    private fun released() {
        stop()
        if (!wanted) unregister()
    }

    private fun stop() {
        handler.removeCallbacks(repeat)
        down = false
        held = false
    }

    fun unregister() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        stop()
        callback?.let { dispatcher?.unregisterOnBackInvokedCallback(it) }
        callback = null
        dispatcher = null
    }

    companion object {
        const val HOLD_MS = 500L
        const val REPEAT_MS = 50L
    }
}
