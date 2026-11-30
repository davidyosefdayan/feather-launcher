package app.featherlauncher

import android.Manifest
import android.app.WallpaperManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Photo Shuffle: the wallpaper changes by itself through a set of photos. The set is one of the
 * phone's albums (read each time, so new photos in it join in), photos chosen one by one
 * (copied into Feather, so they stay even if the originals go), or one of the collections. It
 * moves on when the screen turns on, every hour, or every day, looked at whenever the screen
 * turns on or the home screen shows.
 */
object Shuffle {
    enum class Every(val label: String, val ms: Long) {
        WAKE("Each time the screen turns on", 0),
        HOUR("Every hour", 60 * 60_000L),
        DAY("Every day", 24 * 60 * 60_000L),
    }

    /** Where the photos come from. */
    enum class Source { ALBUM, PHOTOS, COLLECTION }

    /** One of the phone's albums: a folder of photos, as the phone's gallery shows them. */
    class Album(val id: String, val name: String, val count: Int, val cover: Uri)

    // Behind whatever's on screen: it runs as the phone wakes, while the lock screen animates.
    private val io = Executors.newSingleThreadExecutor { work ->
        Thread { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); work.run() }
    }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var busy = false

    /** A change of set or a start while a photo was being set: it runs again once that one is done. */
    private var again = false
    private var againDone: ((Boolean) -> Unit)? = null

    private fun folder(context: Context) = File(context.filesDir, "shuffle")

    /** The album photo set last, as it was set, for the Wallpaper page's preview. */
    private fun albumCurrent(context: Context) = File(context.filesDir, "shuffle_current.jpg")

    /** The collections' photos, kept once downloaded, so the shuffle doesn't download one at every wake. */
    private fun downloads(context: Context) = File(context.cacheDir, "shuffle")

    fun source(prefs: Prefs) = when {
        prefs.shuffleAlbum != null -> Source.ALBUM
        prefs.shuffleCollection != null -> Source.COLLECTION
        else -> Source.PHOTOS
    }

    /** What the photos are, for the Wallpaper page: the album's or collection's name. */
    fun sourceName(prefs: Prefs) = when (source(prefs)) {
        Source.ALBUM -> prefs.shuffleAlbumName ?: "Album"
        Source.COLLECTION -> prefs.shuffleCollection!!
        Source.PHOTOS -> "Selected photos"
    }

    /** The photos chosen one by one, in the order they were added. */
    fun photos(context: Context): List<File> = folder(context).listFiles()
        ?.filter { it.isFile && !it.name.endsWith(".part") }?.sortedBy { it.name }.orEmpty()

    // region The phone's albums

    /** Feather may read the phone's photos: all of them, or (Android 14 and later) the ones allowed. */
    fun canReadPhotos(context: Context): Boolean = granted(context, readPermission()) ||
        (Build.VERSION.SDK_INT >= 34 && granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))

    /** Only some photos were allowed (Android 14 and later), so albums show only those. */
    fun onlySomePhotos(context: Context) = canReadPhotos(context) && !granted(context, readPermission())

    /** What to ask for to read the phone's photos. */
    fun permissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun readPermission() =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** The phone's albums, biggest first, Camera on top as in the phone's gallery. Reads the photos: not for the main thread. */
    fun albums(context: Context): List<Album> {
        if (!canReadPhotos(context)) return emptyList()
        val found = LinkedHashMap<String, Triple<String, Int, Long>>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME),
                null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val bucket = c.getString(1) ?: continue
                    val known = found[bucket]
                    // The newest photo is the cover.
                    found[bucket] = if (known == null) Triple(c.getString(2) ?: "Photos", 1, c.getLong(0)) else known.copy(second = known.second + 1)
                }
            }
        }
        return found.map { (id, info) ->
            Album(id, info.first, info.second, ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, info.third))
        }.sortedWith(compareBy<Album> { it.name != "Camera" }.thenByDescending { it.count })
    }

    /** The photos in album [id] (null: every photo), newest first. Not for the main thread. */
    fun albumPhotos(context: Context, id: String?): List<Uri> {
        if (!canReadPhotos(context)) return emptyList()
        return runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
                id?.let { "${MediaStore.Images.Media.BUCKET_ID} = ?" }, id?.let { arrayOf(it) }, "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                List(c.count) { c.moveToNext(); ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) }
            }
        }.getOrNull().orEmpty()
    }

    // endregion

    /** The photo the shuffle set last, if it's still on the phone. */
    fun current(context: Context): File? {
        val prefs = Prefs(context)
        val index = prefs.shuffleIndex
        return when (source(prefs)) {
            Source.ALBUM -> albumCurrent(context).takeIf { it.exists() }
            Source.PHOTOS -> photos(context).getOrNull(index)
            Source.COLLECTION -> {
                val ids = WallpaperActivity.collection(prefs.shuffleCollection!!) ?: return null
                val (w, h) = screen(context)
                ids.getOrNull(index)?.let { File(downloads(context), "$it-${w}x$h.jpg") }?.takeIf { it.exists() }
            }
        }
    }

    /** Photo Shuffle goes through album [id] (called [name]) from now on. */
    fun useAlbum(context: Context, id: String, name: String) {
        val prefs = Prefs(context)
        prefs.shuffleAlbum = id
        prefs.shuffleAlbumName = name
        prefs.shuffleCollection = null
        restart(context)
    }

    /** Photo Shuffle goes through the collection called [name] from now on. */
    fun useCollection(context: Context, name: String) {
        val prefs = Prefs(context)
        prefs.shuffleAlbum = null
        prefs.shuffleCollection = name
        downloads(context).deleteRecursively()
        restart(context)
    }

    /** Photo Shuffle goes through the photos chosen one by one from now on. */
    fun usePhotos(context: Context) {
        val prefs = Prefs(context)
        prefs.shuffleAlbum = null
        prefs.shuffleCollection = null
        restart(context)
    }

    /** From the start of the new set; while it's on, the wallpaper changes to its first photo now. */
    private fun restart(context: Context) {
        val prefs = Prefs(context)
        prefs.shuffleIndex = -1
        prefs.shuffleLast = 0
        if (prefs.shuffleOn) next(context, force = true)
    }

    /** Copies [uris] in after the photos already chosen. Calls [done] with how many were added. */
    fun addPhotos(context: Context, uris: List<Uri>, done: (Int) -> Unit) = io.execute {
        val dir = folder(context).apply { mkdirs() }
        val (w, h) = screen(context)
        // Named by when they were added, so they sort after the ones before.
        val stamp = System.currentTimeMillis()
        var added = 0
        uris.forEachIndexed { i, uri ->
            runCatching {
                val cropped = decode(context, uri, w, h) ?: return@runCatching
                val part = File(dir, "%d-%04d.jpg.part".format(stamp, i))
                part.outputStream().use { cropped.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                cropped.recycle()
                if (part.renameTo(File(dir, part.name.removeSuffix(".part")))) added++
            }
        }
        main.post { done(added) }
    }

    /** Takes [files] out of the chosen photos. With none left, Photo Shuffle turns off and the wallpaper stays. */
    fun remove(context: Context, files: List<File>) {
        val prefs = Prefs(context)
        val before = photos(context)
        val current = before.getOrNull(prefs.shuffleIndex)
        files.forEach { it.delete() }
        val after = photos(context)
        // It carries on from the photo it's on, or the one before where that was taken out.
        prefs.shuffleIndex = current?.let { c -> after.indexOf(c).takeIf { it >= 0 } ?: (after.indexOfLast { it.name < c.name }) } ?: -1
        if (after.isEmpty() && prefs.shuffleOn && source(prefs) == Source.PHOTOS) {
            CurrentWallpaper.keep(context)
            stop(context)
        }
    }

    /** Turns it on with the set chosen: the wallpaper changes to its first photo now. */
    fun start(context: Context, done: (Boolean) -> Unit) {
        val prefs = Prefs(context)
        prefs.shuffleOn = true
        prefs.shuffleIndex = -1
        prefs.shuffleLast = 0
        // One wallpaper that changes by itself at a time.
        WeatherWallpaper.stop(context)
        next(context, force = true, done = done)
    }

    fun stop(context: Context) {
        Prefs(context).shuffleOn = false
    }

    /** Called when the screen turns on ([screenOn]) or the home screen shows: moves on if it's time. */
    fun next(context: Context, screenOn: Boolean = false, force: Boolean = false, done: ((Boolean) -> Unit)? = null) {
        val app = context.applicationContext
        val prefs = Prefs(app)
        if (busy && force) {
            again = true
            done?.let { againDone = it }
            return
        }
        if (!prefs.shuffleOn || busy) {
            done?.invoke(false)
            return
        }
        val every = prefs.shuffleEvery
        val now = System.currentTimeMillis()
        val due = force || if (every == Every.WAKE) screenOn else now - prefs.shuffleLast >= every.ms
        if (!due) return
        val source = source(prefs)
        val album = prefs.shuffleAlbum
        val ids = prefs.shuffleCollection?.let { name -> WallpaperActivity.collection(name) }
        val last = prefs.shuffleIndex
        busy = true
        io.execute {
            val (w, h) = screen(app)
            // The album is read each time: photos taken since join in, deleted ones drop out.
            val count = when (source) {
                Source.ALBUM -> -1
                Source.COLLECTION -> ids?.size ?: 0
                Source.PHOTOS -> photos(app).size
            }
            var index = -1
            val ok = runCatching {
                val file = when (source) {
                    Source.ALBUM -> {
                        val uris = albumPhotos(app, album!!)
                        check(uris.isNotEmpty())
                        index = (last + 1) % uris.size
                        val picture = decode(app, uris[index], w, h) ?: error("Can't read the photo")
                        val file = albumCurrent(app)
                        val part = File(file.path + ".part")
                        part.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                        picture.recycle()
                        check(part.renameTo(file))
                        file
                    }
                    Source.COLLECTION -> {
                        check(count > 0)
                        index = (last + 1) % count
                        downloaded(app, ids!![index], w, h)
                    }
                    Source.PHOTOS -> {
                        check(count > 0)
                        index = (last + 1) % count
                        photos(app)[index]
                    }
                }
                set(app, file ?: error("No photo"), w, h)
                // A download that turned out not to be a picture is fetched again next time.
            }.onFailure { if (source == Source.COLLECTION && index >= 0) ids?.getOrNull(index)?.let { File(downloads(app), "$it-${w}x$h.jpg").delete() } }.isSuccess
            main.post {
                busy = false
                if (again) {
                    // The set changed meanwhile: its first photo goes up now, from the start.
                    again = false
                    val then = againDone
                    againDone = null
                    done?.invoke(ok)
                    next(app, force = true, done = then)
                    return@post
                }
                // Offline (a collection's photo didn't come), or the album can't be read: it tries again next time.
                if (ok) {
                    prefs.shuffleIndex = index
                    prefs.shuffleLast = now
                }
                done?.invoke(ok)
            }
        }
    }

    /** The photo at [uri], read no bigger than needed and cropped to [w] by [h]; null if it can't be read. */
    private fun decode(context: Context, uri: Uri, w: Int, h: Int): Bitmap? {
        val bitmap = readPhoto(context, uri, w, h) ?: return null
        // Kept cropped to the screen, so each change hands it to Android as it is.
        return crop(bitmap, w, h).also { bitmap.recycle() }
    }

    /**
     * The photo at [uri] the right way up, read big enough to cover [w] by [h] and no bigger than
     * needed; null if it can't be read. Cameras often save a photo on its side, with a note in
     * the file saying how to turn it, as galleries do.
     */
    fun readPhoto(context: Context, uri: Uri, w: Int, h: Int): Bitmap? {
        val resolver = context.contentResolver
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        // Turned a quarter, its width is the height on screen.
        val turned = orientation in setOf(ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE)
        val width = if (turned) bounds.outHeight else bounds.outWidth
        val height = if (turned) bounds.outWidth else bounds.outHeight
        var sample = 1
        while (width / (sample * 2) >= w && height / (sample * 2) >= h) sample *= 2
        val bitmap = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also { if (it !== bitmap) bitmap.recycle() }
    }

    /**
     * Sets [file] as the wallpaper: as it is when it's already the screen's size (no decoding,
     * scaling or encoding here), otherwise cropped to it first.
     */
    private fun set(context: Context, file: File, w: Int, h: Int) {
        val manager = WallpaperManager.getInstance(context)
        val flags = WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth == w && bounds.outHeight == h) {
            file.inputStream().use { manager.setStream(it, null, true, flags) }
        } else {
            val picture = BitmapFactory.decodeFile(file.path)?.let { crop(it, w, h) } ?: error("Can't read ${file.name}")
            manager.setBitmap(picture, null, true, flags)
            picture.recycle()
        }
    }

    /** Photo [id] of a collection at [w] by [h], downloaded the first time; null offline. */
    private fun downloaded(context: Context, id: Int, w: Int, h: Int): File? {
        val file = File(downloads(context).apply { mkdirs() }, "$id-${w}x$h.jpg")
        if (file.exists()) return file
        val part = File(file.path + ".part")
        return runCatching {
            (URL("https://picsum.photos/id/$id/$w/$h").openConnection() as HttpURLConnection).run {
                connectTimeout = 10_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
            }
            // A filter's or a hotspot's page in place of the photo isn't kept.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(part.path, bounds)
            check(bounds.outWidth > 0)
            check(part.renameTo(file))
            file
        }.getOrElse { part.delete(); null }
    }

    /** [bitmap] scaled to cover [w] by [h], centered. */
    fun crop(bitmap: Bitmap, w: Int, h: Int): Bitmap {
        val scale = maxOf(w.toFloat() / bitmap.width, h.toFloat() / bitmap.height)
        val sw = (w / scale).toInt()
        val sh = (h / scale).toInt()
        val left = (bitmap.width - sw) / 2
        val top = (bitmap.height - sh) / 2
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(bitmap, Rect(left, top, left + sw, top + sh), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }

    /**
     * The whole screen, the bars included, since the wallpaper runs under them. On Android 11
     * [android.util.DisplayMetrics] leaves the navigation bar out, and a picture that short gets
     * stretched to fit, which zooms it in and cuts off its sides.
     */
    fun screen(context: Context): Pair<Int, Int> {
        val m = context.resources.displayMetrics
        val real = android.graphics.Point()
        @Suppress("DEPRECATION")
        context.getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.getRealSize(real)
        return maxOf(real.x, m.widthPixels) to maxOf(real.y, m.heightPixels)
    }
}
