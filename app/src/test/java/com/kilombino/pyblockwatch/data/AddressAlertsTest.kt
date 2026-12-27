package com.kilombino.pyblockwatch.data

import com.kilombino.pyblockwatch.chain.ElectrumClient
import com.kilombino.pyblockwatch.crypto.TxParse
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 1.8.2 (reported and patched for iOS by Russo, iOS publisher): a burst of movements at a watched
 * address is notified five at a time and nothing is lost; a net amount is never a partial sum.
 */
class AddressAlertsTest {
    private val addr = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"
    private fun id(n: Int) = n.toString(16).padStart(64, '0')
    private fun hist(r: IntRange) = r.map { ElectrumClient.HistoryItem(id(it), 90) }

    /** One look, as checkAddresses makes it: what is notified, by number; the state saved and read back in between. */
    private var saved: String? = null
    private fun look(history: List<ElectrumClient.HistoryItem>, statusChanged: Boolean = true): List<Int> {
        val st = ChainAlerts.stateFrom(saved)
        val known = st.addrStatus.containsKey(addr)
        if (known && addr !in st.addrMore && !statusChanged) return emptyList()
        val out = ChainAlerts.addressBatch(st, addr, known, history).map { it.txid.toInt(16) }
        st.addrStatus[addr] = "st" + history.size
        saved = ChainAlerts.stateJson(st)
        return out
    }

    @Test fun aBurstIsDrainedEvenIfTheStatusStopsChanging() {
        assertEquals(emptyList<Int>(), look(emptyList()))
        assertEquals((1..5).toList(), look(hist(1..12)))
        assertEquals((6..10).toList(), look(hist(1..12), statusChanged = false))
        assertEquals(listOf(11, 12), look(hist(1..12), statusChanged = false))
        assertEquals(emptyList<Int>(), look(hist(1..12), statusChanged = false))
    }

    @Test fun newArrivalsDuringABurstAreKept() {
        assertEquals(emptyList<Int>(), look(hist(1..4)))
        assertEquals((5..9).toList(), look(hist(1..11)))
        assertEquals((10..14).toList(), look(hist(1..16)))
        assertEquals(listOf(15, 16), look(hist(1..16), statusChanged = false))
    }

    @Test fun aLongHistoryDoesNotReplayWhatAgedOut() {
        assertEquals(emptyList<Int>(), look(hist(1..620)))
        assertEquals((621..625).toList(), look(hist(1..627)))
        assertEquals(listOf(626, 627), look(hist(1..627), statusChanged = false))
        assertEquals(emptyList<Int>(), look(hist(1..627), statusChanged = false))
    }

    @Test fun repeatedRowsCountOnce() {
        assertEquals(emptyList<Int>(), look(emptyList()))
        val h = listOf(ElectrumClient.HistoryItem(id(1), 90), ElectrumClient.HistoryItem(id(1), 90), ElectrumClient.HistoryItem(id(2), 0))
        assertEquals(listOf(1, 2), look(h))
        assertEquals(emptyList<Int>(), look(h, statusChanged = false))
    }

    /** As saved before 1.8.2: no order marker, the ids in HashSet order (shuffled here). */
    private fun makeLegacy(ids: List<Int>) {
        val o = JSONObject(saved!!)
        o.remove("addrOrdered"); o.remove("addrUnordered"); o.remove("addrMore")
        o.put("addrTxids", JSONObject().put(addr, JSONArray(ids.shuffled(kotlin.random.Random(7)).map(::id))))
        saved = o.toString()
    }

    @Test fun aPartialLegacyCacheIsPutInOrderAndLosesNothing() {
        assertEquals(emptyList<Int>(), look(hist(1..10)))
        makeLegacy((1..10).toList())
        assertEquals(listOf(11, 12, 13), look(hist(1..13)))
        assertEquals(emptyList<Int>(), look(hist(1..13), statusChanged = false))
    }

    @Test fun aFullLegacyCacheStartsAgainSilently() {
        assertEquals(emptyList<Int>(), look(hist(1..620)))
        makeLegacy((1..620).shuffled(kotlin.random.Random(3)).take(500))
        assertEquals(emptyList<Int>(), look(hist(1..622)))
        assertEquals(listOf(623), look(hist(1..623)))
    }

    // ------------------------------------------------------------ net amounts

    private val watched = byteArrayOf(0x51)
    private val other = byteArrayOf(0x52)
    private fun input(i: Int, index: Int = 0) = TxParse.In(id(i), index, byteArrayOf(), 0L, emptyList())
    private fun tx(inputs: List<TxParse.In>, value: Long = 250, script: ByteArray = watched) =
        TxParse.Tx(2L, inputs, listOf(TxParse.Out(value, script)), 0L)

    @Test fun theNetNotTheGross() {
        assertEquals(-750L, ChainAlerts.addressDelta(tx(listOf(input(1))), watched) { tx(emptyList(), 1000) })
        assertEquals(250L, ChainAlerts.addressDelta(tx(listOf(input(1))), watched) { tx(emptyList(), 1000, other) })
    }

    @Test fun aMissingPreviousTransactionOrOutputIsUnknown() {
        assertNull(ChainAlerts.addressDelta(tx(listOf(input(1))), watched) { error("unavailable") })
        assertNull(ChainAlerts.addressDelta(tx(listOf(input(1, 1))), watched) { tx(emptyList(), 1000) })
    }

    @Test fun moreThan25InputsIsUnknownNotPartial() {
        val ids = (1..26).map { input(it) }
        var calls = 0
        assertNull(ChainAlerts.addressDelta(tx(ids), watched) { calls++; tx(emptyList(), 1000) })
        assertEquals(0, calls)
        assertEquals(250L, ChainAlerts.addressDelta(tx(ids.take(25)), watched) { tx(emptyList(), 1, other) })
    }

    @Test fun aCoinbaseLooksNothingUp() {
        assertEquals(250L, ChainAlerts.addressDelta(tx(listOf(input(0, -1))), watched) { error("unexpected lookup") })
    }
}
