package com.kilombino.pyblockwatch.data

import com.kilombino.pyblockwatch.crypto.Address
import com.kilombino.pyblockwatch.crypto.Bip32Priv
import com.kilombino.pyblockwatch.crypto.Bip39
import com.kilombino.pyblockwatch.crypto.Hashes.toHex
import com.kilombino.pyblockwatch.crypto.Psbt
import com.kilombino.pyblockwatch.crypto.ScriptType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.8.1: a plain send from the JoinMarket jars, for SeedSigner to sign. */
class JarSpendTest {
    private val master = Bip32Priv.fromSeed(Bip39.toSeed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" ")))
    private val e = JoinMarket.Export(JoinMarket.MAINNET, (0..4).map { Bip32Priv.accountXpub(master, 84, it) }, emptyList(), "73c5da0a")
    private val dest = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"

    private fun addr(jar: Int, branch: Int, i: Int) = Address.encode(JarSpend.pubkey(e, jar, branch, i), ScriptType.P2WPKH)
    private fun row(jar: Int, branch: Int, i: Int, used: Boolean = true) =
        AddressRow(branch, i, addr(jar, branch, i), "m/$branch/$i", "", confirmed = if (used) 1 else 0, txCount = if (used) 1 else 0, jar = jar)
    private fun coin(jar: Int, branch: Int, i: Int, v: Long, n: Int = 0) =
        JamLedger.Coin("%064x".format(jar * 100 + branch * 10 + i + n), n, v, addr(jar, branch, i), "m/$branch/$i", jar, branch, 6, false)

    @Test fun oneJarWithChangeBackToItsChangeBranch() {
        val rows = listOf(row(1, 0, 0), row(1, 0, 3), row(1, 1, 0), row(1, 1, 1))
        val picked = JarSpend.locate(listOf(coin(1, 0, 3, 100_000)), rows)
        val p = JarSpend.plan(e, picked, rows, dest, 40_000, 2.0)
        assertEquals(setOf(1), p.jars); assertFalse(p.linksJars)
        assertEquals(1, p.changeJar)
        assertEquals(2, p.outputs.size)
        assertEquals(40_000, p.outputs[0].value)
        // Change: Blueberry's internal branch, the next unused index (2).
        assertEquals(Address.scriptPubKey(JarSpend.pubkey(e, 1, 1, 2), ScriptType.P2WPKH).toHex(), p.outputs[1].scriptPubKey.toHex())
        assertEquals(100_000 - 40_000 - p.fee, p.changeValue)
        assertEquals(kotlin.math.ceil(JarSpend.vbytes(1, p.outputs.map { it.scriptPubKey }) * 2.0).toLong(), p.fee)
        // The PSBT: 0x21, the input's and the change's derivations from the export's fingerprint, m/84'/0'/1'/…
        val parsed = Psbt.parse(p.psbt)
        val inp = parsed.inputs.single()
        assertEquals("21000000", inp.first { it.first[0] == 0x03.toByte() }.second.toHex())
        val der = inp.first { it.first[0] == 0x06.toByte() }.second.toHex()
        assertEquals("73c5da0a" + "54000080" + "00000080" + "01000080" + "00000000" + "03000000", der)
        val chDer = parsed.outputs[1].first { it.first[0] == 0x02.toByte() }.second.toHex()
        assertEquals("73c5da0a" + "54000080" + "00000080" + "01000080" + "01000000" + "02000000", chDer)
        assertTrue(parsed.outputs[0].isEmpty())
    }

    @Test fun severalJarsLinkThemAndChangeGoesToTheLowest() {
        val rows = listOf(row(3, 0, 0), row(2, 1, 4), row(4, 0, 1))
        val picked = JarSpend.locate(listOf(coin(3, 0, 0, 30_000), coin(2, 1, 4, 20_000), coin(4, 0, 1, 50_000)), rows)
        val p = JarSpend.plan(e, picked, rows, dest, 60_000, 1.0)
        assertTrue(p.linksJars); assertEquals(setOf(2, 3, 4), p.jars)
        assertEquals(2, p.changeJar)
        assertEquals(Address.scriptPubKey(JarSpend.pubkey(e, 2, 1, 5), ScriptType.P2WPKH).toHex(), p.outputs[1].scriptPubKey.toHex())
        assertEquals(3, Psbt.parse(p.psbt).inputs.size)
    }

    @Test fun maxHasNoChangeAndDustChangeGoesToTheFee() {
        val rows = listOf(row(0, 0, 0))
        val picked = JarSpend.locate(listOf(coin(0, 0, 0, 10_000)), rows)
        val max = JarSpend.plan(e, picked, rows, dest, null, 1.0)
        assertEquals(1, max.outputs.size); assertNull(max.changeJar)
        assertEquals(10_000 - max.fee, max.outputs[0].value)
        val nearly = JarSpend.plan(e, picked, rows, dest, 9_700, 1.0)
        assertEquals(1, nearly.outputs.size); assertEquals(300, nearly.fee)
    }

    @Test fun refusesBondsUnconfirmedAndForeignRows() {
        val rows = listOf(row(0, 0, 0))
        val pending = coin(0, 0, 0, 10_000).copy(pending = true, confirmations = 0)
        assertFalse(JarSpend.spendable(pending))
        assertFalse(JarSpend.spendable(coin(0, 2, 82, 10_000)))
        assertFalse(JarSpend.spendable(coin(0, 0, 0, 10_000).copy(coinbase = true, confirmations = 50)))
        assertTrue(runCatching { JarSpend.plan(e, JarSpend.locate(listOf(pending), rows), rows, dest, 5_000, 1.0) }.isFailure)
        // A row whose address is not the key its path gives: refused, never a PSBT nobody can sign.
        val bad = listOf(AddressRow(0, 0, addr(0, 0, 1), "m/0/0", "", txCount = 1, jar = 0))
        val c = coin(0, 0, 1, 10_000)
        assertTrue(runCatching { JarSpend.plan(e, JarSpend.locate(listOf(c), bad), bad, dest, 5_000, 1.0) }.isFailure)
        // Below the dust limit, more than the coins: refused.
        val ok = JarSpend.locate(listOf(coin(0, 0, 0, 10_000)), rows)
        assertTrue(runCatching { JarSpend.plan(e, ok, rows, dest, 100, 1.0) }.isFailure)
        assertTrue(runCatching { JarSpend.plan(e, ok, rows, dest, 9_990, 1.0) }.isFailure)
    }
}
