package com.kilombino.pyblockwatch.ln

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Issue #7: invoices and offers handed over by the wallet must be the node's string, character for
 * character, and a damaged one must never be handed over. The strings here have the long runs of
 * 'q' (zero bits) the report found: a BOLT 11 feature field with option_blake2b (bit 512) and an
 * offer with a long zero run.
 */
class PayCodeTest {
    private val charset = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"

    private fun polymod(v: IntArray): Int {
        val gen = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        var chk = 1
        for (x in v) {
            val b = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor x
            for (i in 0 until 5) if ((b ushr i) and 1 == 1) chk = chk xor gen[i]
        }
        return chk
    }

    /** A bech32 string (no length limit, as BOLT 11 uses it) of [hrp] and the 5-bit [data]. */
    private fun bech32(hrp: String, data: List<Int>): String {
        val exp = hrp.map { it.code ushr 5 } + 0 + hrp.map { it.code and 31 }
        val mod = polymod((exp + data + List(6) { 0 }).toIntArray()) xor 1
        val chk = List(6) { i -> (mod ushr (5 * (5 - i))) and 31 }
        return hrp + "1" + (data + chk).joinToString("") { charset[it].toString() }
    }

    private fun field(type: Char, data: List<Int>) = listOf(charset.indexOf(type), data.size / 32, data.size % 32) + data

    /** A feature vector as BOLT 11's `9` field: the fewest 5-bit groups that hold the highest bit. */
    private fun features(vararg bits: Int): List<Int> {
        val n = bits.max() / 5 + 1
        val g = IntArray(n)
        for (b in bits) g[n - 1 - b / 5] = g[n - 1 - b / 5] or (1 shl (b % 5))
        return g.toList()
    }

    private fun bytesTo5(b: ByteArray): List<Int> {
        val out = ArrayList<Int>(); var acc = 0; var bits = 0
        for (x in b) {
            acc = (acc shl 8) or (x.toInt() and 0xff); bits += 8
            while (bits >= 5) { bits -= 5; out += (acc ushr bits) and 31 }
            acc = acc and ((1 shl bits) - 1)
        }
        if (bits > 0) out += (acc shl (5 - bits)) and 31
        return out
    }

    /**
     * An invoice laid out as the wallet's engine makes them: payment hash, description, the
     * features (var_onion 8, payment_addr 14, basic_mpp 17, route_blinding 25, option_blake2b 512)
     * and payment secret, a signature (made up: only the layout and the checksum are checked here).
     */
    private val invoice: String by lazy {
        val rnd = java.util.Random(7)
        val ts = List(7) { rnd.nextInt(32) }
        val f = features(8, 14, 17, 25, 512)
        val data = ts + field('p', List(52) { rnd.nextInt(32) }) + field('d', bytesTo5("coffee".toByteArray())) +
            field('9', f) + field('s', List(52) { rnd.nextInt(32) }) + List(104) { rnd.nextInt(32) }
        bech32("lnbc200u", data)
    }

    private val qRun = Regex("q{90,}")

    @Test fun theInvoiceHasTheReportedRunOfZeros() {
        // "9r8y" + 96 × q + "pqysgq": the feature field of the report, as it was before the 2 extra q's.
        val f = Regex("9r8y(q+)pqysgq").find(invoice)
        assertNotNull(invoice, f)
        assertEquals(96, f!!.groupValues[1].length)
        assertNull(PayCode.problem(invoice))
        assertEquals(PayCode.Kind.BOLT11, PayCode.kind(invoice))
    }

    @Test fun whatIsCopiedIsTheInvoiceItself() {
        val copied = PayCode.forClipboard(invoice)
        assertEquals(invoice, copied)
        assertArrayEquals(invoice.toByteArray(Charsets.UTF_8), copied!!.toByteArray(Charsets.UTF_8))
        // What the clipboard is given (Compose's AnnotatedString, plain): the same characters.
        assertEquals(invoice, androidx.compose.ui.text.AnnotatedString(copied).text)
        // The same for the offer, and for the upper case the QR carries.
        assertEquals(offerWithZeros, PayCode.forClipboard(offerWithZeros))
        assertNull(PayCode.problem(invoice.uppercase()))
    }

    @Test fun twoMoreQsInTheRunAreRefused() {
        val run = qRun.find(invoice)!!
        // The reported damage: the run 2 longer (98 × q); and every other small change of it.
        for (k in listOf(1, 2, 3, 5)) {
            val longer = invoice.replaceRange(run.range.first, run.range.first, "q".repeat(k))
            assertEquals("+$k q", PayCode.Problem.CHECKSUM, PayCode.problem(longer))
            assertNull(PayCode.forClipboard(longer))
            val shorter = invoice.removeRange(run.range.first, run.range.first + k)
            assertEquals("-$k q", PayCode.Problem.CHECKSUM, PayCode.problem(shorter))
        }
        val p = PayCode.problem(invoice.replaceRange(run.range.first, run.range.first, "qq"))!!
        assertEquals("This invoice is damaged (its checksum doesn't match): nobody could pay it, so it was not copied or shown. Create a new one.",
            PayCode.copyMessage(p, PayCode.Kind.BOLT11))
    }

    @Test fun aValidChecksumOverFieldsThatDontAddUpIsRefusedToo() {
        // What an encoder writing more feature groups than its length says would make: the
        // checksum is right, the layout is not.
        val rnd = java.util.Random(7)
        val f = features(8, 14, 17, 25, 512)
        val bad = List(7) { rnd.nextInt(32) } + listOf(charset.indexOf('9'), f.size / 32, f.size % 32) + listOf(0, 0) + f +
            List(104) { rnd.nextInt(32) }
        assertEquals(PayCode.Problem.LAYOUT, PayCode.problem(bech32("lnbc200u", bad)))
    }

    @Test fun lndsOwnVectorsPass() {
        // zpay32's test vectors (valid ones), the last with a run of zero feature groups (bit 99).
        listOf(
            "lnbc20m1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypqdpl2pkx2ctnv5sxxmmwwd5kgetjypeh2ursdae8g6twvus8g6rfwvs8qun0dfjkxaqtq2v93xxer9vczq8v93xxeqv72xr42ca60022jqu6fu73n453tmnr0ukc0pl0t23w7eavtensjz0j2wcu7nkxhfdgp9y37welajh5kw34mq7m4xuay0a72cwec8qwgqt5vqht",
            "lnbc25m1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypqdq5vdhkven9v5sxyetpdeessp5zyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zyg3zygs9q5sqqqqqqqqqqqqqqqpqsq67gye39hfg3zd8rgc80k32tvy9xk2xunwm5lzexnvpx6fd77en8qaq424dxgt56cag2dpt359k3ssyhetktkpqh24jqnjyw6uqd08sgptq44qu",
        ).forEach { assertNull(it, PayCode.problem(it)) }
    }

    @Test fun theBoltTwelveVectors() {
        // BOLT 12's offers-test.json (bolts repo, as in the engine's source): valid ones pass…
        listOf(
            "lno1zcss9mk8y3wkklfvevcrszlmu23kfrxh49px20665dqwmn4p72pksese",
            "lno1pgx9getnwss8vetrw3hhyucs5ypjgef743p5fzqq9nqxh0ah7y87rzv3ud0eleps9kl2d5348hq2k8qzqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgqpqqqqqqqqqqqqqqqqqqqqqqqqqqqzqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqqzq3zyg3zyg3zyg3vggzamrjghtt05kvkvpcp0a79gmy3nt6jsn98ad2xs8de6sl9qmgvcvs",
            "lno1pgx9getnwss8vetrw3hhyucsl5qj5qeyv5l2cs6y3qqzesrth7mlzrlp3xg7xhulusczm04x6g6nms9trspqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqqsqqqqqqqqqqqqqqqqqqqqqqqqqqpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqsqpqg3zyg3zyg3zygpqqqqzqqqqgqqxqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqqgqqqqqqqqqqqqqqqqqqqqqqqqqqqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgqqsg3zyg3zyg3zygtzzqhwcuj966ma9n9nqwqtl032xeyv6755yeflt235pmww58egx6rxry",
            // format-string-test.json: upper case, and parts joined with '+' (and whitespace).
            "lno1pqps7sjqpgtyzm3qv4uxzmtsd3jjqer9wd3hy6tsw35k7msjzfpy7nz5yqcnygrfdej82um5wf5k2uckyypwa3eyt44h6txtxquqh7lz5djge4afgfjn7k4rgrkuag0jsd5xvxg",
            "LNO1PQPS7SJQPGTYZM3QV4UXZMTSD3JJQER9WD3HY6TSW35K7MSJZFPY7NZ5YQCNYGRFDEJ82UM5WF5K2UCKYYPWA3EYT44H6TXTXQUQH7LZ5DJGE4AFGFJN7K4RGRKUAG0JSD5XVXG",
            "lno1pqps7sjqpgt+yzm3qv4uxzmtsd3jjqer9wd3hy6tsw3+5k7msjzfpy7nz5yqcn+ygrfdej82um5wf5k2uckyypwa3eyt44h6txtxquqh7lz5djge4afgfjn7k4rgrkuag0jsd+5xvxg",
            "LNO1PQPS7SJQPGT+ YZM3QV4UXZMTSD3JJQER9WD3HY6TSW3+  5K7MSJZFPY7NZ5YQCN+\nYGRFDEJ82UM5WF5K2UCKYYPWA3EYT44H6TXTXQUQH7LZ5DJGE4AFGFJN7K4RGRKUAG0JSD+\r\n 5XVXG",
        ).forEach { assertNull(it.take(30), PayCode.problem(it)) }
        // …and a broken TLV stream doesn't.
        mapOf(
            "lno1zcssyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszpgz5znzfgdzs" to PayCode.Problem.TLV, // fields out of order
            "lno1pt7s" to PayCode.Problem.TLV,  // truncated in length
            "lno1pgpq" to PayCode.Problem.TLV,  // truncated after length
            "lno1pgpyz" to PayCode.Problem.TLV, // truncated in description
            "LnO1PqPs7sJqPgTyZm3qV4UxZmTsD3JjQeR9Wd3hY6TsW35k7mSjZfPy7nZ5YqCnYgRfDeJ82uM5Wf5k2uCkYyPwA3EyT44h6tXtXqUqH7Lz5dJgE4AfGfJn7k4rGrKuAg0jSd5xVxG" to PayCode.Problem.CHARACTERS,
            "lno1pqps7sjqpgtyzm3qv4uxzmtsd3jjqer9wd3hy6tsw35k7msjzfpy7nz5yqcnygrfdej82um5wf5k2uckyypwa3eyt44h6txtxquqh7lz5djge4afgfjn7k4rgrkuag0jsd5xvxg+" to PayCode.Problem.CHARACTERS,
            "lno1pqps7sjqpgtyzm3qv4uxzmtsd3jjqer9wd3hy6tsw35k7msjzfpy7nz5yqcnygrfdej82um5wf5k2uckyypwa3eyt44h6txtxquqh7lz5djge4afgfjn7k4rgrkuag0jsd5xvxg+ " to PayCode.Problem.CHARACTERS,
            "ln++o1pqps7sjqpgtyzm3qv4uxzmtsd3jjqer9wd3hy6tsw35k7msjzfpy7nz5yqcnygrfdej82um5wf5k2uckyypwa3eyt44h6txtxquqh7lz5djge4afgfjn7k4rgrkuag0jsd5xvxg" to PayCode.Problem.CHARACTERS,
        ).forEach { (s, p) -> assertEquals(s, p, PayCode.problem(s)) }
    }

    /** An offer with a long run of zeros: description, 60 bytes of zero metadata, issuer_id. */
    private val offerWithZeros: String by lazy {
        fun tlv(type: Int, v: ByteArray) = byteArrayOf(type.toByte(), v.size.toByte()) + v
        val key = ByteArray(33) { (it * 7 + 2).toByte() }.also { it[0] = 2 }
        val stream = tlv(4, ByteArray(60)) + tlv(10, "zaragueles".toByteArray()) + tlv(22, key)
        "lno1" + bytesTo5(stream).joinToString("") { charset[it].toString() }
    }

    @Test fun anOfferWithCharactersAddedToItsRunOfZerosIsRefused() {
        assertNull(PayCode.problem(offerWithZeros))
        val run = Regex("q{50,}").find(offerWithZeros)!!
        for (k in 1..8) {
            val longer = offerWithZeros.replaceRange(run.range.first, run.range.first, "q".repeat(k))
            val p = PayCode.problem(longer)
            assertNotNull("+$k q", p)
            assert(p == PayCode.Problem.BITS || p == PayCode.Problem.TLV) { "+$k q: $p" }
            assertNull(PayCode.forClipboard(longer))
        }
    }

    @Test fun theReportedOfferShapeIsCaught() {
        // The report: 659 characters after lno1 leave 7 bits over. Whatever they hold, that can't
        // be turned back into bytes.
        val d = offerWithZeros.removePrefix("lno1")
        val padded = "lno1" + (d + "q".repeat(659)).take(659)
        assertEquals(7, 659 * 5 % 8)
        assertEquals(PayCode.Problem.BITS, PayCode.problem(padded))
        assertEquals("This offer is damaged (its characters don't turn back into bytes): it can't be paid. Ask for it again, copied straight from the wallet that made it.",
            PayCode.payMessage(PayCode.Problem.BITS, PayCode.Kind.BOLT12))
    }

    @Test fun ourEncoderNeverLeavesFiveBitsOver() {
        // The engine's offer encoder (bolt12.Encode: ConvertBits 8→5 with padding, as bytesTo5
        // here): for every payload length, fewer than 5 padding bits, all zero, so every offer it
        // makes reads back. 7 bits over, as in the report, can't come out of it.
        for (len in 0..250) {
            val stream = byteArrayOf(4, len.toByte()) + ByteArray(len)
            val chars = bytesTo5(stream)
            val pad = chars.size * 5 - stream.size * 8
            assert(pad in 0..4) { "$len: $pad" }
            assertNull("$len bytes", PayCode.problem("lno1" + chars.joinToString("") { charset[it].toString() }))
        }
    }

    @Test fun otherTextIsLeftAlone() {
        listOf("bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", "ark1qqq", "a".repeat(64), "lnurl1dp68gurn8ghj7", "kilombino@zap.kilombino.com", "")
            .forEach { assertNull(it, PayCode.problem(it)); assertEquals(it, PayCode.forClipboard(it)) }
    }

    @Test fun theQrCarriesTheSameCharacters() {
        // The QR the screens draw (upper case: alphanumeric mode), read back as a scanner does.
        for (s in listOf(invoice, offerWithZeros)) {
            val m = com.google.zxing.qrcode.QRCodeWriter().encode(s.uppercase(), com.google.zxing.BarcodeFormat.QR_CODE, 512, 512)
            val px = IntArray(512 * 512) { i -> if (m.get(i % 512, i / 512)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
            val bmp = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(512, 512, px)))
            val read = com.google.zxing.qrcode.QRCodeReader().decode(bmp).text
            assertEquals(s.uppercase(), read)
            assertEquals(s, read.lowercase())
            assertNull(PayCode.problem(read))
        }
    }
}
