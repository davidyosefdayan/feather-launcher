package app.featherlauncher.keyboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.featherlauncher.typing.Blocklist
import app.featherlauncher.typing.Dictionary
import app.featherlauncher.typing.EmojiNames
import app.featherlauncher.typing.Language
import app.featherlauncher.typing.Predictor
import app.featherlauncher.typing.UserWords
import java.io.File
import java.io.FileInputStream
import java.nio.channels.FileChannel
import java.util.concurrent.Executors

/**
 * The keyboard's words for each language: the packed word list from the app, read in place, and
 * what's been learned from the person's typing, saved in the app's files. Shared by the keyboard
 * and the settings page.
 */
object TypingData {
    private val predictors = HashMap<String, Predictor>()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val save = Runnable { saveNow() }
    private lateinit var dir: File

    /** The predictor for [language], loading its words the first time. */
    @Synchronized
    fun predictor(context: Context, language: Language): Predictor = predictors.getOrPut(language.code) {
        dir = File(context.applicationContext.filesDir, "keyboard").apply { mkdirs() }
        val dictionary = runCatching {
            // Stored uncompressed in the app, so it's mapped straight from the app's file.
            context.assets.openFd("dict/${language.code}.dict").use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { channel ->
                    Dictionary(channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length))
                }
            }
        }.getOrNull()
        val file = File(dir, "${language.code}.txt")
        val user = runCatching { UserWords.read(file.readText()) }.getOrElse { UserWords() }
        withNames(Predictor(language, dictionary, user, blocklist(context))).apply { emoji = emojiNames(context, language) }
    }

    /** Emoji names for [language], to search and suggest by. Yiddish uses the Hebrew names. */
    fun emojiNames(context: Context, language: Language): EmojiNames? = runCatching {
        val code = if (language.code == "yi") "he" else language.code
        EmojiNames(context.assets.open("emoji/$code.tsv").bufferedReader().use { it.readText() }, blocklist(context))
    }.getOrNull()

    private var blocked: Blocklist? = null

    /** Words never suggested or learned, from the app's word lists. */
    private fun blocklist(context: Context): Blocklist = blocked ?: runCatching {
        Blocklist(context.assets.open("dict/blocked.hashes").bufferedReader().use { it.readText() })
    }.getOrDefault(Blocklist.EMPTY).also { blocked = it }

    /** Something learned or changed: saved a few seconds later, with whatever else changes meanwhile. */
    fun changed() {
        main.removeCallbacks(save)
        main.postDelayed(save, 5_000)
    }

    /** Saves what changed now, as when the keyboard closes. */
    @Synchronized
    fun saveNow() {
        main.removeCallbacks(save)
        for ((code, predictor) in predictors) {
            if (!predictor.user.changed) continue
            val text = predictor.user.write()
            val file = File(dir, "$code.txt")
            io.execute {
                // Written beside it first, so a crash halfway never loses what was there. A full
                // phone can't take it: then it's tried again with the next change.
                val temp = File(dir, "$code.txt.new")
                val saved = runCatching { temp.writeText(text) }.isSuccess && temp.renameTo(file)
                if (!saved) main.post { predictor.user.notSaved() }
            }
        }
    }

    /** Names (contacts) to suggest, for every language, loaded off the main thread. */
    fun loadNames(context: Context) {
        val app = context.applicationContext
        io.execute {
            val names = FeatherKeyboard.host?.names(app).orEmpty()
                .flatMap { it.split(' ', '-', ',', '.', '(', ')') }
                .filter { it.length >= 2 && it.all { c -> c.isLetter() || c == '\'' } }
                .distinct()
            synchronized(this) { for (p in predictors.values) p.names = names }
            lastNames = names
        }
    }

    @Volatile private var lastNames: List<String> = emptyList()

    /** Gives a newly loaded predictor the names already loaded. */
    internal fun withNames(predictor: Predictor) = predictor.apply { if (names.isEmpty()) names = lastNames }
}
