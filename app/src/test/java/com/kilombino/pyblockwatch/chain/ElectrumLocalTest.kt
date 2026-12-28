package com.kilombino.pyblockwatch.chain

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A server on the user's own network is always reached directly, even with "Connect to the server
 * through Tor" on: Tor (the app's, or Orbot's) can't reach a home network, and an Umbrel at
 * umbrel.local:50201 failed with "SOCKS server general failure". A .onion still always goes through Tor.
 */
class ElectrumLocalTest {
    @After fun reset() { ElectrumClient.torProxy = null; ElectrumClient.throughTor = false }

    @Test fun homeNetworkHosts() {
        listOf("localhost", "umbrel.local", "UMBREL.LOCAL.", "adjective-noun.local", "node.lan", "umbrel.home.arpa", "umbrel",
            "127.0.0.1", "10.0.0.5", "172.16.0.1", "172.31.255.254", "192.168.1.20", "169.254.10.2",
            "::1", "[::1]", "fd12:3456::1", "fc00::1", "fe80::1", "fe80::1%wlan0", "febf::1", "::ffff:192.168.1.20",
        ).forEach { assertTrue(it, ElectrumClient.isLocal(it)) }
    }

    @Test fun notHomeNetworkHosts() {
        listOf("", "example.com", "electrum.kilombino.com", "fdroid.kilombino.com", "fd.example.com", "10.example.com",
            "192.168.example.com", "172.15.0.1", "172.32.0.1", "100.64.0.1", "100.127.1.1", "8.8.8.8", "203.0.113.9",
            "192.168.1.256", "1.2.3", "2001:db8::1", "fec0::1", "::ffff:8.8.8.8", "1234",
            "f7bxv2tgul264mcme5hj4vamu327edlt564qpfdnndvw7n6qgjnjxead.onion", "x.local.example.com",
        ).forEach { assertFalse(it, ElectrumClient.isLocal(it)) }
    }

    /** With the switch on and no Tor at all, a home server is still reached (directly); Tor is never asked. */
    @Test fun homeServerSkipsTorWithTheSwitchOn() {
        var torAsked = false
        ElectrumClient.torProxy = { torAsked = true; null }
        ElectrumClient.throughTor = true
        ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val reached = CountDownLatch(1)
            val t = Thread {
                runCatching { while (true) server.accept().use { reached.countDown() } }
            }.apply { isDaemon = true; start() }
            val c = ElectrumClient(NodeEndpoint("127.0.0.1", server.localPort, true), null)
            val e = runCatching { c.connect() }.exceptionOrNull()
            c.close()
            assertTrue("the server was reached directly", reached.await(5, TimeUnit.SECONDS))
            assertFalse("Tor was asked for a home address", torAsked)
            assertFalse(e?.message.orEmpty().contains("through Tor"))
            t.interrupt()
        }
    }

    /** A .onion still goes through Tor only, switch on or off. */
    @Test fun onionStillNeedsTor() {
        var asked = 0
        ElectrumClient.torProxy = { asked++; null }
        for (on in listOf(false, true)) {
            ElectrumClient.throughTor = on
            val c = ElectrumClient(NodeEndpoint("f7bxv2tgul264mcme5hj4vamu327edlt564qpfdnndvw7n6qgjnjxead.onion", 50002, true), null)
            val e = runCatching { c.connect() }.exceptionOrNull()
            assertTrue(e?.message.orEmpty().contains("needs Tor"))
        }
        assertEquals(2, asked)
    }

    @Test fun localNameThatDoesNotResolveGetsTheIpHint() {
        val l = NodeAddress.parse("umbrel.local:50201")
        val why = NodeAddress.explain(NodeAddress.Kind.ELECTRUM, l,
            "Could not resolve umbrel.local: Unable to resolve host \"umbrel.local\": No address associated with hostname")
        assertTrue(why, why.contains("192.168.1.20"))
        // The desktop JVM's own wording of the same failure.
        assertTrue(NodeAddress.explain(NodeAddress.Kind.ELECTRUM, l, "Could not resolve umbrel.local: umbrel.local: Name or service not known").contains("IP address"))
        // Not for a name that isn't .local.
        val n = NodeAddress.parse("ssl://nosuch.example.com:50002")
        assertTrue(NodeAddress.explain(NodeAddress.Kind.ELECTRUM, n, "Could not resolve nosuch.example.com: Name or service not known").contains("doesn't exist"))
    }

    @Test fun homeServerTimeoutSaysVpn() {
        val l = NodeAddress.parse("192.168.1.20:50001")
        assertTrue(NodeAddress.explain(NodeAddress.Kind.ELECTRUM, l, "Could not connect to 192.168.1.20:50001: connect timed out").contains("VPN"))
    }
}
