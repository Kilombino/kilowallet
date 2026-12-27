package com.kilombino.pyblockwatch

import com.kilombino.pyblockwatch.crypto.Psbt
import com.kilombino.pyblockwatch.crypto.Ur
import com.kilombino.pyblockwatch.data.AddressRow
import com.kilombino.pyblockwatch.data.JamLedger
import com.kilombino.pyblockwatch.data.JarSpend
import com.kilombino.pyblockwatch.data.JoinMarket
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Manual end-to-end run of a plain send from the JAM tab's jars signed by SeedSigner, on a BLAKE2b regtest, like
 * [JamSeedSignerRegtestE2E] for bonds (kw181-jam-e2e/jam_e2e.py jarsetup | signjar | broadcast). Skipped unless
 * JAM_E2E_DIR is set. JAM_E2E_VARIANT: "single" (Blueberry's two coins, export with the fingerprint) or "multi"
 * (Apricot + Cherry, export without it).
 */
class JarSpendRegtestE2E {
    private val dir = System.getenv("JAM_E2E_DIR")?.let { File(it) }

    @Test fun run() {
        assumeTrue(dir != null)
        val variant = System.getenv("JAM_E2E_VARIANT") ?: "single"
        val out = File(dir, variant).apply { mkdirs() }
        val info = JSONObject(File(dir, "jars.json").readText())
        val e = JoinMarket.parse(File(dir, if (variant == "single") "export-withf.txt" else "export-nof.txt").readText(), allowTestNetworks = true)
        val all = (0 until info.getJSONArray("coins").length()).map { info.getJSONArray("coins").getJSONObject(it) }
        val rows = all.map { c -> AddressRow(c.getInt("branch"), c.getInt("index"), c.getString("address"), "m/${c.getInt("branch")}/${c.getInt("index")}", "",
            confirmed = c.getLong("value"), txCount = 1, jar = c.getInt("jar")) }
        val coins = all.map { c -> JamLedger.Coin(c.getString("txid"), c.getInt("vout"), c.getLong("value"), c.getString("address"),
            "m/${c.getInt("branch")}/${c.getInt("index")}", c.getInt("jar"), c.getInt("branch"), 2, false) }
        val jars = if (variant == "single") setOf(1) else setOf(0, 2)
        val picked = JarSpend.locate(coins.filter { it.jar in jars }, rows)
        // The previous transactions, as the app fetches them from its server for the PSBT.
        val prev = all.associate { it.getString("txid") to com.kilombino.pyblockwatch.crypto.Hashes.hexToBytes(it.getString("raw")) }
        val plan = JarSpend.plan(e, picked, rows, info.getString("dest"), if (variant == "single") 40_000_000 else 20_000_000, 2.0, prev)
        when (System.getenv("JAM_E2E_PHASE") ?: "prepare") {
            "prepare" -> {
                File(out, "unsigned.psbt").writeText(Psbt.base64(plan.psbt))
                val enc = Ur.psbtEncoder(plan.psbt, 100)
                File(out, "unsigned-frames.txt").writeText(List(enc.seqLen * 3) { enc.nextPart() }.joinToString("\n"))
                println("PLAN ${plan.coins.size} inputs from jars ${plan.jars} (links=${plan.linksJars}), amount ${plan.amount}, fee ${plan.fee}, " +
                    "change ${plan.changeValue} to jar ${plan.changeJar}, ${plan.psbt.size} bytes, ${enc.seqLen} fragments")
            }
            "finish" -> {
                assertTrue(Psbt.decodeText(File(out, "unsigned.psbt").readText()).contentEquals(plan.psbt))
                val d = Ur.Decoder()
                File(out, "signed-frames.txt").readLines().filter { it.isNotBlank() }.firstOrNull { d.receive(it) }
                val signed = Psbt.finish(plan.psbt, d.psbt(), plan.coins, plan.outputs)
                File(out, "spend.hex").writeText(signed.rawHex)
                println("SPEND ${signed.txid} ${signed.vbytes} vB (estimated ${JarSpend.vbytes(plan.coins.size, plan.outputs.map { it.scriptPubKey })})")
            }
        }
    }
}
