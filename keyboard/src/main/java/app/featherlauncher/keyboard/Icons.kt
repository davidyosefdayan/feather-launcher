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
        val half = (size / 2).toInt()
        d.setBounds(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half)
        d.setTint(color)
        d.draw(canvas)
    }
}
