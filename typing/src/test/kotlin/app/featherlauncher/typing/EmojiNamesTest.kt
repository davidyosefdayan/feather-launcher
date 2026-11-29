package app.featherlauncher.typing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EmojiNamesTest {
    private fun names(code: String) = EmojiNames(File("../keyboard/src/main/assets/emoji/$code.tsv").readText())

    @Test fun suggestsForWords() {
        val en = names("en")
        assertEquals("🍕", en.forWord("pizza"))
        assertEquals("🍕", en.forWord("Pizza"))
        assertTrue(en.forWord("heart") != null)
        assertEquals(null, en.forWord("the"))
        val he = names("he")
        assertEquals("🍕", he.forWord("פיצה"))
    }

    @Test fun searches() {
        val en = names("en")
        assertTrue("🍕" in en.search("piz"))
        assertTrue("😂" in en.search("tears joy"))
        assertTrue(names("he").search("לב").isNotEmpty())
    }

    @Test fun offeredBesideTheWord() {
        val d = Dictionary(java.nio.ByteBuffer.wrap(Dictionary.build(mapOf("pizza" to 100, "pizzas" to 50, "pizzeria" to 40))))
        val p = Predictor(Language.ENGLISH, d, UserWords()).apply { emoji = names("en") }
        val c = Composer(p)
        for (ch in "pizza") c.add(Slot.letter(ch))
        assertEquals("🍕", c.choices[2])
        c.pick(2)
        assertEquals("🍕" to "", c.finish())
    }
}
