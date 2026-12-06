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
}
