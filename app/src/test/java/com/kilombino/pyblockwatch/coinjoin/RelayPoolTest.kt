package com.kilombino.pyblockwatch.coinjoin

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Kilojoin over several relays: [RelayPool], the relay lists ([KjRelays]) and a pool's announced relays. */
class RelayPoolTest {
    private val relays = mutableListOf<TestRelay>()
    private fun relay() = TestRelay().also { relays += it }
    private val saved = Protocol.RELAY to Protocol.RELAYS

    @After fun tearDown() {
        relays.forEach { it.close() }
        Protocol.RELAY = saved.first; Protocol.RELAYS = saved.second
    }

    private fun msg(text: String) = NostrEvent.sign(NostrEvent.newSecret(), Protocol.KIND_MSG, listOf(listOf("p", "ab".repeat(32))), text)
    private val filter = listOf(JSONObject().put("kinds", JSONArray().put(Protocol.KIND_MSG)).put("#p", JSONArray().put("ab".repeat(32))))
    private fun waitFor(ms: Long = 5_000, cond: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) { if (cond()) return true; Thread.sleep(20) }
        return cond()
    }

    @Test fun publishesOnEveryRelayAndHandsOnEachEventOnce() {
        val a = relay(); val b = relay()
        val got = CopyOnWriteArrayList<String>()
        val reader = RelayPool(listOf(a.url, b.url), { _, ev -> got += ev.id })
        reader.connect(); reader.subscribe("s", filter)
        val writer = RelayPool(listOf(a.url, b.url), { _, _ -> })
        writer.connect()
        val ev = msg("hello")
        assertTrue(writer.publish(ev).first)
        assertTrue(waitFor { a.stored.size == 1 && b.stored.size == 1 })
        assertTrue(waitFor { got.isNotEmpty() })
        Thread.sleep(300)
        assertEquals(listOf(ev.id), got.toList())
        reader.close(); writer.close()
    }

    @Test fun twoWalletsThatShareOnlyOneRelayHearEachOther() {
        val a = relay(); val shared = relay(); val c = relay()
        val got = CopyOnWriteArrayList<String>()
        val reader = RelayPool(listOf(c.url, shared.url), { _, ev -> got += ev.id })
        reader.connect(); reader.subscribe("s", filter)
        val writer = RelayPool(listOf(a.url, shared.url), { _, _ -> }); writer.connect()
        val ev = msg("through the shared one")
        assertTrue(writer.publish(ev).first)
        assertTrue(waitFor { got.contains(ev.id) })
        reader.close(); writer.close()
    }

    @Test fun aRelayThatIsDownDoesNotStopTheOthers() {
        val a = relay()
        val dead = TestRelay().also { it.close() } // nothing listens there now
        val p = RelayPool(listOf(dead.url, a.url), { _, _ -> }); p.connect()
        assertTrue(p.connected)
        assertEquals(listOf(a.url), p.live)
        assertTrue(p.publish(msg("x")).first)
        p.close()
    }

    @Test fun noRelayAtAllThrows() {
        val dead = TestRelay().also { it.close() }
        val p = RelayPool(listOf(dead.url), { _, _ -> })
        assertTrue(runCatching { p.connect() }.isFailure)
    }

    @Test fun aRelayThatDroppedComesBackWithItsSubscriptions() {
        val a = relay(); val b = relay()
        val got = CopyOnWriteArrayList<String>()
        val p = RelayPool(listOf(a.url, b.url), { _, ev -> got += ev.id }); p.connect(); p.subscribe("s", filter)
        a.dropConnections()
        assertTrue(waitFor { p.live == listOf(b.url) })
        p.heal()
        assertTrue(waitFor { p.live.toSet() == setOf(a.url, b.url) })
        // An event only relay a has: heard through the subscription asked again on reconnecting.
        val w = RelayPool(listOf(a.url), { _, _ -> }); w.connect()
        val ev = msg("after the drop"); assertTrue(w.publish(ev).first)
        assertTrue(waitFor { got.contains(ev.id) })
        p.close(); w.close()
    }

    @Test fun relayAddresses() {
        val onion = "ws://p3xwqgeozjqfi5z4yv3hz4ynioyqorkyv7v4abqozs3s3x7gzdzacbad.onion"
        assertTrue(KjRelays.valid("wss://relay.kilombino.com"))
        assertTrue(KjRelays.valid(onion))
        assertTrue(KjRelays.valid("wss://relay.example.org:4443/kilojoin"))
        assertFalse(KjRelays.valid("ws://relay.kilombino.com"))           // plain ws only to a .onion
        assertFalse(KjRelays.valid("wss://"))
        assertFalse(KjRelays.valid("wss://relay.kilombino.com/a b"))
        assertFalse(KjRelays.valid("ws://short.onion"))
        assertFalse(KjRelays.valid("https://relay.kilombino.com"))
        assertEquals("wss://relay.example.org", KjRelays.normalize("  Relay.Example.org/ "))
        assertEquals(onion, KjRelays.normalize("p3xwqgeozjqfi5z4yv3hz4ynioyqorkyv7v4abqozs3s3x7gzdzacbad.onion"))
        assertEquals(onion, KjRelays.normalize("$onion/"))
        assertNull(KjRelays.normalize("not a relay"))
        assertEquals(listOf("wss://a.org", onion), KjRelays.parse("""["wss://a.org","bad","$onion","wss://a.org"]"""))
        assertNull(KjRelays.parse("[]"))
        assertNull(KjRelays.parse("nonsense"))
        assertEquals(Protocol.DEFAULT_RELAY, KjRelays.DEFAULTS.first())
        assertTrue(KjRelays.DEFAULTS.all(KjRelays::valid))
    }

    private fun terms(relays: List<String>) = Protocol.Terms("pool1", "cd".repeat(32), 100_000, 2.0, 5, 2_000_000_000, "open", 1, 1_000,
        version = Protocol.VERSION, maxInputs = 1, relays = relays)

    @Test fun aPoolAnnouncesItsRelaysAndMembersUseTheirsAndItsTogether() {
        Protocol.RELAY = Protocol.DEFAULT_RELAY
        Protocol.RELAYS = listOf("wss://mine.example.org", Protocol.DEFAULT_RELAY)
        val t = terms(listOf("wss://creator.example.org", Protocol.DEFAULT_RELAY))
        assertEquals(listOf("wss://mine.example.org", Protocol.DEFAULT_RELAY, "wss://creator.example.org"), Protocol.relaysFor(t))
        // The announcement carries them, and a reader keeps only well-formed ones, and few.
        val k = NostrEvent.newSecret()
        val signed = t.copy(poolPub = NostrEvent.pubOf(k))
        val o = signed.toJson().put("relays", JSONArray(t.relays + "javascript:alert(1)" + (1..20).map { "wss://r$it.example.org" }))
        val parsed = Protocol.Terms.parse(NostrEvent.sign(k, Protocol.KIND_POOL, listOf(listOf("d", "pool1"), listOf("t", Protocol.TAG)), o.toString()))!!
        assertEquals(KjRelays.MAX_POOL, parsed.relays.size)
        assertEquals(t.relays, parsed.relays.take(2))
        assertFalse(parsed.relays.any { it.startsWith("javascript") })
        // A pool without the field (any wallet before this one) has none.
        val plain = Protocol.Terms.parse(NostrEvent.sign(k, Protocol.KIND_POOL, listOf(listOf("d", "pool1")), signed.copy(relays = emptyList()).toJson().toString()))!!
        assertEquals(emptyList<String>(), plain.relays)
        assertFalse(signed.copy(relays = emptyList()).toJson().has("relays"))
        // Not part of what a join binds: wallets that don't know the field compute the same hash.
        assertEquals(Protocol.termsHash(t), Protocol.termsHash(t.copy(relays = emptyList())))
        // A creator always lists Kilowallet's relay, which older wallets look at, even if the user dropped it.
        Protocol.RELAYS = listOf("wss://mine.example.org")
        assertEquals(listOf("wss://mine.example.org", Protocol.DEFAULT_RELAY), KjRelays.announce())
    }

    @Test fun aTestRelayIsTheOnlyOne() {
        val a = relay()
        Protocol.RELAY = a.url
        Protocol.RELAYS = listOf("wss://mine.example.org")
        assertEquals(listOf(a.url), Protocol.relays())
        assertEquals(listOf(a.url), Protocol.relaysFor(terms(listOf("wss://creator.example.org"))))
        assertEquals(emptyList<String>(), KjRelays.announce())
    }

    @Test fun checkingARelay() {
        val a = relay()
        val ok = KjRelays.check(a.url)
        assertEquals(true, ok.ok)
        val dead = TestRelay().also { it.close() }
        val bad = KjRelays.check(dead.url)
        assertEquals(false, bad.ok)
        assertTrue(bad.error!!.isNotEmpty())
    }
}
