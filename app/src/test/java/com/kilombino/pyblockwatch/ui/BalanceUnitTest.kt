package com.kilombino.pyblockwatch.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The balance's sats ↔ BTC switch: sats without decimals, BTC with 8, the other unit underneath. */
class BalanceUnitTest {
    private fun s(x: String) = x.replace(' ', ' ')

    @Test fun satsAndBtc() {
        BalanceUnit.set(false)
        assertEquals("12 345" to "sats", BalanceUnit.big(12_345, "sats", "BTC").let { s(it.first) to it.second })
        assertEquals("0.00012345 BTC", BalanceUnit.small(12_345, "sats", "BTC"))
        BalanceUnit.set(true)
        assertEquals("0.00012345" to "BTC", BalanceUnit.big(12_345, "sats", "BTC"))
        assertEquals("12 345 sats", s(BalanceUnit.small(12_345, "sats", "BTC")))
        assertEquals("1.50000000", BalanceUnit.btc(150_000_000))
        BalanceUnit.set(false)
    }

    /** 1.7.4: the coin lists next to the balance (addresses with balance, an address's coins, coin control) follow it. */
    @Test fun listsFollowTheSwitch() {
        val btc = com.kilombino.pyblockwatch.chain.Chain.BLAKE2B; val spam = com.kilombino.pyblockwatch.chain.Chain.SHA256
        BalanceUnit.set(false)
        assertEquals("150 000 sats", s(BalanceUnit.amount(150_000, btc)))
        assertEquals("150 000 poolsats", s(BalanceUnit.amount(150_000, spam)))
        BalanceUnit.set(true)
        assertEquals("0.00150000 BTC", BalanceUnit.amount(150_000, btc))
        assertEquals("0.00150000 Spamcoin", BalanceUnit.amount(150_000, spam))
        BalanceUnit.set(false)
    }
}
