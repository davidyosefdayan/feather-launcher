package app.featherlauncher.keyboard

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import app.featherlauncher.typing.Language

/** The keyboard's own settings, shared by the keyboard and the settings page. */
class KeyboardSettings(context: Context) {
    private val sp = context.getSharedPreferences("keyboard", Context.MODE_PRIVATE)

    /** The languages turned on, in the order the language key goes through them. */
    var languages: List<Language>
        get() = sp.getString("languages", null)?.split(',')?.mapNotNull(Language::byCode)?.ifEmpty { null } ?: listOf(Language.ENGLISH)
        set(value) = sp.edit().putString("languages", value.joinToString(",") { it.code }).apply()

    /** The language being typed, one of [languages]. */
    var language: Language
        get() = Language.byCode(sp.getString("language", "") ?: "")?.takeIf { it in languages } ?: languages.first()
        set(value) = sp.edit().putString("language", value.code).apply()

    /** T9 (true) or abc (false), the last one chosen for typing text. */
    var predictive: Boolean
        get() = sp.getBoolean("predictive", true)
        set(value) = sp.edit().putBoolean("predictive", value).apply()

    /** A light buzz with each key touched on the screen. */
    var vibrate: Boolean
        get() = sp.getBoolean("vibrate", true)
        set(value) = sp.edit().putBoolean("vibrate", value).apply()

    /** Typing a word by sliding a finger across its letters. */
    var swipe: Boolean
        get() = sp.getBoolean("swipe", true)
        set(value) = sp.edit().putBoolean("swipe", value).apply()

    /**
     * Typing words with the number keys (T9, abc). Off, the keys stay on the screen and the
     * number keys type numbers.
     */
    var keypadTyping: Boolean
        get() = sp.getBoolean("keypadTyping", true)
        set(value) = sp.edit().putBoolean("keypadTyping", value).apply()

    companion object {
        /** Whether Feather's keyboard is turned on in Android's keyboard settings. */
        fun isEnabled(context: Context): Boolean {
            val imm = context.getSystemService(InputMethodManager::class.java)
            return imm.enabledInputMethodList.any { it.packageName == context.packageName }
        }

        /** Whether Feather's keyboard is the one in use. */
        fun isSelected(context: Context): Boolean {
            val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: return false
            return ComponentName.unflattenFromString(id)?.packageName == context.packageName
        }
    }
}
