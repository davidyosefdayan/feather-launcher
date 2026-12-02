package app.featherlauncher

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Photos for Photo Shuffle and Your photo, decoded for real. Cameras often save a photo on its
 * side with a note saying how to turn it; photos/ has one picture saved all eight ways a camera
 * can (turned and mirrored). Upright, each has a red corner top left, yellow along the top and
 * blue below.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosTest {
    private fun photo(orientation: Int): Uri {
        val file = File.createTempFile("photo", ".jpg")
        file.writeBytes(javaClass.getResource("/photos/orientation-$orientation.jpg")!!.readBytes())
        file.deleteOnExit()
        return Uri.fromFile(file)
    }

    private fun Bitmap.at(x: Float, y: Float) = getPixel((width * x).toInt(), (height * y).toInt())

    private fun looksLike(color: Int, r: Int, g: Int, b: Int) =
        Math.abs(Color.red(color) - r) < 40 && Math.abs(Color.green(color) - g) < 40 && Math.abs(Color.blue(color) - b) < 40

    @Test fun everyWayACameraSavesComesOutUpright() {
        for (orientation in 1..8) {
            val bitmap = Shuffle.readPhoto(RuntimeEnvironment.getApplication(), photo(orientation), 60, 100)!!
            val name = "saved with orientation $orientation"
            assertTrue("$name: taller than wide, got ${bitmap.width}x${bitmap.height}", bitmap.height > bitmap.width)
            assertTrue("$name: red top left", looksLike(bitmap.at(0.1f, 0.1f), 220, 30, 30))
            assertTrue("$name: yellow top right", looksLike(bitmap.at(0.85f, 0.1f), 250, 210, 30))
            assertTrue("$name: blue below", looksLike(bitmap.at(0.5f, 0.75f), 30, 80, 200))
        }
    }

    @Test fun readNoBiggerThanNeeded() {
        // A 120 by 200 photo is read at a quarter size for a 30 by 50 screen, which that just
        // covers, but at half size for 31 by 51: never smaller than the screen.
        fun read(w: Int, h: Int) = Shuffle.readPhoto(RuntimeEnvironment.getApplication(), photo(6), w, h)!!.let { it.width to it.height }
        assertEquals(30 to 50, read(30, 50))
        assertEquals(60 to 100, read(31, 51))
    }
}
