package com.kilombino.pyblockwatch.chain

import com.kilombino.pyblockwatch.crypto.Address

/**
 * The one question every replay check asks, asked one way: is this coin (the same outpoint) unspent on the
 * other chain? A coin that is there is a spend's to lose: a signature without the unified sighash (0x21) moves it
 * on both chains (a Spamcoin sweep, the recovery of coins sent from Spamcoin, a COLDCARD's PSBT on BTC). Missing or
 * already spent there, it can't be replayed.
 *
 * Fail closed: when the other chain can't be asked (server down, wrong chain, a node error) this throws; it never
 * answers "not there" for "don't know". [ElectrumClient.isUnspent] asks an Electrum server by the coin's scripthash
 * and the user's own node with gettxout (no txindex needed).
 */
object OtherChain {
    class Coin(val txid: String, val vout: Int, val value: Long, val script: ByteArray) {
        val outpoint: String get() = "$txid:$vout"
    }

    /** Which of [coins] are unspent on the chain [client] follows (outpoints). Throws when it can't tell. */
    fun unspentOn(client: Lookup, coins: List<Coin>): Set<String> =
        coins.filter { client.isUnspent(Address.electrumScriptHash(it.script), it.txid, it.vout, it.value, it.script) }
            .map { it.outpoint }.toSet()

    /** [unspentOn] with a client of its own on [endpoint], connected and closed here. */
    fun unspentOn(endpoint: NodeEndpoint, pinnedFingerprint: String?, coins: List<Coin>): Set<String> {
        if (coins.isEmpty()) return emptySet()
        val c = ElectrumClient(endpoint, pinnedFingerprint)
        try {
            c.connect()
            return unspentOn(Lookup.of(c), coins)
        } catch (e: Exception) {
            throw IllegalStateException("The other chain's server can't be asked whether these coins are there too " +
                "(${e.message ?: "no answer"}). Nothing was signed; try again later.", e)
        } finally { c.close() }
    }

    /** What the check needs from a client: an Electrum client, or a fake in the tests. */
    fun interface Lookup {
        fun isUnspent(scriptHash: String, txid: String, vout: Int, value: Long, script: ByteArray): Boolean
        companion object {
            fun of(c: ElectrumClient) = Lookup { sh, txid, vout, value, script -> c.isUnspent(sh, txid, vout, value, script) }
        }
    }
}
