package com.kilombino.pyblockwatch.crypto

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * BBQr (Better Bitcoin QR, bbqr.org), the animated QR that COLDCARD Q reads and writes. Each
 * frame is `B$` + encoding + file type + total frames (2 base36 digits) + this frame's index
 * (2 base36 digits, from 0) + data:
 *  - encoding `H` hex, `2` base32 (RFC 4648, no padding), `Z` raw deflate (zlib wbits -10) then base32;
 *  - file type `P` PSBT, `T` transaction, `U` text, `J` JSON, `C` CBOR.
 * Every frame but the last carries a whole number of 8-character base32 groups (2-character
 * hex), so the frames' data joins back without padding.
 *
 * We write `2` (base32, no compression): Java's deflater can't promise the 1 KB window that `Z`
 * readers allocate. We read all three.
 */
object Bbqr {
    const val PSBT = 'P'
    const val TX = 'T'

    private const val B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun base32(data: ByteArray): String {
        val sb = StringBuilder((data.size * 8 + 4) / 5)
        var buffer = 0; var bits = 0
        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff); bits += 8
            while (bits >= 5) { sb.append(B32[(buffer shr (bits - 5)) and 31]); bits -= 5 }
        }
        if (bits > 0) sb.append(B32[(buffer shl (5 - bits)) and 31])
        return sb.toString()
    }

    fun unbase32(s: String): ByteArray {
        val out = ByteArrayOutputStream(s.length * 5 / 8)
        var buffer = 0; var bits = 0
        for (c in s.trimEnd('=')) {
            val v = B32.indexOf(c.uppercaseChar())
            require(v >= 0) { "Not base32." }
            buffer = (buffer shl 5) or v; bits += 5
            if (bits >= 8) { out.write((buffer shr (bits - 8)) and 0xff); bits -= 8 }
            buffer = buffer and ((1 shl bits) - 1)
        }
        return out.toByteArray()
    }

    private fun base36(n: Int): String = n.toString(36).uppercase().padStart(2, '0')

    /**
     * The frames for [data] of [type], each at most [maxChars] characters (a QR of version ~15 at
     * low error correction holds a few hundred alphanumerics comfortably for a phone camera).
     */
    fun encode(data: ByteArray, type: Char = PSBT, maxChars: Int = 400): List<String> {
        val body = base32(data)
        val per = maxOf(8, ((maxChars - 8) / 8) * 8)
        val parts = body.chunked(per)
        require(parts.size <= 1295) { "Too big for BBQr." }
        return parts.mapIndexed { i, p -> "B$2$type${base36(parts.size)}${base36(i)}$p" }
    }

    /** Whether [frame] looks like a BBQr frame. */
    fun isFrame(frame: String): Boolean = frame.length >= 8 && frame.startsWith("B$")

    /** Collects BBQr frames in any order; [done] once every one is in. */
    class Decoder {
        private var encoding = ' '
        var type = ' '
            private set
        private var total = 0
        private val parts = HashMap<Int, String>()

        val progress: Double get() = if (total == 0) 0.0 else parts.size.toDouble() / total
        val done: Boolean get() = total > 0 && parts.size == total

        /** Takes one frame; true once the message is whole. */
        fun receive(frame: String): Boolean {
            val f = frame.trim()
            require(isFrame(f)) { "Not a BBQr frame." }
            val enc = f[2]; val ty = f[3]
            val n = f.substring(4, 6).toInt(36); val i = f.substring(6, 8).toInt(36)
            require(enc in "H2Z") { "Unknown BBQr encoding $enc." }
            require(n in 1..1295 && i in 0 until n) { "Bad BBQr frame numbers." }
            if (total == 0) { encoding = enc; type = ty; total = n }
            require(enc == encoding && ty == type && n == total) { "A frame of another BBQr." }
            parts[i] = f.substring(8)
            return done
        }

        /** The message once [done]. */
        fun data(): ByteArray {
            check(done) { "Not all the frames are in yet." }
            val body = (0 until total).joinToString("") { parts.getValue(it) }
            return when (encoding) {
                'H' -> Hashes.hexToBytes(body.lowercase())
                '2' -> unbase32(body)
                else -> inflate(unbase32(body))
            }
        }

        private fun inflate(z: ByteArray): ByteArray {
            val inf = Inflater(true)
            inf.setInput(z)
            val out = ByteArrayOutputStream(z.size * 3)
            val buf = ByteArray(8192)
            while (!inf.finished()) {
                val k = inf.inflate(buf)
                if (k == 0 && (inf.needsInput() || inf.needsDictionary())) break
                out.write(buf, 0, k)
                require(out.size() < 16 * 1024 * 1024) { "BBQr too big." }
            }
            inf.end()
            return out.toByteArray()
        }
    }
}
