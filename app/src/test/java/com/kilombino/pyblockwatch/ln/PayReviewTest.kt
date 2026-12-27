package com.kilombino.pyblockwatch.ln

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The PAY dialog pays what it showed: the review frozen at READ, rechecked right before paying. */
class PayReviewTest {
    private val hashA = "a".repeat(64)
    private val hashB = "b".repeat(64)
    private val payee = "02" + "c".repeat(64)
    private val shown = Lnd.PayReq(payee, hashA, 1_000, "coffee", 3600, 1_700_000_000, msat = 1_000_000)

    @Test fun theSameInvoiceDecodedAgainPasses() {
        assertNull(PayReview.mismatch(shown, shown.copy()))
        // Case in the hash is not a difference.
        assertNull(PayReview.mismatch(shown, shown.copy(hash = hashA.uppercase())))
    }

    @Test fun anotherInvoiceIsRefused() {
        assertNotNull(PayReview.mismatch(shown, shown.copy(hash = hashB)))
        assertNotNull(PayReview.mismatch(shown, shown.copy(sats = 100_000, msat = 100_000_000)))
        // Same sats, a few msat more: still not what was shown.
        assertNotNull(PayReview.mismatch(shown, shown.copy(msat = 1_000_001)))
        assertNotNull(PayReview.mismatch(shown, shown.copy(destination = "03" + "d".repeat(64))))
        assertNotNull(PayReview.mismatch(shown, shown.copy(description = "rent")))
        assertNotNull(PayReview.mismatch(shown, shown.copy(blake2b = false)))
    }

    @Test fun anOfferMustBeTheSameOffer() {
        val offer = shown.copy(hash = "", offer = "lno1qqqq")
        assertNull(PayReview.mismatch(offer, offer.copy(offer = "LNO1QQQQ")))
        assertNotNull(PayReview.mismatch(offer, offer.copy(offer = "lno1zzzz")))
        assertNotNull(PayReview.mismatch(offer, offer.copy(offer = null)))
    }

    @Test fun theKeyIsTheReviewedInvoiceOrOffer() {
        assertEquals(hashA, PayReview("lnbc10u1…", shown, "").key)
        assertEquals("lno1qqqq", PayReview("lno1qqqq", shown.copy(hash = "", offer = "lno1qqqq"), "").key)
    }

    @Test fun theNodeMustBeTheOneThatRead() {
        val n = "02" + "e".repeat(64)
        assertNull(PayReview.nodeMismatch(n, n))
        assertNull(PayReview.nodeMismatch(n, n.uppercase()))
        // Not known when it was read (still starting): any running node.
        assertNull(PayReview.nodeMismatch("", n))
        assertNotNull(PayReview.nodeMismatch(n, "03" + "f".repeat(64)))
        assertNotNull(PayReview.nodeMismatch(n, null))
        assertNotNull(PayReview.nodeMismatch("", ""))
    }

    @Test fun expectedAmount() {
        assertEquals(1_000_000, PayReview.expectedMsat(shown, null))
        // The code's own amount wins over anything typed.
        assertEquals(1_000_000, PayReview.expectedMsat(shown, 5))
        val open = shown.copy(sats = 0, msat = 0)
        assertEquals(2_500_000, PayReview.expectedMsat(open, 2_500))
        assertEquals(0, PayReview.expectedMsat(open, null))
    }

    @Test fun theRetryInvoiceIsTheOneLndNames() {
        val inv = "lni1qqsyqcyq5rqwzqfsqqqqqqqq"
        val msg = "payment failed: no_route; payment hash ab12; retry with this invoice, not the offer: $inv"
        assertEquals(inv, PayReview.retryInvoice(msg))
        // An lni1 earlier in the message (inside the failure's text) is not taken.
        val planted = "payment failed: no_route lni1attacker; payment hash ab12; retry with this invoice, not the offer: $inv"
        assertEquals(inv, PayReview.retryInvoice(planted))
        assertNull(PayReview.retryInvoice("payment failed: no_route lni1attacker"))
        assertNull(PayReview.retryInvoice("retry with this invoice, not the offer: lnbc1xyz"))
    }

    @Test fun theRetryInvoiceMayNotAskForMore() {
        assertNull(PayReview.retryMismatch(1_000_000, 1_000_000))
        assertNull(PayReview.retryMismatch(1_000_000, 999_000))
        assertNotNull(PayReview.retryMismatch(1_000_000, 1_000_001))
        assertNotNull(PayReview.retryMismatch(1_000_000, 0))
    }

    @Test fun aLateReadIsDropped() {
        val g = ReadGate()
        val first = g.next()
        assertTrue(g.current(first))
        // A second READ while the first one is still decoding: only the second counts.
        val second = g.next()
        assertFalse(g.current(first))
        assertTrue(g.current(second))
        // The field changes (paste, scan, typing) while the second decodes: neither counts.
        g.invalidate()
        assertFalse(g.current(second))
    }

    @Test fun anExpiredInvoiceIsNotPaid() {
        // Created at 1 700 000 000, good for an hour.
        assertNull(PayReview.expired(shown, 1_700_000_000 + 3_000))
        // Within the last 10 s it is too late to reach the payee.
        assertEquals(PayReview.EXPIRED, PayReview.expired(shown, 1_700_000_000 + 3_595))
        assertEquals(PayReview.EXPIRED, PayReview.expired(shown, 1_700_000_000 + 4_000))
        // An offer: expiry is its absolute end; 0 is none.
        val offer = shown.copy(hash = "", offer = "lno1qqqq", timestamp = 0, expiry = 0)
        assertNull(PayReview.expired(offer, 2_000_000_000))
        assertNotNull(PayReview.expired(offer.copy(expiry = 1_800_000_000), 1_900_000_000))
        assertNull(PayReview.expired(offer.copy(expiry = 1_800_000_000), 1_700_000_000))
    }

    @Test fun aReviewPaysOnce() {
        val r = PayReview("lnbc10u1…", shown, "")
        assertTrue(r.claim())
        assertFalse(r.claim())
        // A new READ of the same code is a new review: its own single use.
        assertTrue(PayReview("lnbc10u1…", shown, "").claim())
    }

    @Test fun theRefusalsAreShownAsTheyAre() {
        for (m in PayReview.MESSAGES) assertEquals(m, Lnd.payError(LndError(m)))
        assertNotNull(PayReview.mismatch(shown, shown.copy(hash = hashB))?.takeIf { it in PayReview.MESSAGES })
        assertNotNull(PayReview.nodeMismatch("02aa", "03bb")?.takeIf { it in PayReview.MESSAGES })
    }

    @Test fun anInvoiceForAFractionOfASatIsNotOffered() {
        assertNull(PayReview.amountProblem(shown))
        assertNull(PayReview.amountProblem(shown.copy(sats = 0, msat = 0)))
        assertEquals(PayReview.FRACTION, PayReview.amountProblem(shown.copy(msat = 1_000_500)))
        // An offer's amount is shown rounded up and checked again by the node: not refused here.
        assertNull(PayReview.amountProblem(shown.copy(offer = "lno1qq", msat = 1_000_500, sats = 1_001)))
    }

    @Test fun anOfferIsReadWhole() {
        assertEquals("lno1qqabc", PayReview.offerIn("lno1qqabc"))
        assertEquals("lno1qqabcdef", PayReview.offerIn("LNO1QQABC+DEF"))
        // Split over lines: '+', then whitespace.
        assertEquals("lno1qqabcdefgh", PayReview.offerIn("lno1qqabc+\n def+  gh"))
        assertEquals("lno1qqabc", PayReview.offerIn("bitcoin:?lno=lno1qqabc&sp=sp1xyz"))
        assertNull(PayReview.offerIn("lnbc10u1pxyz"))
    }
}
