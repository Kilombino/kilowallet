package com.kilombino.pyblockwatch.roblo

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The bridge the Roblosats client calls (window.AndroidAppRobosats), on Kilowallet's engines. */
class RobloBridgeTest {
    private class FakeHost : RobloBridge.Host {
        val js = LinkedBlockingQueue<String>()
        var clip: String? = null; var screenOn: Boolean? = null; var reloads = 0
        override fun evaluate(js: String) { this.js.add(js) }
        override fun copyToClipboard(text: String) { clip = text }
        override fun share(text: String) {}
        override fun keepScreenOn(on: Boolean) { screenOn = on }
        override fun reload() { reloads++ }
        override fun torStatus() = "ON"
        override fun appVersion() = "1.6.1-roblo"
        override fun recentLogs() = ""
    }
    private class Mem : RobloStore.KeyValues {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }; override fun keys() = m.keys.toSet()
    }
    private val sealer = object : RobloStore.Sealer { override fun seal(plain: String) = "s:$plain"; override fun open(sealed: String) = sealed.removePrefix("s:") }
    private val uuid = "123e4567-e89b-42d3-a456-426614174000"

    private fun bridge(local: Boolean = true, clearnet: Boolean = true): Pair<RobloBridge, FakeHost> {
        val h = FakeHost(); val store = RobloStore(Mem(), sealer)
        if (clearnet) store.set(RobloStore.CLEARNET, "true")
        return RobloBridge(h, store, RobloNet({ null }, { store.clearnet() }, local)) to h
    }

    /** The value the page's promise [uuid] was resolved with (decoded), or null if it was rejected. */
    private fun answer(h: FakeHost): Pair<Boolean, String> {
        val js = h.js.poll(10, TimeUnit.SECONDS) ?: error("no answer")
        val ok = js.contains("onResolvePromise")
        val raw = Regex("'$uuid', '(.*)'\\)$", RegexOption.DOT_MATCHES_ALL).find(js)!!.groupValues[1]
        return ok to decode(raw)
    }
    private fun decode(s: String) = s.replace("\\u003C", "<").replace("\\u003E", ">").replace("\\u0026", "&")
        .replace("\\\"", "\"").replace("\\'", "'").replace("\\n", "\n").replace("\\r", "\r").replace("\\t", "\t").replace("\\\\", "\\")

    @Test fun storageRoundTrip() {
        val (b, h) = bridge()
        b.setEncryptedStorage(uuid, "garage_slots", " {\"x\":1} ")
        assertEquals(true to "garage_slots", answer(h))
        b.getEncryptedStorage(uuid, "garage_slots")
        assertEquals(true to "{\"x\":1}", answer(h))
        b.deleteEncryptedStorage(uuid, "garage_slots"); answer(h)
        b.getEncryptedStorage(uuid, "garage_slots")
        assertEquals(true to "", answer(h))
        b.getEncryptedStorage(uuid, "../../shared_prefs")
        assertFalse(answer(h).first)
    }

    @Test fun aCallWithoutAValidUuidIsIgnored() {
        val (b, h) = bridge()
        b.getEncryptedStorage("x'); alert(1); ('", "garage_slots")
        b.getTorStatus("not-a-uuid")
        assertNull(h.js.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test fun hostInfoAndTorStatus() {
        val (b, h) = bridge(clearnet = true)
        val info = JSONObject(b.hostInfo())
        assertEquals("kilowallet", info.getString("host")); assertEquals("1.6.1-roblo", info.getString("version"))
        assertTrue(info.getBoolean("clearnet"))
        // client kw4: the platform and the wallet functions offered (all four on Android)
        assertEquals("android", info.getString("platform"))
        assertEquals(RobloBridge.WALLET_FEATURES, (0 until info.getJSONArray("features").length()).map { info.getJSONArray("features").getString(it) })
        b.getTorStatus(uuid); assertEquals(true to "ON", answer(h)) // Tor runs in both modes (onion coordinators)
        assertTrue(b.isClearnet())
        val (b2, h2) = bridge(clearnet = false)
        assertFalse(JSONObject(b2.hostInfo()).getBoolean("clearnet"))
        b2.getTorStatus(uuid); assertEquals(true to "ON", answer(h2))
    }

    /** 0.9.11: the page's network mode, in place; only well-formed clearnet host names are kept. */
    @Test fun aHostWithoutLightningListsOnlyItsOnChainFunctions() {
        val store = RobloStore(Mem(), sealer)
        val h = object : RobloBridge.Host by FakeHost() {
            override fun platform() = "ios"
            override fun features() = listOf("walletPay", "walletAddress", "somethingElse")
        }
        val info = JSONObject(RobloBridge(h, store, RobloNet({ null }, { false }, false)).hostInfo())
        assertEquals("ios", info.getString("platform"))
        assertEquals("[\"walletPay\",\"walletAddress\"]", info.getJSONArray("features").toString())
    }

    @Test fun networkModeFromThePage() {
        val (b, _) = bridge(clearnet = false)
        assertFalse(b.isClearnet())
        b.setNetworkMode(true, true, "kilobot.kilombino.com,abc.onion,bad host,evil.com/x")
        assertTrue(b.isClearnet())
        assertTrue(JSONObject(b.hostInfo()).getBoolean("clearnet"))
        b.setNetworkMode(true, false, "")
        assertFalse(b.isClearnet())
    }

    @Test fun clipboardScreenAndRestart() {
        val (b, h) = bridge()
        b.copyToClipboard("lnbc1..."); b.keepScreenOn(true); b.restart()
        assertEquals("lnbc1...", h.clip); assertEquals(true, h.screenOn); assertEquals(1, h.reloads)
        assertEquals("", b.takePendingNavigation())
    }

    /** sendRequest answers {"json": …, "headers": …} as the Roblosats app does. */
    @Test fun requestToTheLabCoordinator() {
        val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        var request = ""
        Thread { server.accept().use { s ->
            val r = s.getInputStream().bufferedReader(); val sb = StringBuilder()
            while (true) { val l = r.readLine() ?: break; sb.append(l).append('\n'); if (l.isEmpty()) break }
            request = sb.toString()
            s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 13\r\nX-Test: 1\r\n\r\n{\"version\":1}".toByteArray())
        } }.apply { isDaemon = true }.start()
        val (b, h) = bridge(local = true)
        b.sendRequest(uuid, "GET", "http://127.0.0.1:${server.localPort}/api/info/", "{\"Authorization\":\"Token abc\"}", "")
        val (ok, body) = answer(h)
        assertTrue(body, ok)
        val o = JSONObject(body)
        assertEquals(1, o.getJSONObject("json").getInt("version"))
        assertEquals("1", o.getJSONObject("headers").getString("x-test"))
        assertTrue(request.contains("Authorization: Token abc"))
        server.close()
    }

    @Test fun aLocalAddressIsRefusedOutsideTheLab() {
        val (b, h) = bridge(local = false)
        b.sendRequest(uuid, "GET", "http://127.0.0.1:1/api/info/", "{}", "")
        val (ok, msg) = answer(h)
        assertFalse(ok); assertTrue(msg.contains("local"))
        b.openWS(uuid, "ws://192.168.0.14:27778/relay")
        assertFalse(answer(h).first)
    }

    /** A tiny WebSocket server: keeps what it receives and answers each text with "echo <text>". */
    private class WsServer {
        val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val got = LinkedBlockingQueue<String>()
        val closedConns = java.util.concurrent.atomic.AtomicInteger(0)
        private var n = 0
        init {
            Thread {
                while (!server.isClosed) {
                    val c = runCatching { server.accept() }.getOrNull() ?: break
                    val id = ++n
                    Thread {
                        runCatching {
                            val inp = c.getInputStream(); val out = c.getOutputStream()
                            val head = StringBuilder()
                            while (!head.endsWith("\r\n\r\n")) head.append(inp.read().toChar())
                            val key = Regex("Sec-WebSocket-Key: (.*)\r\n", RegexOption.IGNORE_CASE).find(head)!!.groupValues[1].trim()
                            val accept = java.util.Base64.getEncoder().encodeToString(
                                java.security.MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                            out.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray())
                            out.flush()
                            while (true) {
                                val b0 = inp.read(); if (b0 < 0) break
                                val b1 = inp.read(); var len = b1 and 0x7f
                                if (len == 126) len = (inp.read() shl 8) or inp.read()
                                val mask = ByteArray(4) { inp.read().toByte() }
                                val data = ByteArray(len) { i -> (inp.read() xor mask[i % 4].toInt()).toByte() }
                                when (b0 and 0x0f) {
                                    1 -> { got.add("$id:" + String(data)); val e = "echo ${String(data)}".toByteArray()
                                        synchronized(out) { out.write(byteArrayOf(0x81.toByte(), e.size.toByte())); out.write(e); out.flush() } }
                                    8 -> break
                                }
                            }
                        }
                        closedConns.incrementAndGet(); runCatching { c.close() }
                    }.start()
                }
            }.start()
        }
        val url get() = "ws://127.0.0.1:${server.localPort}/relay"
    }

    /**
     * 1.8.10: the page's WebSocket protocol since Roblosats 0.9.19: one socket per connection id,
     * messages and closes reported with that id, a two-argument sendWsMessage answered at once, and
     * closeWS. (Kilombino TG 20293: with the old per-URL bridge the Garage Key's CONTINUE did nothing
     * and deleting the Garage Key turned the page white.)
     */
    @Test fun webSocketsPerConnectionId() {
        val srv = WsServer()
        val (b, h) = bridge()
        val a = "123e4567-e89b-42d3-a456-426614174001"; val c = "123e4567-e89b-42d3-a456-426614174002"
        b.openWS(a, srv.url); b.openWS(c, srv.url)
        // both open, each resolved with its own id
        val opened = listOf(h.js.poll(10, TimeUnit.SECONDS), h.js.poll(10, TimeUnit.SECONDS))
        assertTrue(opened.any { it!!.contains("onResolvePromise('$a'") }); assertTrue(opened.any { it!!.contains("onResolvePromise('$c'") })
        // two arguments, answered at once; each answer comes back under its own id
        assertTrue(b.sendWsMessage(a, "to-a")); assertTrue(b.sendWsMessage(c, "to-c"))
        val got = setOf(srv.got.poll(10, TimeUnit.SECONDS), srv.got.poll(10, TimeUnit.SECONDS)).map { it!!.substringAfter(':') }.toSet()
        assertEquals(setOf("to-a", "to-c"), got)
        val echoes = listOf(h.js.poll(10, TimeUnit.SECONDS)!!, h.js.poll(10, TimeUnit.SECONDS)!!)
        assertTrue(echoes.contains("window.AndroidRobosats && window.AndroidRobosats.onWSMessage('$a', 'echo to-a')"))
        assertTrue(echoes.contains("window.AndroidRobosats && window.AndroidRobosats.onWSMessage('$c', 'echo to-c')"))
        // closeWS closes only that one; nothing is reported to the page for it
        b.closeWS(a)
        assertFalse(b.sendWsMessage(a, "late"))
        assertTrue(b.sendWsMessage(c, "still"))
        assertEquals("still", srv.got.poll(10, TimeUnit.SECONDS)!!.substringAfter(':'))
        assertEquals("window.AndroidRobosats && window.AndroidRobosats.onWSMessage('$c', 'echo still')", h.js.poll(10, TimeUnit.SECONDS))
        assertNull(h.js.poll(1, TimeUnit.SECONDS))
        // unknown or malformed ids: false / ignored
        assertFalse(b.sendWsMessage("123e4567-e89b-42d3-a456-426614174009", "x"))
        assertFalse(b.sendWsMessage("not-a-uuid');alert(1);//", "x"))
        b.closeWS("nope"); b.openWS("nope", srv.url)
        assertNull(h.js.poll(1, TimeUnit.SECONDS))
        // the server closing c is reported with c's id
        b.close(); srv.server.close()
    }

    @Test fun badHeadersAreRefused() {
        val (b, h) = bridge()
        b.sendRequest(uuid, "GET", "http://127.0.0.1:1/", "not json", "")
        assertFalse(answer(h).first)
    }

    @Test fun encodingForJavaScriptCannotBreakOut() {
        val evil = "a'b\"c\\d\ne</script><img src=x onerror=alert(1)>& \u0000"
        val enc = RobloBridge.encodeForJavaScript(evil)
        assertFalse(enc.contains("'") && !enc.contains("\\'"))
        assertFalse(enc.contains("<")); assertFalse(enc.contains(">")); assertFalse(enc.contains("\n")); assertFalse(enc.contains(" ")); assertFalse(enc.contains("\u0000"))
        // Every quote is escaped: nothing ends the '…' literal early.
        assertFalse(Regex("(?<!\\\\)'").containsMatchIn(enc))
    }

    @Test fun answersWrapLikeTheApp() {
        assertEquals("{\"json\":{\"a\":1}, \"headers\": {}}", RobloBridge.wrapJson("{\"a\":1}", emptyMap()))
        assertEquals("{\"json\":null, \"headers\": {}}", RobloBridge.wrapJson("", emptyMap()))
        // An HTML error page (a proxy's 502) becomes a string, not broken JSON.
        val html = JSONObject(RobloBridge.wrapJson("<html>502</html>", emptyMap()))
        assertEquals("<html>502</html>", html.getString("json"))
        assertTrue(RobloBridge.validUuid(uuid)); assertFalse(RobloBridge.validUuid("$uuid'"))
        assertEquals(mapOf("A" to "1"), RobloBridge.parseHeaders("{\"A\":\"1\"}")); assertNull(RobloBridge.parseHeaders("[1"))
    }

    @Test fun afterCloseNothingIsAnswered() {
        val (b, h) = bridge()
        b.close()
        b.getEncryptedStorage(uuid, "garage_slots")
        b.sendRequest(uuid, "GET", "http://127.0.0.1:1/", "{}", "")
        assertNull(h.js.poll(300, TimeUnit.MILLISECONDS))
    }
}
