package app.featherlauncher

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs

/**
 * Android 11 doesn't have Material You colors, so Feather works them out from the wallpaper the
 * way Android 12 does. The accent keeps the wallpaper's hue; the third accent (the analog clock's
 * second hand) sits 60° round from it.
 */
@RunWith(RobolectricTestRunner::class)
class ColorsTest {
    private fun hue(color: Int) = Math.toDegrees(MaterialYou.lch(color).third).let { (it + 360) % 360 }

    /** How far [b] is round from [a], -180 to 180 degrees. */
    private fun turn(a: Double, b: Double) = ((b - a + 540) % 360) - 180

    private val wallpapers = mapOf(
        "olive" to 0xFFA8A43C.toInt(), "blue" to 0xFF1B6EF3.toInt(), "red" to 0xFFC0392B.toInt(),
        "green" to 0xFF2E8B57.toInt(), "purple" to 0xFF7B3FA0.toInt(),
    )

    @Test fun accentKeepsTheWallpapersHue() {
        for ((name, seed) in wallpapers) {
            val accent = MaterialYou.forSeed(seed, android.R.color.system_accent1_600)!!
            assertEquals("$name wallpaper", 0.0, turn(hue(seed), hue(accent)), 6.0)
        }
    }

    @Test fun secondHandIsSixtyDegreesRound() {
        for ((name, seed) in wallpapers) {
            for (id in listOf(android.R.color.system_accent3_200, android.R.color.system_accent3_600)) {
                val third = MaterialYou.forSeed(seed, id)!!
                assertEquals("$name wallpaper", 60.0, turn(hue(seed), hue(third)), 8.0)
            }
        }
    }

    @Test fun shadesGoFromLightToDark() {
        val seed = wallpapers.getValue("blue")
        val light = MaterialYou.lch(MaterialYou.forSeed(seed, android.R.color.system_accent1_100)!!).first
        val dark = MaterialYou.lch(MaterialYou.forSeed(seed, android.R.color.system_accent1_900)!!).first
        assertEquals(90.0, light, 3.0)
        assertEquals(10.0, dark, 3.0)
        assert(abs(light - dark) > 70)
    }
}
