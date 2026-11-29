package app.featherlauncher

import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import app.featherlauncher.keyboard.KeyboardSettings
import app.featherlauncher.keyboard.TypingData
import app.featherlauncher.typing.Language
import app.featherlauncher.typing.Letters

/** Settings for Feather Keyboard: turning it on, its languages, and the words it knows. */
class KeyboardPage(private val s: SettingsActivity) {
    private val settings = KeyboardSettings(s)

    fun build(p: Palette) {
        val content = s.content
        val enabled = KeyboardSettings.isEnabled(s)
        val selected = KeyboardSettings.isSelected(s)

        content.addView(s.spacer())
        content.addView(Components.group(s, p, listOf(when {
            !enabled -> Components.row(s, p, R.drawable.ic_keyboard, "Turn on Feather Keyboard", chevron = true, inset = Ui.SPACE_L) {
                s.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            !selected -> Components.row(s, p, R.drawable.ic_keyboard, "Use Feather Keyboard", chevron = true, inset = Ui.SPACE_L) { use() }
            else -> Components.row(s, p, R.drawable.ic_keyboard, "Keyboard", "Feather Keyboard", chevron = true, inset = Ui.SPACE_L) {
                s.getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            }
        })))
        content.addView(Components.footnote(s, p, when {
            !enabled -> "Turn on Feather Keyboard in your phone's keyboard settings, then come back here to start using it."
            !selected -> "Feather Keyboard is turned on. Choose it to type with it."
            else -> "T9 on the number keys and a keyboard on the screen, in one."
        }))

        content.addView(s.heading(p, "Languages"))
        content.addView(s.spacer())
        val on = settings.languages
        content.addView(Components.group(s, p, Language.ALL.map { language ->
            Components.toggleRow(s, p, R.drawable.ic_set_language, language.englishName, language in on) { checked ->
                val next = if (checked) Language.ALL.filter { it in settings.languages || it == language }
                else settings.languages - language
                // One language always stays on.
                if (next.isNotEmpty()) settings.languages = next
                s.build()
            }
        }))
        if (on.size > 1) content.addView(Components.footnote(s, p, "Switch languages with the globe key, or * on the number keys."))

        content.addView(s.heading(p, "Typing"))
        content.addView(s.spacer())
        content.addView(Components.group(s, p, listOf(
            Components.toggleRow(s, p, R.drawable.ic_vibration, "Vibrate on key press", settings.vibrate) { settings.vibrate = it },
            Components.toggleRow(s, p, R.drawable.ic_swipe, "Swipe to type", settings.swipe) { settings.swipe = it },
        )))
        content.addView(Components.footnote(s, p, "Slide your finger from letter to letter to type a word."))

        content.addView(s.heading(p, "Words"))
        content.addView(s.spacer())
        val added = Language.ALL.sumOf { TypingData.predictor(s, it).user.added().size }
        content.addView(Components.group(s, p, listOf(
            Components.row(s, p, R.drawable.ic_text_fields, "Your words", if (added == 0) "None" else added.toString(), chevron = true, inset = Ui.SPACE_L) {
                s.open(SettingsActivity.Page.WORDS)
            },
            Components.row(s, p, R.drawable.ic_history, "Forget learned words", inset = Ui.SPACE_L) { forget() },
        )))

        content.addView(s.heading(p, "Number keys"))
        content.addView(s.spacer())
        val keypad = settings.keypadTyping
        content.addView(Components.group(s, p, listOf(
            Components.toggleRow(s, p, R.drawable.ic_dialpad, "Type with the number keys", keypad) {
                settings.keypadTyping = it
                s.build()
            },
        )))
        content.addView(Components.footnote(s, p, if (keypad) {
            "# changes the mode: T9, abc or 123.\n" +
                "* changes the letters: each language, and capitals.\n" +
                "1 types symbols and emoji.\n" +
                "Hold a key to type it, or to run its shortcut if it has one."
        } else {
            "The keyboard stays on the screen, and the number keys type numbers."
        }))
    }

    /** Your words: the ones you added, in every language, with a way to add more. */
    fun buildWords(p: Palette) {
        val content = s.content
        content.addView(s.spacer())
        content.addView(Components.group(s, p, listOf(
            Components.row(s, p, R.drawable.ic_add, "Add a word", inset = Ui.SPACE_L) {
                s.overlays.showInput("Add a word", "", "Word", action = "Add") { text ->
                    val word = text.trim().split(' ').first()
                    if (word.isNotEmpty()) {
                        // The word goes to a language its letters are in: the one typed in last
                        // if it fits (Hebrew or Yiddish), else another that's on.
                        val hebrewLetters = word.any(Letters::isHebrew)
                        val fits = settings.languages.filter { it.rightToLeft == hebrewLetters }
                        val language = settings.language.takeIf { it in fits } ?: fits.firstOrNull()
                            ?: if (hebrewLetters) Language.HEBREW else Language.ENGLISH
                        val predictor = TypingData.predictor(s, language)
                        // Curses and the like are never suggested, so they aren't added either.
                        if (predictor.isBlocked(word)) {
                            android.widget.Toast.makeText(s, "This word can't be added", android.widget.Toast.LENGTH_SHORT).show()
                            return@showInput
                        }
                        predictor.user.add(Letters.withFinals(word))
                        predictor.ownWordsChanged()
                        TypingData.saveNow()
                    }
                    s.build()
                }
            },
        )))
        for (language in Language.ALL) {
            val predictor = TypingData.predictor(s, language)
            val words = predictor.user.added()
            if (words.isEmpty()) continue
            content.addView(s.heading(p, language.englishName))
            content.addView(s.spacer())
            content.addView(Components.group(s, p, words.map { word ->
                Components.row(s, p, R.drawable.ic_trash, word, inset = Ui.SPACE_L) {
                    predictor.user.remove(word)
                    predictor.ownWordsChanged()
                    TypingData.saveNow()
                    s.build()
                }
            }))
        }
        content.addView(Components.footnote(s, p, "Feather Keyboard suggests these words as you type. Tap a word to remove it."))
    }

    /** Switches to Feather Keyboard: straight away when Feather's accessibility service can, or with Android's list. */
    private fun use() {
        val id = s.getSystemService(InputMethodManager::class.java).enabledInputMethodList.firstOrNull { it.packageName == s.packageName }?.id
        val switched = id != null && LauncherService.running?.softKeyboardController?.switchToInputMethod(id) == true
        if (!switched) s.getSystemService(InputMethodManager::class.java).showInputMethodPicker()
        s.root.postDelayed({ s.build() }, 300)
    }

    private fun forget() {
        s.confirm("Forget learned words?", "Feather Keyboard forgets the words it learned from your typing. Words you added stay.", "Forget", "Cancel") {
            for (language in Language.ALL) TypingData.predictor(s, language).user.forgetLearned()
            TypingData.saveNow()
            s.build()
        }
    }
}
