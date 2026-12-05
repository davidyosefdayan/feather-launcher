package app.featherlauncher

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import app.featherlauncher.keyboard.FeatherKeyboard
import app.featherlauncher.keyboard.KeyboardColors
import app.featherlauncher.keyboard.KeyboardHost

/** Starts before anything else in the app, the keyboard included, and plugs the launcher into the keyboard. */
class FeatherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        FeatherKeyboard.host = KeyboardLink
    }
}

/** What the keyboard gets from the launcher: shortcuts for held keys, going back, settings, contact names and emails, app names and the theme's colors. */
object KeyboardLink : KeyboardHost {
    /** Holding a key while typing does its Feather shortcut, as it does everywhere else. */
    override fun onKeyHeld(context: Context, keyCode: Int, app: String?): Boolean {
        val shortcut = heldShortcut(context, keyCode, app) ?: return false
        KeyActionRunner.run(context, shortcut.action, LauncherService.running)
        return true
    }

    private fun heldShortcut(context: Context, keyCode: Int, app: String?) =
        KeyShortcuts.get(context).forKey(keyCode, app, false).firstOrNull { it.press == Press.LONG }

    override fun openSettings(context: Context) {
        context.startActivity(
            Intent(context, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_PAGE, SettingsActivity.Page.KEYBOARD.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override fun names(context: Context): List<String> {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val names = ArrayList<String>()
        runCatching {
            context.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY), null, null, null,
            )?.use { c -> while (c.moveToNext()) c.getString(0)?.let(names::add) }
        }
        return names
    }

    override fun emails(context: Context): List<String> {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val emails = ArrayList<String>()
        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Email.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS), null, null, null,
            )?.use { c -> while (c.moveToNext()) c.getString(0)?.trim()?.takeIf { '@' in it }?.let(emails::add) }
        }
        return emails.distinctBy { it.lowercase() }
    }

    override fun apps(context: Context): List<String> = runCatching {
        context.getSystemService(android.content.pm.LauncherApps::class.java)
            .getActivityList(null, android.os.Process.myUserHandle())
            .map { it.label.toString() }
            .distinct()
    }.getOrDefault(emptyList())

    override fun lastWasTouch(): Boolean? = LastInput.lastWasTouch()

    override fun colors(context: Context): KeyboardColors {
        val prefs = Prefs(context)
        val p = Palette.from(context, prefs.colorStyle, prefs.themeMode, prefs.accentColor)
        // Keys stand out from the background: lighter than it in light mode, as on Gboard.
        return KeyboardColors(
            background = if (p.dark) p.surface else p.surfaceHigh,
            key = if (p.dark) p.surfaceHigh else p.surface,
            specialKey = if (p.dark) p.surfaceScrolled else Palette.hsl(0f, 0f, 0.83f),
            pressed = p.accentSurface,
            text = p.text,
            textSecondary = p.textSecondary,
            accent = p.accent,
            onAccent = p.onAccent,
            selected = p.accentSurface,
            dark = p.dark,
        )
    }
}
