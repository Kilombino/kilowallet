package com.kilombino.pyblockwatch.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChainAlertsTest {

    private val above = ChainAlerts.PriceAlert("a", "USD", true, 250.0)
    private val below = ChainAlerts.PriceAlert("b", "USD", false, 200.0)

    @Test fun priceFiresOncePerCrossing() {
        assertEquals(ChainAlerts.PriceStep.NONE, ChainAlerts.priceStep(above, 249.0, fired = false))
        assertEquals(ChainAlerts.PriceStep.FIRE, ChainAlerts.priceStep(above, 250.0, fired = false))
        // Still above, or just under: nothing again.
        assertEquals(ChainAlerts.PriceStep.NONE, ChainAlerts.priceStep(above, 260.0, fired = true))
        assertEquals(ChainAlerts.PriceStep.NONE, ChainAlerts.priceStep(above, 248.0, fired = true))
        // 1% back under the line: armed again.
        assertEquals(ChainAlerts.PriceStep.REARM, ChainAlerts.priceStep(above, 247.0, fired = true))
        assertEquals(ChainAlerts.PriceStep.FIRE, ChainAlerts.priceStep(below, 199.9, fired = false))
        assertEquals(ChainAlerts.PriceStep.REARM, ChainAlerts.priceStep(below, 203.0, fired = true))
    }

    /** Bits 1900b636 (block 987,403) is the explorer's 6.03 G (difficulty_blake2b 2.5917e19 / 2^32). */
    @Test fun difficultyFromBits() {
        val d = ChainAlerts.explorerDifficulty(0x1900b636L)
        assertEquals(2.591703081967648e19 / 4294967296.0, d, 1e3)
        assertEquals("6.03 G", com.kilombino.pyblockwatch.widget.WidgetFormat.difficulty(d))
    }

    @Test fun configRoundTrip() {
        val c = ChainAlerts.Config(
            prices = listOf(above, ChainAlerts.PriceAlert("c", ChainAlerts.POOLSATS, false, 400_000.0)),
            heights = listOf(990_000L),
            txs = listOf(ChainAlerts.TxWatch("ab".repeat(32), 3)),
            addresses = listOf(ChainAlerts.AddressWatch("bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq")),
            difficulty = true, everyBlock = ChainAlerts.BLOCKS_SOUND)
        val back = ChainAlerts.fromJson(org.json.JSONObject(ChainAlerts.toJson(c).toString()))
        assertEquals(c, back)
        assertTrue(back.watchesChain)
        assertFalse(ChainAlerts.Config(prices = listOf(above)).watchesChain)
        assertTrue(ChainAlerts.Config(prices = listOf(above)).any)
    }

    @Test fun badEntriesAreDropped() {
        val c = ChainAlerts.fromJson(org.json.JSONObject("""{"txs":[{"txid":"nothex","confs":1}],"heights":[0,-3,5],"everyBlock":9}"""))
        assertTrue(c.txs.isEmpty())
        assertEquals(listOf(5L), c.heights)
        assertEquals(ChainAlerts.BLOCKS_SOUND, c.everyBlock)
    }

    @Test fun addressesAreChecked() {
        assertTrue(ChainAlerts.scriptHash("bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq") != null)
        assertEquals(null, ChainAlerts.scriptHash("bc1qnotanaddress"))
    }

    @Test fun blockNotificationText() {
        val b = RecentBlock(987403, "00", 0, 1203, 356842, 370, 40_267, 44.6, "XGLL_GSZB", "foul", "Foul", 2.28, null)
        assertEquals("XGLL_GSZB · 44.6% full · FOUL 2.3% · 20 min after the previous one", ChainAlerts.blockText(b, 1203))
        assertEquals("12 min after the previous one", ChainAlerts.blockText(null, 720))
    }
}
