package com.kilombino.pyblockwatch.ln

/**
 * Lightning invoices (BOLT 11) and offers (BOLT 12) checked before the wallet hands one over
 * (COPY, a tap on it, its QR) or reads one to pay. A code that doesn't hold together is never
 * passed on: nobody could pay it, and the payer would only see the node's raw refusal
 * ("checksum failed", "invalid incomplete group").
 *
 * - BOLT 11: the bech32 checksum, and the layout under it (timestamp, then tagged fields whose
 *   lengths end exactly where the 104-character signature starts).
 * - BOLT 12 has no checksum: the 5-bit characters must turn back into whole bytes (fewer than 5
 *   bits left over, all zero), and the bytes must be a TLV stream with rising types whose lengths
 *   end exactly at the end. A character added or lost almost always breaks one of the two.
 *
 * Pure Kotlin, no Android: the unit tests run the same code the screens do.
 */
object PayCode {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    /** BOLT 11's signature: 520 bits, 104 characters, at the end of the data part. */
    private const val SIGNATURE_CHARS = 104
    private const val CHECKSUM_CHARS = 6
    private const val TIMESTAMP_CHARS = 7

    enum class Kind { BOLT11, BOLT12, OTHER }

    enum class Problem {
        /** A space, a line break, mixed case or a character bech32 doesn't have. */
        CHARACTERS,
        /** BOLT 11: the checksum doesn't match the characters. */
        CHECKSUM,
        /** BOLT 11: the tagged fields' lengths don't end where the signature starts. */
        LAYOUT,
        /** BOLT 12: the characters don't turn back into whole bytes. */
        BITS,
        /** BOLT 12: the bytes are not one well-formed TLV stream. */
        TLV,
    }

    private val BOLT12_HRPS = setOf("lno", "lnr", "lni")
    /** BOLT 12 lets a long code be split: '+', then optional whitespace, joins the parts. */
    private val JOIN = Regex("\\+\\s*")
    /** A '+' with no bech32 character on one side (at an end, or two together). */
    private val LOOSE_JOIN = Regex("(?<![0-9A-Za-z])\\+|\\+\\s*+(?![0-9A-Za-z])")

    /** What [s] is, from its prefix alone. */
    fun kind(s: String): Kind {
        val l = s.replace(JOIN, "").lowercase()
        val sep = l.lastIndexOf('1')
        if (sep < 2) return Kind.OTHER
        val hrp = l.substring(0, sep)
        return when {
            hrp in BOLT12_HRPS -> Kind.BOLT12
            // lnbc, lntb, lntbs, lnbcrt, lnsb…, with or without an amount (lnbc200u).
            hrp.startsWith("ln") && hrp.length >= 4 && !hrp.startsWith("lnurl") -> Kind.BOLT11
            else -> Kind.OTHER
        }
    }

    /** Null when [s] holds together (or is not a Lightning invoice or offer), else what is wrong. */
    fun problem(s: String): Problem? = when (kind(s)) {
        Kind.BOLT11 -> bolt11(s)
        Kind.BOLT12 -> bolt12(s)
        Kind.OTHER -> null
    }

    /**
     * The text to put on the clipboard for [s]: [s] itself, character for character, or null
     * when it is a damaged invoice or offer and must not be handed over.
     */
    fun forClipboard(s: String): String? = if (problem(s) == null) s else null

    /** Said instead of copying or showing a damaged code of the wallet's own. */
    fun copyMessage(p: Problem, kind: Kind): String = if (kind == Kind.BOLT12)
        "This offer is damaged (${why(p)}): nobody could pay it, so it was not copied or shown. Create it again."
    else "This invoice is damaged (${why(p)}): nobody could pay it, so it was not copied or shown. Create a new one."

    /** Said when a code pasted or scanned to pay is damaged. */
    fun payMessage(p: Problem, kind: Kind): String = if (kind == Kind.BOLT12)
        "This offer is damaged (${why(p)}): it can't be paid. Ask for it again, copied straight from the wallet that made it."
    else "This invoice is damaged (${why(p)}): it can't be paid. Ask for it again, copied straight from the wallet that made it."

    private fun why(p: Problem): String = when (p) {
        Problem.CHARACTERS -> "a character that doesn't belong"
        Problem.CHECKSUM -> "its checksum doesn't match"
        Problem.LAYOUT -> "its fields don't add up"
        Problem.BITS -> "its characters don't turn back into bytes"
        Problem.TLV -> "its fields don't add up"
    }

    /** The data part's 5-bit values, or null on mixed case or a character outside bech32. */
    private fun values(s: String, from: Int): IntArray? {
        if (s != s.lowercase() && s != s.uppercase()) return null
        val l = s.lowercase()
        return IntArray(l.length - from) { i -> CHARSET.indexOf(l[from + i]).also { if (it < 0) return null } }
    }

    private fun polymod(values: IntArray): Int {
        val gen = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        var chk = 1
        for (v in values) {
            val b = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0 until 5) if ((b ushr i) and 1 == 1) chk = chk xor gen[i]
        }
        return chk
    }

    private fun bolt11(s: String): Problem? {
        val sep = s.lastIndexOf('1')
        val hrp = s.substring(0, sep).lowercase()
        if (hrp.any { it.code < 33 || it.code > 126 }) return Problem.CHARACTERS
        val d = values(s, sep + 1) ?: return Problem.CHARACTERS
        if (d.size < TIMESTAMP_CHARS + SIGNATURE_CHARS + CHECKSUM_CHARS) return Problem.LAYOUT
        val exp = IntArray(hrp.length * 2 + 1 + d.size)
        hrp.forEachIndexed { i, c -> exp[i] = c.code ushr 5; exp[hrp.length + 1 + i] = c.code and 31 }
        d.copyInto(exp, hrp.length * 2 + 1)
        if (polymod(exp) != 1) return Problem.CHECKSUM
        // Under the checksum: timestamp, tagged fields (type, 2-character length, data), signature.
        val end = d.size - CHECKSUM_CHARS - SIGNATURE_CHARS
        var i = TIMESTAMP_CHARS
        while (i < end) {
            if (i + 3 > end) return Problem.LAYOUT
            val len = d[i + 1] * 32 + d[i + 2]
            i += 3 + len
        }
        return if (i == end) null else Problem.LAYOUT
    }

    private fun bolt12(raw: String): Problem? {
        if (LOOSE_JOIN.containsMatchIn(raw)) return Problem.CHARACTERS
        val s = raw.replace(JOIN, "")
        if (s.any { it.code < 33 || it.code > 126 }) return Problem.CHARACTERS
        val sep = s.lastIndexOf('1')
        val d = values(s, sep + 1) ?: return Problem.CHARACTERS
        if (d.isEmpty()) return Problem.TLV
        // 5-bit groups back to bytes: what is left over must be under 5 bits, and zero.
        val bytes = java.io.ByteArrayOutputStream()
        var acc = 0; var bits = 0
        for (v in d) {
            acc = (acc shl 5) or v; bits += 5
            if (bits >= 8) { bits -= 8; bytes.write((acc ushr bits) and 0xff) }
            acc = acc and ((1 shl bits) - 1)
        }
        if (bits >= 5 || acc != 0) return Problem.BITS
        return if (tlvOk(bytes.toByteArray())) null else Problem.TLV
    }

    /** One TLV stream: BigSize type and length, rising types, the last record ending at the end. */
    internal fun tlvOk(b: ByteArray): Boolean {
        if (b.isEmpty()) return false
        var i = 0
        var last = -1L
        fun bigSize(): Long? {
            if (i >= b.size) return null
            val first = b[i++].toInt() and 0xff
            val n = when (first) { 0xfd -> 2; 0xfe -> 4; 0xff -> 8; else -> return first.toLong() }
            if (i + n > b.size) return null
            var v = 0L
            repeat(n) { v = (v shl 8) or (b[i++].toLong() and 0xff) }
            return v
        }
        while (i < b.size) {
            val type = bigSize() ?: return false
            val len = bigSize() ?: return false
            if (type <= last) return false // rising (a type past 2^63 reads negative: refused too)
            if (len < 0 || len > b.size - i) return false
            last = type
            i += len.toInt()
        }
        return true
    }
}
