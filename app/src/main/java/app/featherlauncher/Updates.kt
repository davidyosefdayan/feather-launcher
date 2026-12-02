package app.featherlauncher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Updates from the app's GitHub releases, without an app store. Once a day, when the home screen
 * opens, it looks at the latest release; when that's newer than this version, Settings offers it
 * and a notification says so. Installing downloads the APK, checks it against the release, and
 * hands it to Android's installer, which only accepts it if it's signed with the same key.
 */
class Updates private constructor(private val context: Context) {
    /**
     * [code] is a beta's versionCode, which is how betas are compared; 0 for a release. [published]
     * is when it came out. [history] is what's new in it and in every release since this version,
     * newest first, so someone who skipped one still reads about it.
     */
    class Release(val version: String, val apkUrl: String, val size: Long, val sha256: String?, val notes: String,
        val code: Long = 0, val published: Long = 0, history: List<Notes> = emptyList()) {
        val history: List<Notes> = history.ifEmpty { listOf(Notes(version, notes)) }
    }

    /** One version's release notes, as written on GitHub. */
    class Notes(val version: String, val text: String)

    /** Where an update is: nothing yet, downloading ([percent]), handed to Android, or stopped with a reason. */
    sealed class State {
        object Idle : State()
        class Downloading(val percent: Int) : State()
        object Installing : State()
        class Failed(val reason: String) : State()
    }

    private val sp = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val currentVersion: String = info.versionName ?: "0"
    private val currentCode = info.longVersionCode

    /** Feather Dev doesn't update itself: GitHub's releases are the real Feather, a different app. */
    val isDev = context.packageName.endsWith(".dev")

    /** The newest release, if it's newer than this version. */
    var available: Release? = load()
        private set

    /**
     * Also offers betas, the test builds GitHub makes from every change. On by itself once a beta
     * is installed.
     */
    var betas: Boolean
        get() = sp.getBoolean("betas", " beta " in currentVersion)
        set(value) = sp.edit().putBoolean("betas", value).apply()

    /** Kept here, not on a screen, so closing the Updates sheet and opening it again shows the same progress. */
    var state: State = State.Idle
        private set(value) {
            field = value
            watchers.toList().forEach { it(value) }
        }
    private val watchers = mutableSetOf<(State) -> Unit>()

    /** Calls [watcher] with every change of [state]; the returned function stops it. */
    fun watch(watcher: (State) -> Unit): () -> Unit {
        watchers += watcher
        return { watchers -= watcher }
    }

    /** Downloading or installing right now. */
    val busy get() = state is State.Downloading || state is State.Installing

    /**
     * Sent to Android's "Install unknown apps" switch to allow updates. Kept on disk: turning it
     * on restarts Feather on some Android versions (11 does), and the update carries on after.
     */
    fun waitForInstallPermission() = sp.edit().putLong("install_asked", System.currentTimeMillis()).apply()

    /** True once, when coming back allowed within a few minutes of [waitForInstallPermission]. */
    fun takeInstallPermission(): Boolean {
        val asked = sp.getLong("install_asked", 0)
        if (asked == 0L || !context.packageManager.canRequestPackageInstalls()) return false
        sp.edit().remove("install_asked").apply()
        return System.currentTimeMillis() - asked < 10 * 60_000L
    }

    /** When GitHub was last reached, or 0. */
    val lastChecked get() = sp.getLong("checked", 0)

    /**
     * Checks again if the last check was a day or more ago. When GitHub can't be reached (offline,
     * or a filter blocks it) it waits a few hours before trying again, instead of trying at every
     * return to the home screen.
     */
    fun checkIfDue() {
        if (isDev || checking) return
        val now = System.currentTimeMillis()
        if (now - sp.getLong("checked", 0) < DAY || now - sp.getLong("tried", 0) in 0 until RETRY) return
        sp.edit().putLong("tried", now).apply()
        checking = true
        check(auto = true) {
            checking = false
            if (it) notifyIfNew()
        }
    }
    private var checking = false

    /**
     * Looks at the newest releases; [done] gets false if GitHub couldn't be reached. [auto] is the
     * once-a-day check, as opposed to pressing Check for updates.
     */
    fun check(auto: Boolean = false, done: (Boolean) -> Unit) {
        io.execute {
            // One request brings the releases, their notes and the beta (there's no beta between a
            // release and the next change).
            val all = runCatching { releases(auto) }.map { list ->
                // Releases and the beta; any other pre-release isn't offered.
                (0 until list.length()).map { list.getJSONObject(it) }
                    .filter { !it.optBoolean("draft") && (!it.optBoolean("prerelease") || it.optString("tag_name") == "beta") }
                    .mapNotNull { o -> runCatching { parse(o) }.getOrNull()?.let { it to (o.getString("tag_name") == "beta") } }
            }
            main.post {
                all.onSuccess { found ->
                    sp.edit().putLong("checked", System.currentTimeMillis()).apply()
                    val releases = found.filter { !it.second }.map { it.first }
                    val latest = releases.maxByOrNull { it.published }
                    val beta = if (betas) found.firstOrNull { it.second }?.first else null
                    // Of the release and the beta, whichever came out last.
                    save(listOfNotNull(latest, beta).filter(::isNewerThanThis).maxByOrNull { it.published }?.let { next ->
                        if (next.code > 0) next
                        else Release(next.version, next.apkUrl, next.size, next.sha256, next.notes, next.code, next.published,
                            releases.filter { isNewerThanThis(it) && !isNewer(it.version, next.version) }
                                .sortedByDescending { it.published }.map { Notes(it.version, it.notes) })
                    })
                }
                done(all.isSuccess)
            }
        }
    }

    /**
     * Downloads [release] and asks Android to install it, reporting along the way in [state]. If it
     * doesn't get as far as Android's prompt, [state] says why.
     */
    fun install(release: Release) {
        if (busy) return
        state = State.Downloading(0)
        io.execute {
            val result = runCatching {
                val apk = download(release) { pct -> main.post { if (state is State.Downloading) state = State.Downloading(pct) } }
                main.post { state = State.Installing }
                commit(apk)
            }
            main.post { result.onFailure { state = State.Failed(it.message ?: "Couldn't download the update. Try again.") } }
        }
    }

    /** What Android's installer said: [UpdateReceiver] passes it on. */
    internal fun installEnded(failed: String?) {
        state = if (failed == null) State.Idle else State.Failed(failed)
    }

    private fun download(release: Release, progress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(dir, "FeatherLauncher-${release.version.replace(' ', '-')}.apk")
        // One update on disk at a time; a good copy from an earlier try is used again.
        dir.listFiles()?.forEach { if (it != apk) it.delete() }
        if (apk.exists() && problem(apk, release) == null) return apk
        val part = File(dir, apk.name + ".part")
        runCatching { retrying {
            open(release.apkUrl).inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        if (release.size > 0) progress((100 * read / release.size).toInt().coerceAtMost(100))
                    }
                }
            }
        } }.onFailure {
            part.delete()
            throw IllegalStateException("Couldn't download the update. Check your connection.")
        }
        problem(part, release)?.let {
            part.delete()
            throw IllegalStateException(it)
        }
        part.renameTo(apk)
        return apk
    }

    /** What's wrong with a downloaded file, or null when it's the file the release lists. */
    private fun problem(file: File, release: Release): String? = when {
        release.size > 0 && file.length() != release.size -> "The download was incomplete. Try again."
        release.sha256 != null && sha256(file) != release.sha256 -> "The download was damaged. Try again."
        else -> null
    }

    /** Hands the APK to Android's installer; [UpdateReceiver] hears how it went. */
    private fun commit(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            // Once this app installed the last update, Android lets the next go through without
            // asking again. Android 11 always asks.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S)
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("update.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // Mutable: the installer adds the result to it.
            val status = PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            session.commit(status.intentSender)
        }
    }

    /** A notification the first time a version is found; tapping it opens Settings. */
    private fun notifyIfNew() {
        val release = available ?: return
        if (sp.getString("notified", null) == release.version) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        sp.edit().putString("notified", release.version).apply()
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_UPDATE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(NOTIFICATION, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_arrow_downward)
            .setContentTitle("Update available")
            .setContentText("Feather Launcher ${release.version} is ready to download. Tap to see what's new.")
            .setStyle(Notification.BigTextStyle().bigText("Feather Launcher ${release.version} is ready to download. Tap to see what's new."))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }

    /**
     * Just updated. Android may not let Feather open its home screen by itself now (Android 11
     * doesn't, unless Feather's accessibility or notification access is on), so this says it's
     * done, and tapping it opens the home screen. The home screen clears it as it opens.
     */
    internal fun notifyUpdated() {
        if (isDev) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        // Shows at the top of the screen, without a sound: it's the answer to pressing Install.
        nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Update installed", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
            enableVibration(false)
        })
        val open = PendingIntent.getActivity(context, 1,
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(NOTIFICATION, Notification.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_check)
            .setContentTitle("Feather Launcher updated")
            .setContentText("Tap to open your home screen and see what's new.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }

    private fun save(release: Release?) {
        available = release
        sp.edit().apply {
            if (release == null) remove("release")
            else putString("release", JSONObject()
                .put("version", release.version).put("url", release.apkUrl).put("size", release.size)
                .put("sha256", release.sha256).put("notes", release.notes).put("code", release.code).put("published", release.published)
                .put("history", org.json.JSONArray(release.history.map { JSONObject().put("version", it.version).put("notes", it.text) }))
                .toString())
        }.apply()
    }

    /** The saved release, unless this version has caught up with it (it was just installed). */
    private fun load(): Release? = saved()?.takeIf { isNewerThanThis(it) }

    /** The release saved at the last check, newer or not. Saved before 1.8 it has no history. */
    private fun saved(): Release? = runCatching {
        val o = JSONObject(sp.getString("release", null) ?: return null)
        val history = o.optJSONArray("history")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { Notes(it.getString("version"), it.optString("notes")) }
        }.orEmpty()
        Release(o.getString("version"), o.getString("url"), o.optLong("size"), o.optString("sha256").ifEmpty { null }, o.optString("notes"),
            o.optLong("code"), o.optLong("published"), history)
    }.getOrNull()

    /**
     * Once, the first time this version runs after an update: the release that was installed, to
     * show what's new in it. Also clears the "update available" notification, now out of date.
     * Null after a fresh install, or when the update came from somewhere else (no notes saved).
     */
    fun takeWhatsNew(): Release? {
        if (isDev) return null
        val last = sp.getLong("version_code", 0)
        if (last == currentCode) return null
        sp.edit().putLong("version_code", currentCode).apply()
        val release = saved()
        val installed = release != null && if (release.code > 0) release.code == currentCode else release.version == currentVersion
        // Before 1.8 the version wasn't kept, so the saved release is the only sign of an update.
        // Otherwise this is a fresh install, whose "update available" notification stays.
        if (last > currentCode || (last == 0L && !installed)) return null
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
        if (!installed) return null
        sp.edit().remove("release").apply()
        return release
    }

    private fun isNewerThanThis(release: Release) = when {
        release.code > 0 -> release.code > currentCode
        isNewer(release.version, currentVersion) -> true
        // The release a beta led up to ("1.7" over "1.7 beta 120"), if it came out after the beta was installed.
        else -> " beta " in currentVersion && !isNewer(currentVersion, release.version) && release.published > info.lastUpdateTime
    }

    /**
     * GitHub's list of releases, asked through featherlauncher.com, which counts the check (see
     * "What Feather counts" in the README). When the site doesn't answer, or something else
     * answers for it (a filter's "blocked" page), straight from GitHub. A test feed is read as is.
     */
    private fun releases(auto: Boolean): org.json.JSONArray {
        if (BuildConfig.UPDATE_FEED.isNotEmpty() || isDev) return retrying { org.json.JSONArray(fetch(RELEASES)) }
        val site = countedUrl(BuildConfig.SITE, currentVersion, android.os.Build.VERSION.SDK_INT, auto)
        return runCatching { retrying(2) { org.json.JSONArray(fetch(site)) } }
            .getOrElse { retrying { org.json.JSONArray(fetch(RELEASES)) } }
    }

    private fun fetch(url: String): String = open(url).apply {
        setRequestProperty("Accept", "application/vnd.github+json")
    }.inputStream.bufferedReader().use { it.readText() }

    /**
     * Tries [block] up to three times. Internet filters on many phones (Livigent, NetSpark) often
     * turn away the first connection to a site and let the next one through.
     */
    private fun <T> retrying(times: Int = 3, block: () -> T): T {
        var last: Exception? = null
        repeat(times) { attempt ->
            try {
                return block()
            } catch (e: java.io.IOException) {
                last = e
                Thread.sleep(800L * (attempt + 1))
            }
        }
        throw last!!
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 30_000
        instanceFollowRedirects = true
    }

    companion object {
        /** How long a check that couldn't reach GitHub waits before the next. */
        private const val RETRY = 6 * 60 * 60_000L
        /**
         * The newest releases, with the beta. A test build made with -PupdateFeed reads them from
         * that address instead (see the README), so the whole update can be tried without GitHub.
         */
        private val RELEASES = BuildConfig.UPDATE_FEED.ifEmpty { "https://api.github.com/repos/davidyosefdayan/feather-launcher" } +
            "/releases?per_page=15"
        /**
         * featherlauncher.com's copy of [RELEASES], with what it counts: this version, whether
         * it's a beta, the Android version, and whether it's the daily check. Nothing else.
         */
        fun countedUrl(site: String, version: String, sdk: Int, auto: Boolean): String =
            "$site/api/releases?v=" + java.net.URLEncoder.encode(version, "UTF-8") +
                "&beta=" + (if (" beta " in version) 1 else 0) + "&sdk=$sdk&auto=" + (if (auto) 1 else 0)

        private const val DAY = 24 * 60 * 60 * 1000L
        private const val CHANNEL = "updates"
        private const val CHANNEL_DONE = "update_installed"
        private const val NOTIFICATION = 7001

        @Volatile private var instance: Updates? = null

        fun get(context: Context): Updates =
            instance ?: synchronized(this) { instance ?: Updates(context.applicationContext).also { instance = it } }

        /**
         * A release with its APK, or null when it has none. Tags look like "v1.2"; the beta's tag
         * is "beta", and its version is in its title ("Feather Launcher 1.6 beta 112").
         */
        private fun parse(o: JSONObject): Release? {
            val assets = o.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
            // GitHub publishes each file's checksum as "sha256:<hex>".
            val digest = apk.optString("digest").removePrefix("sha256:").lowercase().takeIf { it.length == 64 }
            val beta = o.getString("tag_name") == "beta"
            val version = if (beta) o.optString("name").removePrefix("Feather Launcher ") else o.getString("tag_name").removePrefix("v")
            return Release(version, apk.getString("browser_download_url"), apk.optLong("size"), digest, o.optString("body").trim(),
                if (beta) version.substringAfterLast(" beta ").toLongOrNull() ?: return null else 0,
                runCatching { java.time.Instant.parse(o.getString("published_at")).toEpochMilli() }.getOrDefault(0))
        }


        /** Compares versions like "1.10" and "1.9" number by number; a beta ("1.5 beta 112") counts as its release. */
        fun isNewer(version: String, than: String): Boolean {
            val a = version.substringBefore(' ').split('.').map { it.toIntOrNull() ?: 0 }
            val b = than.substringBefore(' ').split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(a.size, b.size)) {
                val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (d != 0) return d > 0
            }
            return false
        }

        private fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { s ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** Hears back from Android's installer: shows its prompt, or says why the update failed. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Updated: Android closed Feather to replace it, leaving whatever app was open before on
        // screen until it starts the home screen again. Start it now instead.
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            // Not over the lock screen: it would cover it while it stays locked underneath, taking
            // the keypad. Unlocking shows the home screen anyway.
            if (!context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked)
                context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            // Android doesn't always let it open (see notifyUpdated): if it hasn't in a moment, say so.
            val pending = goAsync()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (HomeActivity.running == null) Updates.get(context).notifyUpdated()
                pending.finish()
            }, 2500)
            return
        }
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            // When it works, Android restarts the launcher as the new version.
            PackageInstaller.STATUS_SUCCESS -> Updates.get(context).installEnded(null)
            // Cancelled on Android's prompt: nothing to say.
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updates.get(context).installEnded(null)
            PackageInstaller.STATUS_FAILURE_STORAGE -> Updates.get(context).installEnded("There isn't enough space on your phone. Free up some space and try again.")
            else -> {
                Updates.get(context).installEnded("The update didn't install. Try again.")
                Toast.makeText(context, "The update didn't install. Try again from Settings.", Toast.LENGTH_LONG).show()
            }
        }
    }
}
