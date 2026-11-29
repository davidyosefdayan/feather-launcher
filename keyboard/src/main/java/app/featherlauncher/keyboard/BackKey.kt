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
 * Back while typing with the number keys, for apps on Android 13 and later that take Back through
 * callbacks instead of key presses (predictive back): the keyboard never sees the key there, so
 * it takes Back with a callback of its own while there's something to delete.
 *
 * A press calls [onPress]; held (Android 14 and later tell when Back went down), [onHold].
 */
class BackKey(private val onPress: () -> Unit, private val onHold: () -> Unit) {
    private var dispatcher: OnBackInvokedDispatcher? = null
    private var callback: OnBackInvokedCallback? = null
    private val handler = Handler(Looper.getMainLooper())
    private var held = false
    private val hold = Runnable { held = true }

    /** Takes Back in [window] while [take] is true. */
    fun update(window: Dialog?, take: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (take && window != null) register(window) else unregister()
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private fun register(window: Dialog) {
        val d = window.onBackInvokedDispatcher
        if (callback != null && dispatcher === d) return
        unregister()
        val cb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) object : OnBackAnimationCallback {
            override fun onBackStarted(backEvent: BackEvent) {
                held = false
                handler.postDelayed(hold, HOLD_MS)
            }

            override fun onBackCancelled() = handler.removeCallbacks(hold)
            override fun onBackInvoked() = invoked()
        } else OnBackInvokedCallback { invoked() }
        d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
        dispatcher = d
        callback = cb
    }

    private fun invoked() {
        handler.removeCallbacks(hold)
        if (held) {
            held = false
            onHold()
        } else onPress()
    }

    fun unregister() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        handler.removeCallbacks(hold)
        callback?.let { dispatcher?.unregisterOnBackInvokedCallback(it) }
        callback = null
        dispatcher = null
    }

    companion object {
        const val HOLD_MS = 500L
    }
}
