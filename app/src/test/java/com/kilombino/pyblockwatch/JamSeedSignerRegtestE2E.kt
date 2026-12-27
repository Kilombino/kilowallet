package com.kilombino.pyblockwatch

import com.kilombino.pyblockwatch.crypto.BondPsbt
import com.kilombino.pyblockwatch.crypto.Psbt
import com.kilombino.pyblockwatch.crypto.TxParse
import com.kilombino.pyblockwatch.crypto.Ur
import com.kilombino.pyblockwatch.data.JamWatch
import com.kilombino.pyblockwatch.data.JoinMarket
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Manual end-to-end run of JAM → SeedSigner → broadcast on a BLAKE2b regtest, with the device's own Python code
 * (the SeedSigner BTC firmware's DecodeQR, PSBTParser, sign and UrPsbtQrEncoder) in place of the hardware: see
 * kw181-jam-e2e/jam_e2e.py, which sets up the node, the bond and Jam's export, signs and broadcasts. Skipped unless
 * JAM_E2E_DIR is set. JAM_E2E_VARIANT picks the export (withf: carries the master fingerprint; nof: 00000000).
 *
 *  - prepare: the export as the JAM tab imports it, the bond's state, JamWatch.bondSpend (destination, fee),
 *    BondPsbt.create and the animated QR's frames, as SPEND WITH SEEDSIGNER shows them.
 *  - finish: the frames scanned off the device, decoded, checked (BondPsbt.finish) and the transaction written.
 */
class JamSeedSignerRegtestE2E {
    private val dir = System.getenv("JAM_E2E_DIR")?.let { File(it) }

    @Test fun run() {
        assumeTrue(dir != null)
        val variant = System.getenv("JAM_E2E_VARIANT") ?: "withf"
        val out = File(dir, variant).apply { mkdirs() }
        val info = JSONObject(File(dir, "bond.json").readText())
        val b = info.getJSONObject("bonds").getJSONObject(variant)
        val e = JoinMarket.parse(File(dir, "export-$variant.txt").readText(), allowTestNetworks = true)
        val script = JoinMarket.bondScripts(e).single()
        assertEquals("the app derives the bond's address from the jar key", info.getString("address"), script.address)
        val st = JoinMarket.BondState(script, b.getLong("value"), b.getString("txid") + ":" + b.getInt("vout"), height = 211)
        val (bond, outputs) = JamWatch.bondSpend(e, st, b.getString("prev"), b.getString("dest"), System.getenv("JAM_E2E_FEERATE")?.toDouble() ?: 2.0)
        when (System.getenv("JAM_E2E_PHASE") ?: "prepare") {
            "prepare" -> {
                val psbt = BondPsbt.create(bond, outputs)
                File(out, "unsigned.psbt").writeText(Psbt.base64(psbt))
                val enc = Ur.psbtEncoder(psbt, 100)
                // What the screen cycles through: the fountain's first parts, then mixed ones.
                File(out, "unsigned-frames.txt").writeText(List(enc.seqLen * 3) { enc.nextPart() }.joinToString("\n"))
                println("PSBT ${psbt.size} bytes, ${enc.seqLen} fragments, fee ${bond.value - outputs.sumOf { it.value }}, fp ${e.fingerprint ?: "00000000"}")
            }
            "finish" -> {
                val psbt = Psbt.decodeText(File(out, "unsigned.psbt").readText())
                assertTrue("the PSBT made now is the one exported", psbt.contentEquals(BondPsbt.create(bond, outputs)))
                val d = Ur.Decoder()
                val frames = File(out, "signed-frames.txt").readLines().filter { it.isNotBlank() }
                var used = 0
                for (f in frames) { used++; if (d.receive(f)) break }
                assertTrue("the device's frames make a whole PSBT", d.psbt().isNotEmpty())
                val signed = BondPsbt.finish(psbt, d.psbt(), bond, outputs)
                File(out, "spend.hex").writeText(signed.rawHex)
                val tx = TxParse.parse(signed.rawHex)
                assertEquals(bond.locktime, tx.locktime)
                println("SPEND ${signed.txid} ${signed.vbytes} vB, read from $used of ${frames.size} frames")
            }
        }
    }
}
