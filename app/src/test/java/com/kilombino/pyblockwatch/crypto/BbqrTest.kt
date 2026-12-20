package com.kilombino.pyblockwatch.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BbqrTest {
    /** Our base32 frames come back whole, in any order, and every frame but the last is whole 8-char groups. */
    @Test fun roundTripInAnyOrder() {
        val psbt = ByteArray(2_345) { (it * 31 + 7).toByte() }
        val frames = Bbqr.encode(psbt, maxChars = 300)
        assertTrue(frames.size > 1)
        assertTrue(frames.all { it.length <= 300 && it.startsWith("B$2P") })
        assertTrue(frames.dropLast(1).all { (it.length - 8) % 8 == 0 })
        val d = Bbqr.Decoder()
        for ((k, f) in frames.reversed().withIndex()) assertEquals(k == frames.size - 1, d.receive(f))
        assertEquals(Bbqr.PSBT, d.type)
        assertArrayEquals(psbt, d.data())
    }

    /** A `Z` frame made by Python's zlib with wbits=-10, as COLDCARD writes them. */
    @Test fun readsCompressedFrames() {
        val f = "B\$ZP0100MNQGIYTGMFSWHZ7A4TRONYPF4MLRAFASCYIRKE4XSCKJFFURSWJVOUCUKJLFCVKT27INJUWW2HK5GNZQGQZDMMJVGO33BNFSW2Y3LM3XOB2HE5TROVZ7P4HU6L3PD5PTB4EAYCQOBEGQXD4IRSFI5CMNRNHUQTCKJZEU2S6PZDGMVTWJZXFS6KBMFIXCSLJLV6UKZKVOVGW2W33INRVG42LNNPX6R3HK53U63247GBY5FZBJKOTU3HZROPLOYOLT47GV7MDQ2HRCKS4XFVP3C4WV5I2WXV5N36YHDU7GFVN3O3O7WFZ5P3R5PP362P3Q6DIOCI2HR4OT64PS2TUTGZ6PTW7XB4OS4UVVPL25X5Y7HVXNHN367XL76DYNDYZHJ6PT277R6LK6WN3P366774HR2PTS6X57PX77D46X547X7775M4MPL74I6Y7QA"
        val d = Bbqr.Decoder()
        assertTrue(d.receive(f))
        val want = ByteArray(768) { (it % 256).toByte() }
        assertArrayEquals(want, d.data())
    }

    @Test fun refusesMixedOrForeignFrames() {
        val a = Bbqr.encode(ByteArray(900) { 1 }, maxChars = 200)
        val b = Bbqr.encode(ByteArray(300) { 2 }, maxChars = 200)
        val d = Bbqr.Decoder()
        assertFalse(d.receive(a[0]))
        assertTrue(runCatching { d.receive(b[0]) }.isFailure)
        assertFalse(Bbqr.isFrame("ur:crypto-psbt/abc"))
    }
}
