package app.featherlauncher.typing

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * How the English keyboard does with real mistakes and real sentences, with the real word lists
 * (built by :keyboard:compileDictionaries). Prints what it suggests, and fails if too many of
 * the cases go wrong, so a change that makes typing worse shows up.
 */
class TypingQualityTest {
    private fun file(name: String) = File("../keyboard/build/generated/assets/compileDictionaries/dict/$name").takeIf { it.exists() }

    private fun predictor(): Predictor? {
        val dict = file("en.dict") ?: return null
        val p = Predictor(Language.ENGLISH, Dictionary(map(dict)), UserWords())
        p.ngrams = file("en.ngrams")?.let { Ngrams(map(it)) }
        return p
    }

    private fun map(f: File) = RandomAccessFile(f, "r").channel.let { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) }

    /** Key centers on a QWERTY keyboard, in key widths; rows a key apart. */
    private val keys: Map<Char, Pair<Float, Float>> = buildMap {
        listOf("qwertyuiop" to 0f, "asdfghjkl" to 0.5f, "zxcvbnm" to 1.5f).forEachIndexed { row, (letters, offset) ->
            letters.forEachIndexed { i, c -> put(c, (offset + i + 0.5f) to row.toFloat()) }
        }
    }

    /** A touch on the middle of [c]'s key, as the touch keyboard reports it. */
    private fun touch(c: Char): Slot {
        val (x, y) = keys.getValue(c.lowercaseChar())
        val near = keys.filter { it.key != c.lowercaseChar() }.mapNotNull { (k, at) ->
            val d = hypot(x - at.first, (y - at.second) * 1.2f)
            if (d < 1.7f) k to (1 + (d * 1.6f).roundToInt()).coerceIn(2, 4) else null
        }
        return Slot.touch(c, near)
    }

    /** What Space puts in for [typed] after [before], as the keyboard does it. */
    private fun space(p: Predictor, typed: String, before: List<String>): String {
        val composer = Composer(p)
        composer.before = before
        for (c in typed) composer.add(touch(c))
        return composer.finish().first
    }

    @Test fun mistakesAreFixed() {
        val p = predictor()
        assumeTrue(p != null)
        val cases = listOf(
            "teh" to "the", "thsi" to "this", "recieve" to "receive", "definately" to "definitely", "becuase" to "because",
            "hapy" to "happy", "ovr" to "over", "untill" to "until", "seperate" to "separate", "wierd" to "weird",
            "tommorow" to "tomorrow", "goverment" to "government", "freind" to "friend", "im" to "I'm", "dont" to "don't",
            "realy" to "really", "beacuse" to "because", "probaly" to "probably", "thier" to "their", "occured" to "occurred",
            "accomodate" to "accommodate", "neccessary" to "necessary", "helo" to "hello", "tge" to "the", "whst" to "what",
            "abd" to "and", "yuo" to "you", "jist" to "just", "agian" to "again", "knwo" to "know", "thnks" to "thanks",
            "pleasr" to "please", "tomorow" to "tomorrow", "somthing" to "something", "beautifull" to "beautiful",
            "i" to "I", "wont" to "won't", "excercise" to "exercise", "calender" to "calendar", "begining" to "beginning",
            // Words that are right stay as typed.
            "form" to "form", "the" to "the", "hello" to "hello", "cat" to "cat", "it" to "it",
        )
        var right = 0
        val wrong = ArrayList<String>()
        val start = System.nanoTime()
        for ((typed, want) in cases) {
            val got = space(p!!, typed, listOf(Ngrams.START))
            if (got == want) right++ else wrong += "$typed → $got (want $want; bar ${p.suggest(typed.map(::touch), null, 4)})"
        }
        val ms = (System.nanoTime() - start) / 1_000_000 / cases.size
        println("mistakes: $right/${cases.size} right, ${ms}ms a word\n  " + wrong.joinToString("\n  "))
        assert(right >= cases.size * 0.8) { "Only $right of ${cases.size}" }
    }

    @Test fun nextWords() {
        val p = predictor()
        assumeTrue(p?.ngrams != null)
        val cases = listOf(
            listOf("going") to "to", listOf("thank") to "you", listOf("how", "are") to "you", listOf(Ngrams.START) to "I",
            listOf("I'm", "on") to "my", listOf("see") to "you", listOf("let") to "me", listOf("I", "don't") to "know",
            listOf("have", "a") to "good", listOf("what") to "time", listOf("I", "love") to "you", listOf("talk", "to") to "you",
        )
        var right = 0
        for ((before, want) in cases) {
            val got = p!!.next(before, 6)
            val ok = want in got.take(3)
            if (ok) right++
            println("${if (ok) "  " else "✗ "}${before.joinToString(" ")} → $got")
        }
        println("next words: $right/${cases.size} with the word in the first three")
        assert(right >= cases.size * 0.75)
    }

    @Test fun contextPicksTheWord() {
        val p = predictor()
        assumeTrue(p?.ngrams != null)
        // The same letters, a different word for the sentence.
        val cases = listOf(
            Triple(listOf("New"), "yo", "York"), Triple(listOf("going"), "t", "to"), Triple(listOf("I", "want"), "t", "to"),
            Triple(listOf("thank"), "y", "you"), Triple(listOf("on", "my"), "w", "way"),
        )
        for ((before, typed, want) in cases) {
            val got = p!!.suggestions(typed.map(::touch), before, 5).map { it.word }.filter { it != typed }
            println("${if (got.firstOrNull() == want) "  " else "✗ "}${before.joinToString(" ")} $typed… → $got")
        }
    }

    @Test fun hebrew() {
        val dict = file("he.dict") ?: return
        val p = Predictor(Language.HEBREW, Dictionary(map(dict)), UserWords())
        p.ngrams = file("he.ngrams")?.let { Ngrams(map(it)) }
        assumeTrue(p.ngrams != null)
        for (before in listOf(listOf("תודה"), listOf("מה"), listOf("שבת"), listOf(Ngrams.START))) println("${before.joinToString(" ")} → ${p.next(before, 6)}")
        // Letters only, typed exactly: no touch geometry for Hebrew here.
        val start = System.nanoTime()
        val cases = listOf("שלם" to "שלום", "תודא" to "תודה", "עכשו" to "עכשיו", "מחשבע" to "מחשבה")
        for ((typed, want) in cases) {
            val got = p.suggestions(typed.map { Slot.touch(it, emptyList()) }, listOf(Ngrams.START), 5).map { it.word }
            println("${if (want in got) "  " else "✗ "}$typed → $got")
        }
        println("hebrew: ${(System.nanoTime() - start) / 1_000_000 / cases.size}ms a word")
    }

    /** What was learned before (typos typed twice, a small "i") doesn't stop fixes or come back as next words. */
    @Test fun oldTyposDontStick() {
        val p = predictor()
        assumeTrue(p != null)
        val user = p!!.user
        repeat(3) { user.learn("i", "what"); user.learn("cahnge", "i"); user.learn("went", "i") }
        p.ownWordsChanged()
        assert(space(p, "i", listOf("what")) == "I") { "i stays small" }
        assert(space(p, "cahnge", listOf("i")) == "change") { "cahnge isn't fixed" }
        val next = p.next(listOf("what", "i"), 6)
        println("after a learned typo: $next")
        assert("cahnge" !in next && "went" in next)
        // A word resumed after deleting back to it gets its suggestions.
        val c = Composer(p)
        c.before = listOf(Ngrams.START)
        c.resume("tomorow")
        println("resumed: ${c.choices}")
        assert("tomorrow" in c.choices)
    }

    /** An emoji offered beside the words doesn't move which word Space puts in. */
    @Test fun emojiKeepsTheFix() {
        val p = predictor()
        assumeTrue(p != null)
        p!!.emoji = EmojiNames("🍕\tpizza\n😊\thappy\n", Blocklist.EMPTY)
        val c = Composer(p)
        c.before = listOf(Ngrams.START)
        for (ch in "hapy") c.add(touch(ch))
        println("hapy with emoji: ${c.choices}, picked ${c.picked}")
        assert(c.finish().first == "happy")
    }
}
