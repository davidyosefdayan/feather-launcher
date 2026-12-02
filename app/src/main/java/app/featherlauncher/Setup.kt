package app.featherlauncher

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The permissions and switches the launcher's features need, each with why and a button that
 * goes straight to the right place, so nobody has to hunt through the phone's settings.
 */
object Setup {
    class Item(
        val title: String,
        val why: String,
        val icon: Int,
        val done: (Context) -> Boolean,
        val start: (Activity) -> Unit,
        /** Where to change it once it's on: the app's page in the phone's settings, unless it has its own. */
        val manage: ((Activity) -> Unit)? = null,
        /** Its name once it's on, when [title] asks for it ("Set Feather Launcher as your home app"). */
        val allowedTitle: String = title,
        /** The Android permissions behind it, when it's one Android asks about itself (not a page in settings). */
        val permissions: Array<String> = emptyArray(),
    )

    /** Everything Feather can ask for, in the order the Permissions page lists them. */
    val items get() = listOf(HOME, ACCESSIBILITY, NOTIFICATIONS) + permissions + INSTALL

    /** "4 of 10 allowed", for the Permissions row in Settings. */
    fun summary(context: Context) = "${items.count { it.done(context) }} of ${items.size} allowed"

    fun isHome(context: Context) = HOME.done(context)

    val HOME = Item("Set Feather Launcher as your home app", "Open Feather Launcher when you press Home", R.drawable.ic_home,
            done = { it.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME) },
            start = { a ->
                @Suppress("DEPRECATION")
                a.startActivityForResult(a.getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME), 0)
            },
            manage = { a -> open(a, Intent(Settings.ACTION_HOME_SETTINGS), null) },
            allowedTitle = "Default home app")

    val ACCESSIBILITY: Item = Item("Accessibility", "For app limits and key shortcuts, including holding number keys", R.drawable.ic_unlock,
            done = LauncherService::isEnabled,
            start = { a ->
                // Opens Launcher's own switch; older phones get the list instead.
                val component = ComponentName(a, LauncherService::class.java).flattenToString()
                open(a, Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, component),
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            manage = { a -> ACCESSIBILITY.start(a) })

    val NOTIFICATIONS: Item = Item("Notification access", "For badges on app icons, notification filters, and app limits", R.drawable.ic_notification,
            done = NotificationService::isEnabled,
            start = { a ->
                val component = ComponentName(a, NotificationService::class.java).flattenToString()
                open(a, Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component),
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            manage = { a -> NOTIFICATIONS.start(a) })

    /**
     * Installing updates: Android's "Install unknown apps" switch for Feather Launcher. Asked for
     * the first time an update is installed.
     */
    val INSTALL: Item = Item("Install updates", "So Feather Launcher can update itself", R.drawable.ic_arrow_downward,
            done = { it.packageManager.canRequestPackageInstalls() },
            start = { a -> open(a, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")), null) },
            manage = { a -> INSTALL.start(a) })

    /** Android 13 and newer only show notifications once they're allowed; older Android always does. */
    private val notificationsAsked = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU

    /** The same permission as the Notifications item, offered in the Updates sheet for what it does there. */
    val UPDATE_NOTIFICATIONS = if (!notificationsAsked) null else
        permission(arrayOf(Manifest.permission.POST_NOTIFICATIONS), "Update notifications",
            "Get a notification when there's a new version", R.drawable.ic_notification)

    private val permissions = listOfNotNull(
        permission(Manifest.permission.READ_CONTACTS, "Contacts", "To find people in Smart Search", R.drawable.ic_contact),
        permission(Manifest.permission.READ_CALL_LOG, "Call history", "So people you call often come first in Smart Search", R.drawable.ic_history),
        permission(Manifest.permission.CALL_PHONE, "Phone calls", "So calling from search starts the call right away", R.drawable.ic_phone_call),
        // Before Android 13, apps could show notifications without asking.
        if (notificationsAsked)
            permission(Manifest.permission.POST_NOTIFICATIONS, "Notifications", "For update notifications, and to tell you when an app limit stops an app's sound", R.drawable.ic_notification)
        else null,
        permission(Manifest.permission.READ_CALENDAR, "Calendar", "To show your events in Up next and the Calendar widget", R.drawable.ic_calendar),
        permission(Manifest.permission.ACCESS_COARSE_LOCATION, "Location", "To show local weather and calculate daily times", R.drawable.ic_location),
        permission(
            if (notificationsAsked) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
            else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE),
            "Photos and media", "For Photo Shuffle, and to find photos, videos and music in Smart Search", R.drawable.ic_photo),
    )

    fun pending(context: Context) = items.filter { !it.done(context) }

    private fun permission(name: String, title: String, why: String, icon: Int) = permission(arrayOf(name), title, why, icon)

    /** Done once any of [names] is allowed (photos are allowed without music, say). */
    private fun permission(names: Array<String>, title: String, why: String, icon: Int) = Item(title, why, icon, permissions = names,
        done = { c -> names.any { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } },
        start = { a ->
            val name = names.first()
            val asked = a.getSharedPreferences("launcher", Context.MODE_PRIVATE)
            // Once Android stops showing the question, the app's own settings page is the only way.
            if (asked.getBoolean("asked_$name", false) && !a.shouldShowRequestPermissionRationale(name)) {
                appSettings(a)
            } else {
                asked.edit().putBoolean("asked_$name", true).apply()
                a.requestPermissions(names, 0)
            }
        },
        manage = ::appSettings)

    /**
     * Asks for every one of [items] Android asks about itself, in one go (its questions come one
     * after another). Ones Android has stopped asking about are left to their own Turn on button.
     */
    /** The items whose permissions Android can still ask for: not on yet, and not turned down for good. */
    fun askable(a: Activity, items: List<Item>): List<Item> {
        val asked = a.getSharedPreferences("launcher", Context.MODE_PRIVATE)
        return items.filter { !it.done(a) && it.permissions.isNotEmpty() }
            .filterNot { asked.getBoolean("asked_${it.permissions.first()}", false) && !a.shouldShowRequestPermissionRationale(it.permissions.first()) }
    }

    fun askAll(a: Activity, items: List<Item>) {
        val asked = a.getSharedPreferences("launcher", Context.MODE_PRIVATE)
        val names = askable(a, items)
            .onEach { asked.edit().putBoolean("asked_${it.permissions.first()}", true).apply() }
            .flatMap { it.permissions.toList() }
        if (names.isNotEmpty()) a.requestPermissions(names.toTypedArray(), 0)
    }

    /** Feather Launcher's page in the phone's settings, where its permissions can be turned off. */
    private fun appSettings(a: Activity) =
        open(a, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.packageName, null)), null)

    private fun open(a: Activity, intent: Intent, fallback: Intent?) {
        runCatching { a.startActivity(intent) }.onFailure { fallback?.let { f -> runCatching { a.startActivity(f) } } }
    }

    /** One item that's on: icon, what and why, and "Allowed"; tapping it goes where it can be changed. */
    fun allowedRow(a: Activity, p: Palette, item: Item): View =
        Components.row(a, p, item.icon, item.allowedTitle, "Allowed", subtitle = item.why, chevron = true, inset = Ui.SPACE_L) {
            (item.manage ?: item.start)(a)
        }

    /** One item: icon, what and why, and a Turn on button. */
    fun row(a: Activity, p: Palette, item: Item, onStart: () -> Unit = {}): View = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(a, Ui.SPACE_L), Ui.dp(a, Ui.SPACE_M), Ui.dp(a, Ui.SPACE_M), Ui.dp(a, Ui.SPACE_M))
        background = Ui.pressable(a, 0)
        isFocusable = true
        addView(ImageView(a).apply {
            setImageResource(item.icon)
            imageTintList = android.content.res.ColorStateList.valueOf(p.textSecondary)
        }, LinearLayout.LayoutParams(Ui.dp(a, 22), Ui.dp(a, 22)))
        addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(a).apply {
                text = item.title
                style(TextStyle.Body, p.text)
            })
            addView(TextView(a).apply {
                text = item.why
                style(TextStyle.Secondary, p.textSecondary)
                setPadding(0, Ui.dp(a, Ui.SPACE_XS), 0, 0)
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = Ui.dp(a, Ui.SPACE_L)
            marginEnd = Ui.dp(a, Ui.SPACE_S)
        })
        val go = {
            onStart()
            item.start(a)
        }
        addView(Components.pillButton(a, "Turn on", p.accent, p.onAccent) { go() }.apply { isFocusable = false },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(a, 36)))
        setOnClickListener { go() }
    }
}
