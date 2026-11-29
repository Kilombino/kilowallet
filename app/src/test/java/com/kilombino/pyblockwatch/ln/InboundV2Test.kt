package com.kilombino.pyblockwatch.ln

import org.junit.Assert.assertEquals
import org.junit.Test

/** The LSP's v2 signed request and its order statuses (kilo-lsp guards.js / test/guards.test.js). */
class InboundV2Test {
    private val pk = "02" + "ab".repeat(32)

    @Test fun v2MessageAsTheServiceChecksIt() {
        // The app's request: a private channel paid over Lightning, no refund address.
        assertEquals("kilowallet-lsp:v2:$pk:2000000:100:0:lightning:-", Inbound.v2Message(pk, 2_000_000, 100))
        // A refund address only counts on-chain, as the hex SHA-256 of the text sent.
        assertEquals("kilowallet-lsp:v2:$pk:2000000:100:0:lightning:-", Inbound.v2Message(pk, 2_000_000, 100, refundAddress = "bc1qxyz"))
        assertEquals("kilowallet-lsp:v2:$pk:5000000:7:1:onchain:" +
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Inbound.v2Message(pk, 5_000_000, 7, true, "onchain", "abc"))
    }

    @Test fun needsOperatorEndsTheWait() {
        assertEquals(Inbound.Phase.OPERATOR, Inbound.phase("needs_operator"))
        assertEquals(Inbound.Phase.OPENED, Inbound.phase("opening"))
        assertEquals(Inbound.Phase.OPENED, Inbound.phase("open"))
        assertEquals(Inbound.Phase.FAILED, Inbound.phase("failed"))
        assertEquals(Inbound.Phase.EXPIRED, Inbound.phase("expired"))
        for (s in listOf("waiting_payment", "paid", "confirming", "unconfirmed", "something_new")) assertEquals(Inbound.Phase.IN_PROGRESS, Inbound.phase(s))
    }
}
