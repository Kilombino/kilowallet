package com.kilombino.pyblockwatch.chain

/**
 * "Your node" in one field: whatever the user pastes or scans (`ssl://host:50002`,
 * `tcp://x.onion:50001`, `host:50002:s`, `http://user:pass@node.local:8332`, `https://…`,
 * `host:port`) is read here and told apart: an Electrum server (Fulcrum, Electrs, Frigate…)
 * or the node's own RPC (Bitcoin Knots). Pure Kotlin, no network: the UI tries the address
 * afterwards and [explain] turns what went wrong into plain words with the likely cause.
 */
object NodeAddress {
    enum class Kind { ELECTRUM, RPC, UNKNOWN }

    /**
     * [kind] UNKNOWN: a bare host:port on a port that says nothing; the UI tries both.
     * [note]: something worth telling the user about how the address was read (an RPC
     * address that really is Fulcrum's, a plain tcp:// to a public host…).
     */
    data class Parsed(
        val kind: Kind,
        val host: String,
        val port: Int,
        val user: String = "",
        val pass: String = "",
        /** For RPC: https (StartOS at home) instead of http. */
        val tls: Boolean = false,
        val note: String? = null,
    ) {
        val isOnion: Boolean get() = host.lowercase().endsWith(".onion")
        /** For RPC: the URL [RpcConn.parse] takes. */
        val rpcUrl: String get() = "${if (tls) "https" else "http"}://${if (host.contains(':')) "[$host]" else host}:$port/"
    }

    class BadAddress(message: String) : IllegalArgumentException(message)

    /** Electrum servers' usual ports: Fulcrum/Electrs 50001 plain and 50002 SSL, testnets, Kilombino's 17717, Electrs Pruned on Umbrel (Paul's 50201, Kilombino's 50601). */
    val ELECTRUM_PORTS = setOf(50001, 50002, 50011, 50012, 51001, 51002, 60001, 60002, 40001, 40002, 17717, 50201, 50601)
    /** Bitcoin Core / Knots RPC ports: mainnet, testnet3, testnet4, signet, regtest. */
    val RPC_PORTS = setOf(8332, 18332, 48332, 38332, 18443)

    private val ONION = Regex("^([a-z2-7]*)\\.onion$")

    /** Reads [text]; throws [BadAddress] with a plain reason when it can't be a node address. */
    fun parse(text: String): Parsed {
        var t = text.trim().trim('"', '\'', '<', '>')
        if (t.isEmpty()) throw BadAddress("Paste or scan your node's address first.")
        if (t.any { it.isWhitespace() }) throw BadAddress("The address has spaces in it: copy it again, all in one piece.")
        // Electrum's own server strings: host:port:s (SSL) or host:port:t (plain).
        Regex("^(.+):(\\d{1,5}):([st])$", RegexOption.IGNORE_CASE).find(t)?.let { m ->
            t = (if (m.groupValues[3].equals("s", true)) "ssl://" else "tcp://") + m.groupValues[1] + ":" + m.groupValues[2]
        }
        val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://").find(t)?.groupValues?.get(1)?.lowercase()
        val rest = if (scheme != null) t.substring(scheme.length + 3) else t
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val userInfo = if (authority.contains('@')) authority.substringBeforeLast('@') else ""
        val hostPort = authority.substringAfterLast('@')
        val (rawHost, rawPort) = splitHostPort(hostPort)
        val host = rawHost.lowercase()
        if (host.isEmpty()) throw BadAddress("There is no host name or IP in that address.")
        checkHost(host)
        val port = rawPort?.let { p -> p.toIntOrNull()?.takeIf { it in 1..65535 }
            ?: throw BadAddress("The port \"$p\" is not a number from 1 to 65535.") }
        val (user, pass) = userInfo.split(":", limit = 2).let {
            dec(it.getOrNull(0) ?: "") to dec(it.getOrNull(1) ?: "")
        }

        return when (scheme) {
            "ssl", "tls", "electrum", "electrums" -> electrum(host, port ?: 50002, scheme)
            "tcp" -> electrum(host, port ?: 50001, scheme)
            "http", "https", "btcrpc", "bitcoin-rpc", "rpc" -> {
                val p = port ?: 8332
                if (p in ELECTRUM_PORTS && user.isEmpty()) {
                    // A Fulcrum address with http:// in front (or pasted into the RPC field):
                    // an Electrum server does not speak HTTP. Read it as what it is.
                    Parsed(Kind.ELECTRUM, host, p, note = "Port $p is an Electrum server's (Fulcrum, Electrs), not the node's RPC: " +
                        "it is used as an Electrum server, without http://.")
                } else Parsed(Kind.RPC, host, p, user, pass, tls = scheme == "https")
            }
            null -> when {
                userInfo.isNotEmpty() -> Parsed(Kind.RPC, host, port ?: 8332, user, pass)
                port == null -> throw BadAddress("Add the port after a colon, e.g. $host:50002 (Fulcrum) or $host:8332 (the node's RPC).")
                port in ELECTRUM_PORTS -> electrum(host, port, null)
                port in RPC_PORTS -> Parsed(Kind.RPC, host, port)
                else -> Parsed(Kind.UNKNOWN, host, port)
            }
            else -> throw BadAddress("\"$scheme://\" is not a node address. Use ssl:// or tcp:// (Fulcrum), or http(s):// (the node's RPC).")
        }
    }

    private fun electrum(host: String, port: Int, scheme: String?): Parsed {
        val note = when {
            port in RPC_PORTS -> throw BadAddress("Port $port is the node's RPC, not an Electrum server: use http://$host:$port with the RPC user and password, or Fulcrum's port (usually 50001 or 50002).")
            scheme == "tcp" && !RpcConn.localOrOnion(host) ->
                "Plain tcp:// only works on your own network or a .onion: to this host the app connects with SSL (Fulcrum's SSL port is usually 50002)."
            else -> null
        }
        return Parsed(Kind.ELECTRUM, host, port, note = note)
    }

    private fun splitHostPort(s: String): Pair<String, String?> {
        if (s.startsWith("[")) {   // [ipv6]:port
            val end = s.indexOf(']')
            if (end < 0) throw BadAddress("The IPv6 address is missing its closing ].")
            val after = s.substring(end + 1)
            return s.substring(1, end) to after.removePrefix(":").ifEmpty { null }
        }
        if (s.count { it == ':' } > 1) return s to null   // a bare IPv6 address, no port
        return if (s.contains(':')) s.substringBefore(':') to s.substringAfter(':').ifEmpty { null } else s to null
    }

    private fun checkHost(host: String) {
        ONION.find(host)?.let { m ->
            val n = m.groupValues[1].length
            if (n != 56) throw BadAddress("This .onion address is not complete: it should have 56 letters and digits before .onion and it has $n. Copy it again.")
            return
        }
        if (host.endsWith(".onion")) throw BadAddress("This .onion address has characters an onion can't have (only a–z and 2–7). Copy it again.")
        if (host.contains(':')) return   // IPv6
        if (!Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*\\.?$").matches(host))
            throw BadAddress("\"$host\" is not a host name or IP: check for a typo.")
    }

    private fun unresolved(m: String) = m.contains("unknownhost") || m.contains("unable to resolve") || m.contains("could not resolve") ||
        m.contains("no address associated") || m.contains("nodename nor servname") || m.contains("name or service not known") ||
        m.contains("temporary failure in name resolution")

    private fun dec(s: String) = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /**
     * What went wrong, in plain words with the likely cause. [raw]: the error message as the
     * Electrum or RPC client threw it; [kind]: what was being tried. (The desktop says the
     * Android-only sentences its own way: desktop i18n/desktop-en.json.)
     */
    fun explain(kind: Kind, p: Parsed, raw: String?): String {
        val m = (raw ?: "").lowercase()
        val where = "${p.host}:${p.port}"
        return when {
            m.contains("certificate changed") || m.contains("has changed") ->
                "The server's certificate is not the one trusted before. If you didn't change anything on the node, don't accept it."
            p.isOnion && (m.contains("tor is not running") || m.contains("turn on tor")) ->
                "A .onion needs Tor, and the app's own Tor has not started yet. Wait a minute and try again (no Orbot needed)."
            kind == Kind.RPC && (m.contains("refused the rpc login") || m.contains("401") || m.contains("403")) ->
                "The node said no to the user or the password. Copy them again from the node (on StartOS, its Generate RPC User Credentials action; on Umbrel, the node's Connect screen)."
            kind == Kind.RPC && (m.contains("method not found") || m.contains("disablewallet") || m.contains("wallet is disabled") || m.contains("wallet off")) ->
                "The node answers, but its wallet feature is off, and Kilowallet needs it for a watch-only wallet (public keys only). Turn the wallet on in the node's settings and restart it."
            kind == Kind.RPC && m.contains("not a bitcoin node's rpc") ->
                "Something answered at $where, but it is not the node's RPC. If it is Fulcrum's address (port 50001 or 50002), paste it as it is, without http://."
            kind == Kind.RPC && m.contains("no http answer") ->
                "$where did not answer like the node's RPC: it may be Fulcrum's port. Fulcrum's address goes in as it is (ssl:// or tcp://, no user or password)."
            kind == Kind.ELECTRUM && (m.contains("http/1") || m.contains("unexpected response") || m.contains("jsonexception") || m.contains("a json")) ->
                "$where answered like a web server, not an Electrum server: it may be the node's RPC port. For RPC use http(s)://$where with the user and password."
            m.contains("not on the blake2b chain") || m.contains("not on blake2b") ->
                "This node is not on Bitcoin BLAKE2b (it follows the old SHA-256 chain). Kilowallet needs a node with BLAKE2b (Bitcoin Knots with BLAKE2b)."
            p.isOnion && (m.contains("refused") || m.contains("nothing answers on port")) ->
                "The .onion was reached, but nothing answers on port ${p.port}. The port is probably wrong: Fulcrum usually 50001, the node's RPC 8332. Copy the whole address again."
            p.isOnion && (m.contains("timed out") || m.contains("timeout") || m.contains("ttl expired") || m.contains("host unreachable") || m.contains("general failure")) ->
                "The .onion did not answer. Check it is copied whole and that the node is on; a .onion can take a minute the first time. If Orbot or a VPN is on, try with it off: Tor inside Tor often fails."
            unresolved(m) && p.host.trimEnd('.').endsWith(".local") ->
                "Android often can't resolve .local names: use the node's IP address (e.g. 192.168.1.20) instead. The phone must be on the same Wi-Fi as the node."
            unresolved(m) ->
                "The name ${p.host} doesn't exist from this phone. A .local name only works at home on the same Wi-Fi; from outside use the .onion address."
            m.contains("refused") ->
                "${p.host} answers, but nothing listens on port ${p.port}. Check the port (Fulcrum: 50002 with SSL, 50001 plain; the node's RPC: 8332)."
            m.contains("could not establish tls") || m.contains("handshake") || m.contains("ssl") ->
                "$where does not speak SSL. If it is Fulcrum's plain port (50001), it only works at home or through a .onion; from elsewhere use its SSL port (usually 50002)."
            ElectrumClient.isLocal(p.host) && (m.contains("timed out") || m.contains("timeout") || m.contains("unreachable") || m.contains("no route")) ->
                "$where did not answer in time. Is the node on, and is this phone on the same Wi-Fi? If Orbot's VPN (or another VPN) is on, turn it off: it can block the way to your home network."
            m.contains("timed out") || m.contains("timeout") || m.contains("unreachable") ->
                "$where did not answer in time. Is the node on, and is this phone on the same network (a .local or 192.168… address only works at home)?"
            raw.isNullOrBlank() -> "$where did not answer."
            else -> "$where: $raw"
        }
    }
}
