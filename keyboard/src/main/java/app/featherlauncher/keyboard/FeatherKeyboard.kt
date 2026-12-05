package app.featherlauncher.keyboard

import android.content.Intent
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethod
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import app.featherlauncher.typing.Composer
import app.featherlauncher.typing.KeyPositions
import app.featherlauncher.typing.Language
import app.featherlauncher.typing.Letters
import app.featherlauncher.typing.Ngrams
import app.featherlauncher.typing.Slot
import kotlin.math.roundToInt

/**
 * Feather's keyboard: T9 and abc on the number keys, and a touch keyboard on the screen, typing
 * into the same word with the same suggestions. Pressing keys shows only the suggestion bar;
 * touching a text box shows the keys on the screen too.
 */
class FeatherKeyboard : InputMethodService(), TouchKeyboardView.Listener, SuggestionBar.Listener, EmojiPanel.Listener, VoiceTyping.Listener {
    /** What the number keys type. */
    private enum class Mode { T9, ABC, NUMBERS }

    private lateinit var settings: KeyboardSettings
    private lateinit var language: Language
    private lateinit var composer: Composer
    private val main = Handler(Looper.getMainLooper())

    private var root: LinearLayout? = null
    private var bar: SuggestionBar? = null
    private var touch: TouchKeyboardView? = null
    private var emoji: EmojiPanel? = null
    private lateinit var voice: VoiceTyping

    private var mode = Mode.T9
    /** The text box only takes numbers (a phone number, a code). */
    private var numbersOnly = false
    /** A box for a phone number: 0 held types +. */
    private var phoneBox = false
    /** A box for an amount that can have a decimal point (* types it) or a minus sign (# types it). */
    private var decimalBox = false
    private var signedBox = false
    private var password = false
    /** No suggestions or composing: passwords, email addresses, web addresses. */
    private var plain = false
    /** A box for an email address: the bar offers addresses (the person's own, their contacts'). */
    private var emailBox = false
    /** The addresses the bar shows in an email box, for what's typed of one. */
    private var emailChoices: List<String> = emptyList()
    private var learning = true
    private var autoCaps = false
    private var shift = TouchKeyboardView.Shift.OFF
    /** Whether the keys are on the screen, or only the suggestion bar (typing with the number keys). */
    private var touchShown = false
    private var page = Layouts.Page.LETTERS
    /** Set while asking Android to show the keyboard for a key press, so the touch keys stay hidden. */
    private var showingForKeys = false
    /** Emoji are showing in place of the keys. */
    private var emojiShown = false
    /** Searching emoji: what's been typed to search, or null when not searching. */
    private var emojiSearch: StringBuilder? = null
    private lateinit var clipboard: RecentClip

    /** Voice typing: a space to put before what's heard, and a message for the bar after it stops. */
    private var voicePrefix = ""
    private var voiceMessage: String? = null
    private val clearVoiceMessage = Runnable { voiceMessage = null; showBar() }

    /** Back in apps that don't send it as a key press (see [BackKey]). */
    private val backKey = BackKey(onDelete = { if (backDeletes()) delete() })

    /** Words to choose from after a word and a space, from what usually follows it. */
    private var nextWords: List<String> = emptyList()
        set(value) { field = value; nextPicked = -1 }
    /**
     * The next word picked with Right on the D-pad, to go in with OK, or -1. Right goes into the
     * next words and through them, Left back and out of them, as through a word's choices in T9.
     */
    private var nextPicked = -1
    private var lastWord: String? = null
    /** A space was put in after a word chosen from the bar; punctuation typed next goes before it. */
    private var autoSpace = false
    /** The last word was corrected on Space: the correction and what was typed, so Delete can undo it. */
    private var lastCorrection: Pair<String, String>? = null

    /** Where the cursor is in the text box, as it last said, or -1 if not known. */
    private var cursor = -1

    /** Keys pressed whose release this keyboard handles, and those already held long enough. */
    private val tracked = HashSet<Int>()
    private val held = HashSet<Int>()
    /**
     * Keys whose press the keyboard used (OK finishing a word, Delete, Left and Right through the
     * words): their release is kept from the app too, or OK's release would open the keys on the
     * screen, and Enter's move to the next box.
     */
    private val used = HashSet<Int>()

    /** abc and the 1 key: the key being pressed again to go through its characters. */
    private var tapKey = -1
    private var tapIndex = 0
    private var tapChars = ""
    /** Whether the character being chosen is only in the text box's composing text, not the word. */
    private var tapComposing = false
    private val tapDone = Runnable { finishTap() }

    override fun onCreate() {
        super.onCreate()
        running = this
        settings = KeyboardSettings(this)
        language = settings.language
        composer = Composer(TypingData.predictor(this, language))
        TypingData.loadNames(this)
        hasKeypad = findKeypad()
        voice = VoiceTyping(this, this)
        clipboard = RecentClip(this) { showBar() }
    }

    override fun onDestroy() {
        voice.stop()
        clipboard.close()
        backKey.unregister()
        if (running === this) running = null
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // region Showing

    /**
     * Whether the phone has number keys. Many keypad phones tell Android they have no keyboard
     * (the M5 does), so the keys themselves are looked for.
     */
    private var hasKeypad = false

    private fun findKeypad(): Boolean = InputDevice.getDeviceIds().any { id ->
        val device = InputDevice.getDevice(id) ?: return@any false
        !device.isVirtual && device.supportsSource(InputDevice.SOURCE_KEYBOARD) &&
            device.hasKeys(KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_9).all { it }
    }

    override fun onCreateInputView(): View {
        val bar = SuggestionBar(this).also { it.listener = this; bar = it }
        val touch = TouchKeyboardView(this).also { it.listener = this; touch = it }
        val emoji = EmojiPanel(this).also { it.listener = this; it.visibility = View.GONE; emoji = it }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // A pressed key's pop-up reaches up over the suggestion bar.
            clipChildren = false
            addView(bar)
            addView(touch)
            addView(emoji)
            root = this
        }
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    /**
     * On a phone with number keys, a text box reached with a finger gets the keys on the screen,
     * and one reached with the keys gets only the bar, so the number keys type and the app isn't
     * covered. When the launcher can't tell which was used last, a tap on the box (which asks
     * for the keyboard outright) gets the keys, and a box an app selects by itself gets the bar.
     */
    override fun onShowInputRequested(flags: Int, configChange: Boolean): Boolean {
        if (showingForKeys) {
            showingForKeys = false
            return true
        }
        val asked = flags and InputMethod.SHOW_EXPLICIT != 0
        touchShown = !hasKeypad || !settings.keypadTyping || (host?.lastWasTouch() ?: asked)
        refresh()
        return true
    }

    /** Whether the keys are on the screen, rather than only the bar for typing with the number keys. */
    private fun keysOnScreen() = touchShown || !hasKeypad || !settings.keypadTyping

    /** Shows the keyboard for typing with the number keys: just the suggestion bar. */
    private fun showForKeys() {
        if (!settings.keypadTyping) return
        emojiShown = false
        if (touchShown) {
            touchShown = false
            refresh()
        }
        if (!isInputViewShown) {
            showingForKeys = true
            requestShowSelf(0)
        }
    }

    private fun refresh() {
        val bar = bar ?: return
        val touch = touch ?: return
        val colors = host?.colors(this) ?: KeyboardColors.default(resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
        root?.setBackgroundColor(colors.background)
        bar.colors = colors
        touch.colors = colors
        // Sized to the screen, so a small flip phone keeps most of the screen for the app.
        val density = resources.displayMetrics.density
        val screen = resources.displayMetrics.heightPixels
        bar.barHeight = (screen * 0.06f).roundToInt().coerceIn((30 * density).roundToInt(), (40 * density).roundToInt())
        touch.rowHeight = ((screen * 0.40f - bar.barHeight) / 4).roundToInt().coerceIn((34 * density).roundToInt(), (50 * density).roundToInt())
        val keys = keysOnScreen()
        touch.visibility = if (keys && !emojiShown) View.VISIBLE else View.GONE
        emoji?.let {
            val show = keys && emojiShown
            if (show && it.visibility != View.VISIBLE) it.show(colors, touch.rowHeight, touch.lettersHeight)
            it.visibility = if (show) View.VISIBLE else View.GONE
        }
        touch.show(language, if (numbersOnly && page == Layouts.Page.LETTERS) Layouts.Page.SYMBOLS else page, settings.languages.size > 1)
        touch.shift = shift
        touch.enterAction = enterAction()
        touch.swipeEnabled = !plain && settings.swipe
        touch.vibrate = settings.vibrate
        emoji?.vibrate = settings.vibrate
        touch.roomAbove = bar.barHeight
        showBar()
    }

    private fun showBar() {
        val bar = bar ?: return
        val keys = keysOnScreen()
        val composing = !composer.isEmpty
        // Something just copied is offered before the next words, which come back after it.
        val clip = if (keys && !composing) clipboard.recent() else null
        emailChoices = if (emailBox) emailsFor(emailTyped()) else emptyList()
        touch?.likely = when {
            plain -> emptyMap()
            composing -> if (composer.isSwiped || composer.isSymbols) emptyMap() else composer.nextLetters
            else -> Composer.letterOdds(nextWords, 0)
        }
        bar.show(SuggestionBar.Content(
            choices = when {
                emailBox -> emailChoices
                composing -> composer.choices
                clip != null -> emptyList()
                else -> shownNext()
            },
            picked = if (composing) composer.picked else if (clip == null && !emailBox) nextPicked else -1,
            typed = composer.typedChoice,
            status = if (keys) null else status(),
            hint = if (keys) null else hint(),
            keys = keys,
            voice = voice.isAvailable,
            clip = clip,
            message = if (voice.listening) "Speak now" else voiceMessage,
            rightToLeft = language.rightToLeft,
            emojiOpen = keys && emojiShown,
            search = emojiSearch?.toString(),
            found = emojiSearch?.let { foundEmoji(it.toString()) }.orEmpty(),
        ))
        deletesOnBack = backDeletes()
        backKey.update(window, deletesOnBack)
    }

    /**
     * What the number keys type, as the bar's label shows it: the mode (# changes it) and the
     * letters (* changes them): "T9 · English", "T9 · ENGLISH" with capitals on, "abc · עברית", "123".
     */
    private fun status(): String {
        if (mode == Mode.NUMBERS) return "123"
        val typing = if (mode == Mode.T9) "T9" else if (language.cased) "abc" else language.alphabetLabel
        val letters = if (shift == TouchKeyboardView.Shift.LOCK) language.name.uppercase() else language.name
        return "$typing · $letters"
    }

    /** What the bar says when there's nothing to choose from while typing with the number keys. */
    private fun hint(): String? = if (numbersOnly) null else "# Mode · * Letters · 1 Symbols"

    /**
     * The * key: the next letters. Each language in turn, and in a language with capitals, its
     * capitals as a stop of their own: English, ENGLISH, עברית, and round again.
     */
    private fun nextLetters() {
        finishTap()
        if (language.cased && shift != TouchKeyboardView.Shift.LOCK) {
            setShift(TouchKeyboardView.Shift.LOCK)
            composer.caps = Composer.Caps.ALL
            if (composer.isEmpty) showBar() else showWord()
            return
        }
        val languages = settings.languages
        val next = languages.getOrElse((languages.indexOf(language) + 1) % languages.size.coerceAtLeast(1)) { language }
        if (next == language) {
            // Back from capitals in the only language.
            setShift(TouchKeyboardView.Shift.OFF)
            composer.caps = Composer.Caps.NONE
            if (composer.isEmpty) { updateShift(); showBar() } else showWord()
            return
        }
        finishWord()
        setShift(TouchKeyboardView.Shift.OFF)
        setLanguage(next)
    }

    // endregion

    // region Text box

    override fun onStartInput(info: EditorInfo, restarting: Boolean) {
        super.onStartInput(info, restarting)
        // A view that only wants key presses, not a text box (the launcher's search bar picked
        // with the keypad, terminals): its keys are left to it, as they come.
        typing = info.inputType != InputType.TYPE_NULL
        cursor = info.initialSelEnd
        cancelTap()
        composer.clear()
        nextWords = emptyList()
        lastCorrection = null
        autoSpace = false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        numbersOnly = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME
        phoneBox = cls == InputType.TYPE_CLASS_PHONE
        decimalBox = cls == InputType.TYPE_CLASS_NUMBER && info.inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0
        signedBox = cls == InputType.TYPE_CLASS_NUMBER && info.inputType and InputType.TYPE_NUMBER_FLAG_SIGNED != 0
        password = cls == InputType.TYPE_CLASS_TEXT && variation in PASSWORDS ||
            cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val address = cls == InputType.TYPE_CLASS_TEXT && variation in ADDRESSES
        emailBox = cls == InputType.TYPE_CLASS_TEXT && variation in EMAILS
        plain = password || address || cls == InputType.TYPE_NULL
        learning = !password && info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
        autoCaps = cls == InputType.TYPE_CLASS_TEXT && !plain
        mode = when {
            numbersOnly -> Mode.NUMBERS
            plain -> Mode.ABC
            mode == Mode.NUMBERS || !restarting -> if (settings.predictive) Mode.T9 else Mode.ABC
            else -> mode
        }
        page = Layouts.Page.LETTERS
        shift = TouchKeyboardView.Shift.OFF
        updateShift()
        // Back from allowing the microphone: the app doesn't show the keyboard again on its own,
        // so it comes back as it was, and listening starts (in onStartInputView).
        if (voiceAfterPermission && voice.hasPermission && typing) main.post {
            if (isInputViewShown) return@post
            touchShown = voiceWithKeys
            showingForKeys = true
            requestShowSelf(0)
        }
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!hasKeypad) touchShown = true
        if (composer.isEmpty && typing) offerNext()
        refresh()
        // Back from allowing the microphone: start listening as asked.
        // A moment later: the app may restart the text box as it comes back, which would stop it.
        if (voiceAfterPermission && voice.hasPermission) {
            voiceAfterPermission = false
            main.postDelayed({ if (isInputViewShown && typing && !voice.listening) startVoice() }, 400)
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        main.removeCallbacks(backRepeat)
        endVoice()
        finishTap()
        finishWord()
        emojiShown = false
        emojiSearch = null
        backKey.unregister()
        deletesOnBack = false
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        finishTap()
        finishWord()
        // An address typed in an email box is offered first next time, unless the box asks for
        // nothing to be learned.
        if (emailBox && learning) {
            val ic = currentInputConnection
            val text = (ic?.getTextBeforeCursor(120, 0)?.toString().orEmpty() + ic?.getTextAfterCursor(120, 0)?.toString().orEmpty()).trim()
            if (EMAIL.matches(text)) TypingData.rememberEmail(this, text)
        }
        typing = false
        touchShown = false
        TypingData.saveNow()
        super.onFinishInput()
    }

    /** The cursor moved without the keyboard (a touch in the text): the word being typed is left as it is. */
    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        cursor = newSelEnd
        if (!composer.isEmpty && (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
            cancelTap()
            composer.clear()
            nextWords = emptyList()
            lastCorrection = null
            autoSpace = false
            currentInputConnection?.finishComposingText()
        }
        // The cursor at the end of a word (deleted back to it, or put there): the word is taken
        // up again with its suggestions, as on Gboard.
        if (composer.isEmpty && newSelStart == newSelEnd && (resume || nextWords.isEmpty()) && !voice.listening && tapKey == -1) {
            resume = false
            if (resumeWord(newSelStart)) { showBar(); return }
        }
        resume = false
        if (composer.isEmpty) {
            updateShift()
            // The cursor resting after a word, a delete, a tap in the text: what usually comes
            // next there, so the bar is never empty while there's something to offer.
            if (nextWords.isEmpty() && newSelStart == newSelEnd) offerNext()
        }
        showBar()
    }

    /** Shift turns on by itself at the start of a sentence, as on other keyboards. */
    private fun updateShift() {
        if (shift == TouchKeyboardView.Shift.LOCK) return
        val start = autoCaps && language.cased && composer.isEmpty &&
            (currentInputConnection?.getCursorCapsMode(currentInputEditorInfo?.inputType ?: 0) ?: 0) != 0
        setShift(if (start) TouchKeyboardView.Shift.ONCE else TouchKeyboardView.Shift.OFF)
    }

    private fun setShift(value: TouchKeyboardView.Shift) {
        shift = value
        touch?.shift = value
    }

    private fun enterAction(): Int {
        val options = currentInputEditorInfo?.imeOptions ?: return EditorInfo.IME_ACTION_NONE
        val action = options and EditorInfo.IME_MASK_ACTION
        return if (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 || action == EditorInfo.IME_ACTION_UNSPECIFIED) EditorInfo.IME_ACTION_NONE else action
    }

    // endregion

    // region Words

    /** Starts a word if none is being typed: the word before it and its capitals. */
    private fun startWord() {
        // A mark from the 1 key goes in as it is when a letter comes after it.
        if (composer.isSymbols) finishWord()
        if (!composer.isEmpty) return
        nextWords = emptyList()
        lastCorrection = null
        composer.before = wordsBefore()
        composer.caps = when (shift) {
            TouchKeyboardView.Shift.LOCK -> Composer.Caps.ALL
            TouchKeyboardView.Shift.ONCE -> Composer.Caps.FIRST
            TouchKeyboardView.Shift.OFF -> Composer.Caps.NONE
        }
    }

    /**
     * The words before the cursor, for what usually comes next: up to two, the last one last,
     * with [Ngrams.START] where a sentence starts. Empty after a number or a symbol.
     */
    private fun wordsBefore(text: String = currentInputConnection?.getTextBeforeCursor(64, 0)?.toString().orEmpty()): List<String> {
        val out = ArrayList<String>()
        var end = text.length
        while (out.size < 2) {
            var i = end
            while (i > 0 && (text[i - 1] == ' ' || text[i - 1] in ",;:\"“”()")) i--
            if (i == 0 || text[i - 1] in ".?!\n") { out.add(0, Ngrams.START); break }
            var start = i
            while (start > 0 && (text[start - 1].isLetter() || Letters.isJoiner(text[start - 1]))) start--
            if (start == i) break
            out.add(0, text.substring(start, i))
            end = start
        }
        return out
    }

    /** What's typed of an email address before the cursor, back to a space or comma. */
    private fun emailTyped(): String {
        val text = currentInputConnection?.getTextBeforeCursor(120, 0)?.toString().orEmpty()
        return text.substring(text.indexOfLast { it.isWhitespace() || it == ',' || it == ';' } + 1)
    }

    /** Addresses that start with [typed] (all of them for nothing typed yet), without the one already typed in full. */
    private fun emailsFor(typed: String): List<String> = TypingData.emails(this)
        .filter { it.startsWith(typed, ignoreCase = true) && !it.equals(typed, ignoreCase = true) }
        .take(6)

    /** The next words as the bar shows them and they go in: with a capital where Shift is on. */
    private fun shownNext(): List<String> = when {
        !language.cased || shift == TouchKeyboardView.Shift.OFF -> nextWords
        shift == TouchKeyboardView.Shift.LOCK -> nextWords.map { it.uppercase() }
        else -> nextWords.map { w -> if (w.none { it.isUpperCase() }) w.replaceFirstChar { it.uppercaseChar() } else w }
    }

    /** Offers what usually comes next, after a word is finished or where a sentence starts. */
    private fun offerNext() {
        nextWords = if (plain || numbersOnly) emptyList() else composer.predictor.next(wordsBefore(), 6, personal = learning)
    }

    private fun addToWord(slot: Slot) {
        // A letter after a swiped word starts the next word, with a space, as on Gboard.
        if (composer.isSwiped) {
            val ic = currentInputConnection
            ic?.beginBatchEdit()
            finishWord()
            ic?.commitText(" ", 1)
            startWord()
            composer.add(slot)
            if (shift == TouchKeyboardView.Shift.ONCE) setShift(TouchKeyboardView.Shift.OFF)
            showWord()
            ic?.endBatchEdit()
            return
        }
        startWord()
        composer.add(slot)
        // Shift once is for one letter.
        if (shift == TouchKeyboardView.Shift.ONCE) setShift(TouchKeyboardView.Shift.OFF)
        showWord()
    }

    private fun showWord() {
        val ic = currentInputConnection ?: return
        if (composer.isEmpty) ic.setComposingText("", 1) else ic.setComposingText(composer.text(), 1)
        autoSpace = false
        showBar()
    }

    /** When Space last put in a space, for two in a row. */
    private var lastSpace = 0L

    /** Puts the word being typed in the text box and learns it. Returns it, or null if there was none. */
    private fun finishWord(): String? {
        if (composer.isEmpty) return null
        val (word, learnAs) = composer.finish()
        val literal = composer.literal
        val corrected = !composer.usesKeys && !composer.isSwiped && word != literal && learnAs.isNotEmpty()
        currentInputConnection?.commitText(word, 1)
        // An emoji chosen in place of a word isn't learned. A word that's not in the word list
        // is learned as one of their own only when it's surely meant: picked as typed, or typed
        // three times with nothing to fix it to. A likely typo left in isn't learned at all.
        val p = composer.predictor
        if (learning && learnAs.isNotEmpty()) {
            val inList = p.isWord(learnAs)
            val typo = !inList && word == literal && composer.hasFix && !composer.typedPicked
            if (!typo) {
                val sure = !inList && (composer.typedPicked || !composer.hasFix && p.user.count(learnAs) >= 2)
                p.learn(learnAs, composer.previous, sure)
                TypingData.changed()
            }
        }
        composer.clear()
        lastWord = word
        lastCorrection = if (corrected) word to literal else null
        showBar()
        return word
    }

    /** A space: finishes the word, and offers what usually comes next. */
    private fun space() {
        finishTap()
        val ic = currentInputConnection
        // Two spaces after a word: a period and a space, as on other keyboards. Not on the
        // number keys, where 0 is space and is pressed twice for other things.
        val now = android.os.SystemClock.uptimeMillis()
        if (composer.isEmpty && keysOnScreen() && !plain && (autoSpace || now - lastSpace < DOUBLE_SPACE_MS)) {
            val before = ic?.getTextBeforeCursor(2, 0)?.toString().orEmpty()
            if (before.length == 2 && before[1] == ' ' && (before[0].isLetterOrDigit() || before[0] in ")\"'”’")) {
                ic?.deleteSurroundingText(1, 0)
                ic?.commitText(". ", 1)
                lastSpace = 0
                autoSpace = false
                offerNext()
                updateShift()
                showBar()
                return
            }
        }
        val word = finishWord()
        ic?.commitText(" ", 1)
        lastSpace = now
        autoSpace = false
        offerNext()
        updateShift()
        showBar()
    }

    /** Types [text] after finishing the word; punctuation goes before a space put in by choosing a word. */
    private fun typeText(text: String) {
        val ic = currentInputConnection ?: return
        finishTap()
        finishWord()
        if (autoSpace && text.length == 1 && text[0] in ".,?!:;)") {
            ic.deleteSurroundingText(1, 0)
        }
        ic.commitText(text, 1)
        autoSpace = false
        lastCorrection = null
        nextWords = emptyList()
        updateShift()
        showBar()
    }

    private fun delete() {
        val ic = currentInputConnection ?: return
        if (tapKey != -1 && tapComposing) {
            cancelTap()
            ic.setComposingText("", 1)
            ic.finishComposingText()
            return
        }
        cancelTap()
        if (!composer.isEmpty) {
            composer.removeLast()
            showWord()
            if (composer.isEmpty) {
                ic.finishComposingText()
                updateShift()
            }
            return
        }
        // Right after a word was corrected on Space: back to what was typed, which is then
        // surely meant, so it's not corrected again.
        lastCorrection?.let { (word, literal) ->
            lastCorrection = null
            if (ic.getTextBeforeCursor(word.length + 1, 0)?.toString() == "$word ") {
                ic.deleteSurroundingText(word.length + 1, 0)
                val previous = wordsBefore().lastOrNull()?.takeIf { it != Ngrams.START }
                ic.commitText(literal, 1)
                if (learning) {
                    composer.predictor.learn(literal, previous, sure = true)
                    TypingData.changed()
                }
                return
            }
        }
        nextWords = emptyList()
        autoSpace = false
        val selected = ic.getSelectedText(0)
        if (selected.isNullOrEmpty()) {
            // A whole character at once: an emoji can be several (❤️ is two, ❤️‍🔥 five).
            val before = ic.getTextBeforeCursor(16, 0)?.toString().orEmpty()
            val n = if (before.isEmpty()) 1 else {
                val chars = java.text.BreakIterator.getCharacterInstance().apply { setText(before) }
                before.length - chars.preceding(before.length).coerceAtLeast(0)
            }
            ic.deleteSurroundingText(n.coerceAtLeast(1), 0)
            // Deleted back to the end of a word: it's taken up again, with its suggestions, once
            // the text box says where the cursor is.
            resume = true
        } else {
            ic.commitText("", 1)
        }
        updateShift()
        showBar()
    }

    /** A character was just deleted: the word it leaves the cursor at is taken up again. */
    private var resume = false

    /**
     * Takes up the word just before the cursor at [at] again, as if it were being typed, so the
     * bar offers its suggestions and fixes, as on Gboard. Not inside a word, or in a plain box.
     */
    private fun resumeWord(at: Int): Boolean {
        if (plain || !composer.isEmpty || at < 0) return false
        val ic = currentInputConnection ?: return false
        val after = ic.getTextAfterCursor(1, 0)?.toString().orEmpty()
        if (after.isNotEmpty() && (after[0].isLetter() || Letters.isJoiner(after[0]))) return false
        val text = ic.getTextBeforeCursor(64, 0)?.toString().orEmpty()
        var start = text.length
        while (start > 0 && (text[start - 1].isLetter() || Letters.isJoiner(text[start - 1]))) start--
        val word = text.substring(start)
        if (word.isEmpty() || word.length > 32 || !word[0].isLetter() || at < word.length) return false
        composer.before = wordsBefore(text.substring(0, start))
        composer.resume(word)
        // Taken out and put back as the word being typed, the way every letter typed goes in:
        // marking the text that's there as the word isn't kept by every app.
        ic.beginBatchEdit()
        ic.deleteSurroundingText(word.length, 0)
        ic.setComposingText(composer.text(), 1)
        ic.endBatchEdit()
        return true
    }

    private fun enter() {
        val ic = currentInputConnection ?: return
        finishTap()
        finishWord()
        nextWords = emptyList()
        val action = enterAction()
        if (action != EditorInfo.IME_ACTION_NONE) ic.performEditorAction(action)
        else { sendKeyChar('\n'); offerNext() }
        updateShift()
        showBar()
    }

    private fun nextLanguage() {
        val languages = settings.languages
        if (languages.size < 2) return
        finishTap()
        finishWord()
        setLanguage(languages[(languages.indexOf(language) + 1) % languages.size])
    }

    private fun setLanguage(next: Language) {
        language = next
        settings.language = next
        composer.predictor = TypingData.predictor(this, next)
        nextWords = emptyList()
        updateShift()
        refresh()
    }

    // endregion

    // region Number keys

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val ic = currentInputConnection
        if (ic == null || !typing) return super.onKeyDown(keyCode, event)
        if (isTypingKey(keyCode) || keyCode == KeyEvent.KEYCODE_DEL || keyCode == KeyEvent.KEYCODE_BACK) endVoice()
        if (isTypingKey(keyCode)) {
            if (!hasKeypad && event.device?.isVirtual == false) hasKeypad = true
            if (event.repeatCount == 0) {
                event.startTracking()
                tracked += keyCode
                held -= keyCode
            }
            return true
        }
        when (keyCode) {
            // On a phone with number keys, the Back key deletes while there's something to delete,
            // as on keypad phones, with the keys on the screen too. Held, it keeps deleting; it
            // stops when there's nothing left, and the next press goes back. Only on phones with
            // number keys (see backDeletes): touch phones keep Back closing the keyboard. A keypad
            // phone's Back key can't be told from Back on the screen: the M5's comes with no
            // device and FLAG_VIRTUAL_HARD_KEY, as the navigation bar's does.
            KeyEvent.KEYCODE_BACK -> {
                if (event.repeatCount == 0) {
                    if (!backDeletes()) return super.onKeyDown(keyCode, event)
                    used += keyCode
                    delete()
                    // Timed here: the M5's Back doesn't repeat while it's held.
                    main.removeCallbacks(backRepeat)
                    main.postDelayed(backRepeat, BackKey.HOLD_MS)
                }
                if (keyCode in used) return true
            }
            KeyEvent.KEYCODE_DEL -> {
                if (composer.isEmpty && tapKey == -1 && lastCorrection == null && ic.getTextBeforeCursor(1, 0).isNullOrEmpty() && ic.getSelectedText(0).isNullOrEmpty()) {
                    // Nothing to delete: the key does what it does in the app (often going back).
                    return super.onKeyDown(keyCode, event)
                }
                showForKeys()
                delete()
                used += keyCode
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (!composer.isEmpty && composer.choices.size > 1) {
                val forward = (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) != language.rightToLeft
                composer.step(if (forward) 1 else -1)
                showWord()
                used += keyCode
                return true
            } else if (composer.isEmpty && tapKey == -1 && nextWords.isNotEmpty() && !emailBox && clipboard.recent() == null) {
                // The next words: Right into them and on, Left back, and from the first out of
                // them, so Left still moves the cursor when none is picked.
                val forward = (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) != language.rightToLeft
                val moved = when {
                    forward -> { nextPicked = minOf(nextPicked + 1, nextWords.lastIndex); true }
                    nextPicked >= 0 -> { nextPicked--; true }
                    else -> false
                }
                if (moved) {
                    showBar()
                    used += keyCode
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (composer.isEmpty && tapKey == -1 && nextPicked >= 0 && nextPicked < nextWords.size) {
                onChoice(nextPicked)
                used += keyCode
                return true
            } else if (!composer.isEmpty || tapKey != -1) {
                finishTap()
                val isWord = !composer.isEmpty && !composer.isSymbols
                val word = finishWord()
                // A word chosen with OK gets its space, as one chosen from the bar does.
                if (isWord && word != null) {
                    currentInputConnection?.commitText(" ", 1)
                    autoSpace = true
                    offerNext()
                    showBar()
                }
                updateShift()
                used += keyCode
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                finishTap()
                finishWord()
                nextPicked = -1
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode !in tracked) return super.onKeyLongPress(keyCode, event)
        held += keyCode
        // The app's shortcut for holding the key comes first; without one, the keyboard's own.
        // Not in a password or number box, where a held number is always meant as the number.
        if (!numbersOnly && !password && host?.onKeyHeld(this, keyCode, currentInputEditorInfo?.packageName) == true) return true
        when (keyCode) {
            // Held, a key types what's on it, as the numbers do: * and # are free for shortcuts.
            KeyEvent.KEYCODE_POUND -> { showForKeys(); typeText("#") }
            KeyEvent.KEYCODE_STAR -> { showForKeys(); typeText("*") }
            // A phone number's + is 0 held, as on every phone.
            KeyEvent.KEYCODE_0 -> { showForKeys(); typeText(if (phoneBox) "+" else "0") }
            else -> {
                showForKeys()
                typeText(('0' + (keyCode - KeyEvent.KEYCODE_0)).toString())
            }
        }
        return true
    }

    /** Back held while it deletes: another letter every [BackKey.REPEAT_MS] until it's let go. */
    private val backRepeat: Runnable = object : Runnable {
        override fun run() {
            if (KeyEvent.KEYCODE_BACK !in used || !backDeletes()) return
            delete()
            main.postDelayed(this, BackKey.REPEAT_MS)
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) main.removeCallbacks(backRepeat)
        if (used.remove(keyCode)) return true
        if (!tracked.remove(keyCode)) return super.onKeyUp(keyCode, event)
        if (held.remove(keyCode)) return true
        if (event.isCanceled) return true
        press(keyCode)
        return true
    }

    /**
     * Back pressed, as Feather's key service saw it: deletes if there's something to delete.
     * Phones like the M5 keep Back themselves and only pass it on once it's let go (held, it opens
     * Recent apps), so the service takes it first and times the hold.
     */
    fun deleteForBack(): Boolean {
        if (!backDeletes()) return false
        endVoice()
        delete()
        return true
    }

    /** Whether Back deletes: on a phone with number keys, with something to delete. */
    private fun backDeletes(): Boolean {
        if (!isInputViewShown || !hasKeypad) return false
        val ic = currentInputConnection ?: return false
        return !composer.isEmpty || tapKey != -1 || !ic.getTextBeforeCursor(1, 0).isNullOrEmpty() || !ic.getSelectedText(0).isNullOrEmpty()
    }

    private fun isTypingKey(keyCode: Int) =
        keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 || keyCode == KeyEvent.KEYCODE_STAR || keyCode == KeyEvent.KEYCODE_POUND

    /** A number, * or # pressed and let go (not held). */
    private fun press(keyCode: Int) {
        // Typing on the screen only: the number keys type what's on them.
        if (!settings.keypadTyping) {
            typeText(when (keyCode) {
                KeyEvent.KEYCODE_STAR -> "*"
                KeyEvent.KEYCODE_POUND -> "#"
                else -> (keyCode - KeyEvent.KEYCODE_0).toString()
            })
            return
        }
        showForKeys()
        if (keyCode != KeyEvent.KEYCODE_STAR) lastCorrection = null
        val digit = keyCode - KeyEvent.KEYCODE_0
        if (mode == Mode.NUMBERS) {
            when (keyCode) {
                // In a box for an amount, * is the decimal point and # the minus sign.
                KeyEvent.KEYCODE_POUND -> if (numbersOnly) typeText(if (signedBox) "-" else "#") else nextMode()
                KeyEvent.KEYCODE_STAR -> typeText(if (decimalBox) "." else "*")
                else -> typeText(digit.toString())
            }
            return
        }
        when (keyCode) {
            KeyEvent.KEYCODE_POUND -> nextMode()
            KeyEvent.KEYCODE_STAR -> nextLetters()
            KeyEvent.KEYCODE_0 -> space()
            KeyEvent.KEYCODE_1 -> if (plain) tap(1, PUNCTUATION, composing = true) else symbolKey()
            else -> when {
                mode == Mode.T9 && !plain -> {
                    finishTap()
                    addToWord(Slot.key(language, digit))
                }
                else -> tap(digit, String(language.letters(digit)) + digit, composing = plain)
            }
        }
    }

    /**
     * The 1 key: everything that isn't a letter. The first press puts in a full stop and shows
     * the rest in the bar: punctuation, then other symbols, then emoji. Pressing 1 again, or Right,
     * goes to the next, as on Nokia phones; the next letter, 0 or OK puts it in.
     */
    private fun symbolKey() {
        finishTap()
        if (composer.isSymbols) {
            composer.step(1)
            showWord()
            return
        }
        // One edit, so the app's report of the word going in doesn't clear the mark.
        val ic = currentInputConnection
        ic?.beginBatchEdit()
        finishWord()
        // After a word chosen from the bar, the mark goes before the space it got.
        if (autoSpace) ic?.deleteSurroundingText(1, 0)
        nextWords = emptyList()
        composer.symbols(symbolMarks())
        showWord()
        ic?.endBatchEdit()
    }

    /** What the 1 key goes through: punctuation, symbols, then recent and common emoji. */
    private fun symbolMarks(): List<String> {
        val emoji = (RecentEmoji.list(this) + Emojis.categories.take(2).flatMap { it.emoji }).distinct().filter(glyphs::hasGlyph)
        return SYMBOLS.map { it.toString() } + emoji
    }

    private val glyphs = android.graphics.Paint()

    private fun nextMode() {
        finishTap()
        finishWord()
        mode = when (mode) {
            Mode.T9 -> Mode.ABC
            Mode.ABC -> Mode.NUMBERS
            Mode.NUMBERS -> if (plain) Mode.ABC else Mode.T9
        }
        if (mode != Mode.NUMBERS && !plain) settings.predictive = mode == Mode.T9
        showBar()
    }

    /**
     * A key pressed again to go through [chars], as in abc. With [composing], the character
     * goes in the text box on its own (punctuation, passwords); otherwise it's a letter of the word.
     */
    private fun tap(digit: Int, chars: String, composing: Boolean) {
        val again = tapKey == digit
        main.removeCallbacks(tapDone)
        if (again) {
            tapIndex = (tapIndex + 1) % tapChars.length
            if (!tapComposing) composer.removeLast()
        } else {
            finishTap()
            if (composing) finishWord()
            tapKey = digit
            tapIndex = 0
            tapChars = chars
            tapComposing = composing
        }
        var c = tapChars[tapIndex]
        if (language.cased && shift != TouchKeyboardView.Shift.OFF) c = c.uppercaseChar()
        if (tapComposing) {
            currentInputConnection?.setComposingText(c.toString(), 1)
        } else {
            startWord()
            composer.add(Slot.letter(c))
            showWord()
        }
        main.postDelayed(tapDone, TAP_TIMEOUT)
    }

    /** The character being chosen with repeated presses is settled. */
    private fun finishTap() {
        if (tapKey == -1) return
        main.removeCallbacks(tapDone)
        tapKey = -1
        if (tapComposing) {
            val ic = currentInputConnection
            ic?.finishComposingText()
            if (autoSpace) autoSpace = false
            updateShift()
        } else if (shift == TouchKeyboardView.Shift.ONCE) {
            setShift(TouchKeyboardView.Shift.OFF)
        }
        showBar()
    }

    private fun cancelTap() {
        main.removeCallbacks(tapDone)
        tapKey = -1
    }

    // endregion

    // region Touch

    override fun onLetter(c: Char, near: List<Pair<Char, Int>>) {
        if (typeInSearch(c.toString())) return
        endVoice()
        cancelTapIfComposing()
        if (plain) {
            currentInputConnection?.commitText(c.toString(), 1)
            if (shift == TouchKeyboardView.Shift.ONCE) setShift(TouchKeyboardView.Shift.OFF)
            if (emailBox) showBar()
            return
        }
        addToWord(Slot.touch(c, near))
    }

    private fun cancelTapIfComposing() {
        if (tapKey != -1) finishTap()
    }

    override fun onText(text: String) {
        if (typeInSearch(text)) return
        endVoice()
        cancelTapIfComposing()
        typeText(text)
    }

    override fun onKey(kind: Key.Kind) {
        if (typeInSearch(null, kind)) return
        endVoice()
        cancelTapIfComposing()
        when (kind) {
            Key.Kind.SHIFT -> setShift(when (shift) {
                TouchKeyboardView.Shift.OFF -> TouchKeyboardView.Shift.ONCE
                TouchKeyboardView.Shift.ONCE -> TouchKeyboardView.Shift.LOCK
                TouchKeyboardView.Shift.LOCK -> TouchKeyboardView.Shift.OFF
            })
            Key.Kind.DELETE -> delete()
            Key.Kind.SYMBOLS -> { page = Layouts.Page.SYMBOLS; refresh() }
            Key.Kind.MORE_SYMBOLS -> { page = Layouts.Page.MORE_SYMBOLS; refresh() }
            Key.Kind.LETTERS -> { page = Layouts.Page.LETTERS; refresh() }
            Key.Kind.LANGUAGE -> nextLanguage()
            Key.Kind.SPACE -> space()
            Key.Kind.ENTER -> enter()
            else -> Unit
        }
    }

    /**
     * A swiped word: the word before it is finished, a space goes in between, and the swipe's
     * words are offered with the best one in the box, as on Gboard.
     */
    override fun onSwipe(x: FloatArray, y: FloatArray, keys: KeyPositions) {
        if (emojiSearch != null) return
        endVoice()
        cancelTapIfComposing()
        if (plain) return
        val ic = currentInputConnection ?: return
        // One edit, so the text box reports the cursor once, after the new word is in.
        ic.beginBatchEdit()
        finishWord()
        val before = ic.getTextBeforeCursor(1, 0)?.toString().orEmpty()
        if (before.isNotEmpty() && !before.last().isWhitespace() && before.last() !in "([{\"“'‘/@#-") ic.commitText(" ", 1)
        startWord()
        val words = composer.predictor.glide(x, y, keys, composer.before)
        if (words.isNotEmpty()) {
            composer.swipe(words)
            if (shift == TouchKeyboardView.Shift.ONCE) setShift(TouchKeyboardView.Shift.OFF)
            lastCorrection = null
            showWord()
        }
        ic.endBatchEdit()
    }

    /** The space bar slid: the word being typed goes in, and the cursor moves as the finger does. */
    override fun onMoveCursor(by: Int) {
        endVoice()
        finishTap()
        finishWord()
        nextWords = emptyList()
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(MAX_CURSOR_STEP, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(MAX_CURSOR_STEP, 0)?.toString().orEmpty()
        // Steps in the text, back (-) or forward (+). The finger moves on the screen: in Hebrew
        // the next letter is to the left, so a step left goes forward.
        var move = 0
        repeat(kotlin.math.abs(by)) {
            val nextChar = after.getOrNull(move)
            val prevChar = before.getOrNull(before.length + move - 1)
            move += if (by < 0) {
                if (nextChar != null && isRightToLeft(nextChar)) 1 else if (prevChar != null) -1 else 0
            } else {
                if (prevChar != null && isRightToLeft(prevChar)) -1 else if (nextChar != null) 1 else 0
            }
        }
        if (move != 0 && cursor >= 0) {
            val at = (cursor + move).coerceIn(cursor - before.length, cursor + after.length)
            ic.setSelection(at, at)
        }
        showBar()
    }

    private fun isRightToLeft(c: Char) = Character.getDirectionality(c).let {
        it == Character.DIRECTIONALITY_RIGHT_TO_LEFT || it == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
    }

    override fun onLanguageHeld() {
        getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }

    /** A word on the bar held: if it's something learned (one of their words, or what they write next), it's forgotten. */
    override fun onChoiceHeld(index: Int) {
        if (emailBox || emojiSearch != null) return
        val word = (if (composer.isEmpty) nextWords.getOrNull(index) else composer.choices.getOrNull(index)) ?: return
        val p = composer.predictor
        if (p.isKnown(word) && p.user.count(word) == 0) return
        p.forget(word)
        TypingData.changed()
        if (composer.isEmpty) offerNext() else composer.refresh()
        voiceMessage = "Won't suggest “$word”"
        main.removeCallbacks(clearVoiceMessage)
        main.postDelayed(clearVoiceMessage, 2_000)
        showBar()
    }

    override fun onChoice(index: Int) {
        val ic = currentInputConnection ?: return
        if (emailBox) {
            val email = emailChoices.getOrNull(index) ?: return
            ic.beginBatchEdit()
            ic.deleteSurroundingText(emailTyped().length, 0)
            ic.commitText(email, 1)
            ic.endBatchEdit()
            showBar()
            return
        }
        emojiSearch?.let { query ->
            val emoji = foundEmoji(query.toString()).getOrNull(index) ?: return
            RecentEmoji.remember(this, emoji)
            ic.commitText(emoji, 1)
            return
        }
        endVoice()
        if (!composer.isEmpty) {
            composer.pick(index)
            finishWord()
            lastCorrection = null
        } else {
            val learnAs = nextWords.getOrNull(index) ?: return
            val word = shownNext().getOrNull(index) ?: learnAs
            val previous = wordsBefore().lastOrNull()?.takeIf { it != Ngrams.START }
            // Right after a word or a mark with no space yet: the space goes in first.
            val before = ic.getTextBeforeCursor(1, 0)?.toString().orEmpty()
            if (before.isNotEmpty() && !before.last().isWhitespace() && before.last() !in "([{\"“'‘/@#-") ic.commitText(" ", 1)
            ic.commitText(word, 1)
            if (learning) {
                composer.predictor.learn(learnAs, previous)
                TypingData.changed()
            }
            lastWord = word
        }
        // A word chosen from the bar gets its space, as on other keyboards.
        ic.commitText(" ", 1)
        autoSpace = true
        offerNext()
        updateShift()
        showBar()
    }

    override fun onStatus() {
        touchShown = true
        refresh()
    }

    override fun onTool(tool: SuggestionBar.Tool) {
        when (tool) {
            SuggestionBar.Tool.EMOJI -> {
                emojiShown = !emojiShown
                refresh()
            }
            SuggestionBar.Tool.VOICE -> startVoice()
            SuggestionBar.Tool.SETTINGS -> {
                finishTap()
                finishWord()
                host?.openSettings(this)
            }
            // Searching emoji: the letters come back to type with, and the emoji panel goes.
            SuggestionBar.Tool.SEARCH -> {
                finishWord()
                emojiSearch = StringBuilder()
                emojiShown = false
                page = Layouts.Page.LETTERS
                refresh()
            }
            SuggestionBar.Tool.BACK -> {
                emojiSearch = null
                emojiShown = true
                refresh()
            }
        }
    }

    /** Emoji for a search: recently used ones before anything's typed. */
    private fun foundEmoji(query: String): List<String> =
        if (query.isBlank()) RecentEmoji.list(this) else composer.predictor.emoji?.search(query).orEmpty()

    /** While searching emoji, what's typed goes in the search. Returns true if it did. */
    private fun typeInSearch(text: String?, kind: Key.Kind? = null): Boolean {
        val query = emojiSearch ?: return false
        when {
            text != null -> query.append(text)
            kind == Key.Kind.DELETE -> if (query.isNotEmpty()) query.setLength(query.length - 1)
            kind == Key.Kind.SPACE -> query.append(' ')
            kind == Key.Kind.ENTER -> return true.also { onTool(SuggestionBar.Tool.BACK) }
            else -> return false
        }
        if (shift == TouchKeyboardView.Shift.ONCE) setShift(TouchKeyboardView.Shift.OFF)
        showBar()
        return true
    }

    /** The copied text in the bar was touched: it goes in, as if pasted. */
    override fun onClip() {
        val text = clipboard.take() ?: return
        endVoice()
        finishTap()
        finishWord()
        currentInputConnection?.commitText(text, 1)
        nextWords = emptyList()
        updateShift()
        showBar()
    }

    // endregion

    // region Emoji

    override fun onEmoji(emoji: String) {
        endVoice()
        finishTap()
        finishWord()
        currentInputConnection?.commitText(emoji, 1)
        autoSpace = false
        lastCorrection = null
        nextWords = emptyList()
        showBar()
    }

    override fun onDelete() = delete()

    override fun onLetters() {
        emojiShown = false
        refresh()
    }

    // endregion

    // region Voice typing

    private fun startVoice() {
        finishTap()
        finishWord()
        main.removeCallbacks(clearVoiceMessage)
        voiceMessage = null
        if (!voice.isAvailable) return showVoiceMessage(VoiceTyping.UNAVAILABLE)
        if (!voice.hasPermission) {
            // Asked in a screen of its own; listening starts when the keyboard is back.
            voiceAfterPermission = true
            voiceWithKeys = keysOnScreen()
            startActivity(Intent(this, VoicePermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        nextWords = emptyList()
        val before = currentInputConnection?.getTextBeforeCursor(1, 0)?.toString().orEmpty()
        voicePrefix = if (before.isNotEmpty() && !before.last().isWhitespace()) " " else ""
        voice.start(when (language.code) { "he" -> "he-IL"; "en" -> "en-US"; else -> language.code }, language.englishName)
        showBar()
    }

    override fun onHeard(text: String, final: Boolean) {
        val ic = currentInputConnection ?: return
        if (text.isBlank()) {
            if (final) ic.finishComposingText()
            return
        }
        var heard = text
        // The start of a sentence gets its capital, as typed words do.
        if (shift == TouchKeyboardView.Shift.ONCE && language.cased) heard = heard.replaceFirstChar { it.uppercaseChar() }
        ic.setComposingText(voicePrefix + heard, 1)
        if (final) {
            ic.finishComposingText()
            updateShift()
        }
    }

    override fun onVoiceStopped(error: String?) {
        if (error != null) showVoiceMessage(error) else showBar()
    }

    private fun showVoiceMessage(message: String) {
        voiceMessage = message
        showBar()
        main.removeCallbacks(clearVoiceMessage)
        main.postDelayed(clearVoiceMessage, 2500)
    }

    /** Touching the bar while listening stops it; what was said so far is kept. */
    override fun onMessage() {
        if (voice.listening) voice.finishSpeaking()
        else clearVoiceMessage.run()
    }

    /** Typing while listening: keeps what was heard so far and stops. */
    private fun endVoice() {
        if (voiceMessage != null) { main.removeCallbacks(clearVoiceMessage); voiceMessage = null }
        if (!voice.listening) return
        voice.stop()
        currentInputConnection?.finishComposingText()
        showBar()
    }

    // endregion

    companion object {
        /** Two spaces this close together make a period. */
        private const val DOUBLE_SPACE_MS = 1_500L
        private val EMAIL = Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")
        /** Set by the app when it starts. */
        @Volatile var host: KeyboardHost? = null

        /** Voice typing was asked for, waiting on the microphone permission. */
        @Volatile var voiceAfterPermission = false
        /** Whether the keys were on the screen when the microphone was asked for, to show them again. */
        @Volatile var voiceWithKeys = false

        /** Whether Feather's keyboard is typing in a text box right now. */
        @Volatile var typing = false
            private set

        /** The keyboard while it's running, for Feather's key service. */
        @Volatile var running: FeatherKeyboard? = null
            private set

        /** Whether the Back key deletes right now: there's something to delete (see [backDeletes]). */
        @Volatile var deletesOnBack = false
            private set

        private const val TAP_TIMEOUT = 900L
        /** The most the cursor moves in one slide event. */
        private const val MAX_CURSOR_STEP = 64
        private const val PUNCTUATION = ".,?!'\"-()@/:;1"
        /** The 1 key's marks before the emoji: punctuation first, as on Nokia phones, then symbols. */
        private const val SYMBOLS = ".,?!'\"-()@/:;&*#%+=_<>[]{}\\|^~$€£₪§"
        private val PASSWORDS = setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )
        private val EMAILS = setOf(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        private val ADDRESSES = setOf(
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI,
        )
    }
}
