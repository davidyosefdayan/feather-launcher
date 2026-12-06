package app.featherlauncher.keyboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.featherlauncher.typing.Blocklist
import app.featherlauncher.typing.Dictionary
import app.featherlauncher.typing.EmojiNames
import app.featherlauncher.typing.Language
import app.featherlauncher.typing.Ngrams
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
        val ngrams = runCatching {
            context.assets.openFd("dict/${language.code}.ngrams").use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { channel ->
                    Ngrams(channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length))
                }
            }
        }.getOrNull()
        withNames(Predictor(language, dictionary, user, blocklist(context))).apply {
            emoji = emojiNames(context, language)
            this.ngrams = ngrams
        }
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

    /**
     * Names to suggest, for every language, loaded off the main thread: contacts' names (and
     * after a first name, the rest of it), app names that aren't words already, and email
     * addresses for email boxes.
     */
    fun loadNames(context: Context) {
        val app = context.applicationContext
        io.execute {
            val host = FeatherKeyboard.host
            val people = runCatching { host?.names(app) }.getOrNull().orEmpty()
            val apps = runCatching { host?.apps(app) }.getOrNull().orEmpty()
            val follows = HashMap<String, LinkedHashSet<String>>()
            for (full in people) {
                val w = nameWords(full)
                for (i in 1 until w.size) follows.getOrPut(Ngrams.key(w[i - 1])) { LinkedHashSet() } += w[i]
            }
            val names = Names(
                people = people.flatMap(::nameWords).distinct(),
                apps = apps.flatMap(::nameWords).distinct(),
                follows = follows.mapValues { it.value.take(4) },
            )
            contactEmails = runCatching { host?.emails(app) }.getOrNull().orEmpty()
            lastEmails = emails(app)
            synchronized(this) { for (p in predictors.values) { give(p, names); p.emails = lastEmails } }
            lastNames = names
        }
    }

    private class Names(val people: List<String>, val apps: List<String>, val follows: Map<String, List<String>>)

    private fun nameWords(name: String) = name.split(' ', '-', ',', '.', '(', ')', '&', '/', ':', '+')
        .filter { it.length >= 2 && it.all { c -> c.isLetter() || c == '\'' } }

    /** Gives [p] the names: an app's name that's a word anyway ("Camera") stays a word. */
    private fun give(p: Predictor, names: Names) {
        p.names = (names.people + names.apps.filter { !p.isKnown(it.lowercase()) }).distinct()
        p.nameFollows = names.follows
    }

    @Volatile private var lastNames: Names? = null
    @Volatile private var contactEmails: List<String> = emptyList()

    /** Gives a newly loaded predictor the names already loaded. */
    internal fun withNames(predictor: Predictor) = predictor.apply {
        lastNames?.let { if (names.isEmpty()) give(this, it) }
        if (emails.isEmpty()) emails = lastEmails
    }

    @Volatile private var lastEmails: List<String> = emptyList()

    /** Email addresses to offer in an email box: the person's own (typed in email boxes before) first, then their contacts'. */
    fun emails(context: Context): List<String> = (ownEmails(context) + contactEmails).distinctBy { it.lowercase() }

    private fun ownEmails(context: Context): List<String> =
        context.getSharedPreferences("keyboard", Context.MODE_PRIVATE).getString("emails", null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    /** [email] was typed in an email box: offered first next time. */
    fun rememberEmail(context: Context, email: String) {
        val list = (listOf(email) + ownEmails(context).filter { !it.equals(email, ignoreCase = true) }).take(MAX_EMAILS)
        context.getSharedPreferences("keyboard", Context.MODE_PRIVATE).edit().putString("emails", list.joinToString("\n")).apply()
        lastEmails = emails(context)
        synchronized(this) { for (p in predictors.values) p.emails = lastEmails }
    }

    private const val MAX_EMAILS = 8
}
