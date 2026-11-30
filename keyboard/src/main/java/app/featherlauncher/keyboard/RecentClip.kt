package app.featherlauncher.keyboard

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock

/**
 * Text copied a moment ago, offered in the suggestion bar to paste, as Gboard and the iPhone do.
 * It's offered for a few minutes after it's copied, and not again once it's pasted from the bar.
 */
class RecentClip(context: Context, private val changed: () -> Unit) {
    private val manager = context.getSystemService(ClipboardManager::class.java)
    /** When the clipboard last changed, by the phone's clock since it started. */
    private var copiedAt = 0L
    private var used = false
    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        copiedAt = SystemClock.elapsedRealtime()
        used = false
        changed()
    }

    init {
        manager?.addPrimaryClipChangedListener(listener)
    }

    /** The text to offer, or null. Hidden as dots when the app marked it private (a password). */
    fun recent(): String? {
        if (used || copiedAt == 0L || SystemClock.elapsedRealtime() - copiedAt > OFFER_MS) return null
        val clip = runCatching { manager?.primaryClip }.getOrNull() ?: return null
        val text = clip.getItemAt(0)?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (isPrivate(clip.description)) "••••••" else text
    }

    /** The text, to paste; it isn't offered again. */
    fun take(): String? {
        if (recent() == null) return null
        used = true
        return runCatching { manager?.primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
    }

    /**
     * Copied from a password manager: shown as dots. The flag is named in Android 13, but
     * password managers set it on older Android too.
     */
    private fun isPrivate(description: ClipDescription?): Boolean =
        description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true

    fun close() {
        manager?.removePrimaryClipChangedListener(listener)
    }

    companion object {
        private const val OFFER_MS = 3 * 60_000L
    }
}
