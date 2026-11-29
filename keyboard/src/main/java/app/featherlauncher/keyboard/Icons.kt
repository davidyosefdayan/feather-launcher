package app.featherlauncher.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable

/** Feather's icons (MingCute) drawn straight onto the keyboard's canvases, in any color. */
object Icons {
    private val cache = HashMap<Int, Drawable>()

    /** Draws icon [res] [size] across, centered on [cx], [cy]. */
    fun draw(context: Context, canvas: Canvas, res: Int, cx: Float, cy: Float, size: Float, color: Int) {
        val d = cache.getOrPut(res) { context.getDrawable(res)!!.mutate() }
        // Rounded, not cut down: cutting moves the icon up to a pixel left and up of where a
        // circle drawn around the same center sits.
        val side = Math.round(size)
        val left = Math.round(cx - side / 2f)
        val top = Math.round(cy - side / 2f)
        d.setBounds(left, top, left + side, top + side)
        d.setTint(color)
        d.draw(canvas)
    }
}
