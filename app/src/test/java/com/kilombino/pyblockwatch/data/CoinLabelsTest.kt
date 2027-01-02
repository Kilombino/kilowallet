package com.kilombino.pyblockwatch.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.8.13: coin labels, kept as JSON and exchanged as BIP-329. */
class CoinLabelsTest {
    private val a = "a".repeat(64) + ":0"
    private val b = "b".repeat(64) + ":12"

    @Test fun keptAndReadBack() {
        val m = mapOf(a to "from the exchange", b to "salary")
        assertEquals(m, CoinLabels.decode(CoinLabels.encode(m)))
        // bad keys or empty labels never come back
        assertEquals(mapOf(a to "x"), CoinLabels.decode("""{"$a":"x","nope":"y","$b":""}"""))
        assertEquals(emptyMap<String, String>(), CoinLabels.decode("not json"))
        assertEquals(emptyMap<String, String>(), CoinLabels.decode(null))
    }

    @Test fun oneShortLine() {
        assertEquals("two words", CoinLabels.clean("  two \n  words "))
        assertEquals(CoinLabels.MAX, CoinLabels.clean("x".repeat(500)).length)
        assertTrue(CoinLabels.isOutpoint(a)); assertFalse(CoinLabels.isOutpoint("abc:1")); assertFalse(CoinLabels.isOutpoint("a".repeat(64)))
    }

    @Test fun bip329OutAndIn() {
        val text = CoinLabels.toBip329(mapOf(b to "salary", a to "from the exchange"))
        val lines = text.trimEnd().lines()
        assertEquals(2, lines.size)
        // sorted by ref, one JSON object per line, type "output"
        assertEquals("""{"type":"output","ref":"$a","label":"from the exchange"}""", lines[0])
        assertEquals(mapOf(a to "from the exchange", b to "salary"), CoinLabels.fromBip329(text))
        assertEquals("", CoinLabels.toBip329(emptyMap()))
    }

    @Test fun bip329FromOtherWallets() {
        // Sparrow and others write tx, addr, xpub… records too, and may write refs in capitals:
        // only outputs are coins here; lines that aren't JSON are skipped.
        val file = """
            {"type":"tx","ref":"${"c".repeat(64)}","label":"rent"}
            {"type":"addr","ref":"bc1qexample","label":"cold"}
            {"type":"output","ref":"${"D".repeat(64)}:3","label":"  change  ","spendable":true}
            not json at all
            {"type":"output","ref":"bad","label":"x"}
            {"type":"output","ref":"$a","label":""}
        """.trimIndent()
        assertEquals(mapOf("d".repeat(64) + ":3" to "change"), CoinLabels.fromBip329(file))
    }
}
