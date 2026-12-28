package com.kilombino.pyblockwatch.chain

import com.kilombino.pyblockwatch.chain.NodeAddress.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NodeAddressTest {
    private val onion = "a".repeat(52) + "bcd2" + ".onion"   // 56 characters before .onion

    private fun bad(text: String): String = try { NodeAddress.parse(text); fail("accepted $text"); "" } catch (e: NodeAddress.BadAddress) { e.message!! }

    @Test fun electrumSchemesAndServerStrings() {
        NodeAddress.parse("ssl://fulcrum.example.com:50002").let { assertEquals(Kind.ELECTRUM, it.kind); assertEquals("fulcrum.example.com", it.host); assertEquals(50002, it.port); assertNull(it.note) }
        NodeAddress.parse("tcp://$onion:50001").let { assertEquals(Kind.ELECTRUM, it.kind); assertTrue(it.isOnion); assertNull(it.note) }
        assertEquals(50002, NodeAddress.parse("ssl://node.local").port)            // ssl default port
        assertEquals(50001, NodeAddress.parse("tcp://192.168.1.10").port)          // tcp default port
        NodeAddress.parse("electrum.example:50002:s").let { assertEquals(Kind.ELECTRUM, it.kind); assertEquals(50002, it.port) }
        NodeAddress.parse("$onion:50001:t").let { assertEquals(Kind.ELECTRUM, it.kind) }
        // Plain tcp to a public host: allowed, with the note that TLS is used there.
        assertNotNull(NodeAddress.parse("tcp://fulcrum.example.com:50001").note)
        assertEquals(Kind.ELECTRUM, NodeAddress.parse("FULCRUM.example.com:17717").kind)  // case, Kilombino's port
        assertEquals("fulcrum.example.com", NodeAddress.parse("  ssl://Fulcrum.Example.com:50002/  ").host)
    }

    @Test fun rpcAddresses() {
        NodeAddress.parse("http://alice:s3cr%40t@node.local:8332").let {
            assertEquals(Kind.RPC, it.kind); assertEquals("alice", it.user); assertEquals("s3cr@t", it.pass); assertEquals("http://node.local:8332/", it.rpcUrl)
        }
        NodeAddress.parse("https://adjective-noun.local:8332").let { assertEquals(Kind.RPC, it.kind); assertTrue(it.tls); assertEquals("https://adjective-noun.local:8332/", it.rpcUrl) }
        assertEquals(8332, NodeAddress.parse("http://$onion").port)               // RPC default port
        assertEquals(Kind.RPC, NodeAddress.parse("btcrpc://u:p@10.0.0.2:8332").kind)
        assertEquals(Kind.RPC, NodeAddress.parse("u:p@10.0.0.2:8332").kind)        // a login means RPC
        assertEquals(Kind.RPC, NodeAddress.parse("umbrel.local:8332").kind)        // RPC port
        assertEquals(Kind.RPC, NodeAddress.parse("127.0.0.1:18443").kind)          // regtest
        NodeAddress.parse("[fd00::5]:8332").let { assertEquals(Kind.RPC, it.kind); assertEquals("fd00::5", it.host); assertEquals("http://[fd00::5]:8332/", it.rpcUrl) }
    }

    @Test fun fulcrumPastedAsRpcIsReadAsElectrum() {
        NodeAddress.parse("http://$onion:50001").let { assertEquals(Kind.ELECTRUM, it.kind); assertNotNull(it.note) }
        NodeAddress.parse("https://fulcrum.local:50002").let { assertEquals(Kind.ELECTRUM, it.kind); assertTrue(it.note!!.contains("50002")) }
    }

    @Test fun unusualPortIsUnknown() {
        NodeAddress.parse("mynode.lan:9999").let { assertEquals(Kind.UNKNOWN, it.kind); assertEquals(9999, it.port) }
    }

    @Test fun plainReasons() {
        assertTrue(bad("").contains("Paste or scan"))
        assertTrue(bad("node.local 50002").contains("spaces"))
        assertTrue(bad("abc.onion:50001").contains("56 letters") )
        assertTrue(bad("${"a".repeat(55)}.onion:50001").contains("it has 55"))
        assertTrue(bad("${"a".repeat(55)}1.onion:50001").contains("only a–z and 2–7"))
        assertTrue(bad("node.local:70000").contains("1 to 65535"))
        assertTrue(bad("node.local:abc").contains("1 to 65535"))
        assertTrue(bad("node.local").contains("Add the port"))
        assertTrue(bad("ssl://node.local:8332").contains("node's RPC"))   // RPC port as Electrum
        assertTrue(bad("ftp://node.local:21").contains("not a node address"))
        assertTrue(bad("no_underscores.example:50002").contains("typo"))
    }

    @Test fun explainsLikelyCauses() {
        val o = NodeAddress.parse("tcp://$onion:50001")
        assertTrue(NodeAddress.explain(Kind.ELECTRUM, o, "The .onion was reached, but nothing answers on port 50001.").contains("port is probably wrong"))
        assertTrue(NodeAddress.explain(Kind.ELECTRUM, o, "Could not reach x through Tor: SOCKS: TTL expired").contains("Tor inside Tor"))
        assertTrue(NodeAddress.explain(Kind.ELECTRUM, o, "x is a .onion: it needs Tor, and Tor is not running on this phone").contains("no Orbot needed"))
        val r = NodeAddress.parse("http://u:p@$onion:8332")
        assertTrue(NodeAddress.explain(Kind.RPC, r, "The node refused the RPC login (user or password).").contains("user or the password"))
        assertTrue(NodeAddress.explain(Kind.RPC, r, "The node's wallet is disabled (disablewallet): Method not found for listwallets.").contains("wallet feature is off"))
        assertTrue(NodeAddress.explain(Kind.RPC, r, "http://x:8332/ answered (HTTP 200), but it is not a Bitcoin node's RPC.").contains("Fulcrum"))
        assertTrue(NodeAddress.explain(Kind.RPC, r, "not on blake2b").contains("BLAKE2b"))
        val l = NodeAddress.parse("ssl://node.local:50002")
        assertTrue(NodeAddress.explain(Kind.ELECTRUM, l, "java.net.UnknownHostException: Unable to resolve host").contains("IP address"))
        assertTrue(NodeAddress.explain(Kind.ELECTRUM, l, "java.net.ConnectException: Connection refused").contains("Check the port"))
        assertTrue(NodeAddress.explain(Kind.ELECTRUM, l, "Could not establish TLS with node.local:50002: Unexpected HTTP/1.1 answer").contains("node's RPC port"))
        assertTrue(NodeAddress.explain(Kind.ELECTRUM, l, "certificate changed").contains("don't accept"))
    }
}
