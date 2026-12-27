package com.kilombino.pyblockwatch.ln

/**
 * What the PAY dialog shows, frozen when READ INVOICE decoded it: the payment is made from this
 * and only this, never from the invoice field (which can change under the dialog: a second
 * paste, scan or READ whose answer comes back late). Right before paying, [code] is decoded once
 * more and must still say what was shown, and the node must be the one that decoded it.
 */
data class PayReview(
    /** The exact code that was decoded and is paid: a BOLT 11 invoice, or a BOLT 12 offer. */
    val code: String,
    /** What the dialog shows (amount, payee, description, payment hash). */
    val req: Lnd.PayReq,
    /** The node that decoded it (its identity key), or "" when not known yet. */
    val node: String,
) {
    /** The payment's key for [Lightning.startPayment]: one payment per invoice or offer at a time. */
    val key: String get() = req.offer ?: req.hash

    /**
     * Right before paying: the node is still the one that decoded [code], and [code] decoded
     * once more still says what the dialog showed. Throws (nothing paid) when not.
     */
    suspend fun recheck() {
        nodeMismatch(node, (Lightning.status.value as? Lightning.Status.Running)?.info?.pubkey)
            ?.let { throw LndError("Not paid: $it. Read the invoice again.") }
        val again = if (req.offer != null) Lnd.decodeOffer(code) else Lnd.decode(code)
        mismatch(req, again)?.let { throw LndError("Not paid: $it. Read the invoice again.") }
    }

    companion object {
        /**
         * Null when [again] (the same code decoded right before paying) still says what [shown]
         * showed; otherwise why not, and nothing may be paid.
         */
        fun mismatch(shown: Lnd.PayReq, again: Lnd.PayReq): String? = when {
            shown.offer?.lowercase() != again.offer?.lowercase() -> "the offer is not the one shown"
            shown.hash.lowercase() != again.hash.lowercase() -> "the payment hash is not the one shown"
            shown.msat != again.msat -> "the amount is not the one shown"
            shown.destination != again.destination -> "the payee is not the one shown"
            shown.description != again.description -> "the description is not the one shown"
            shown.blake2b != again.blake2b -> "the chain is not the one shown"
            else -> null
        }

        /** Null when the payment may leave from node [now]; else why not ([shown] "" = unknown then). */
        fun nodeMismatch(shown: String, now: String?): String? = when {
            now.isNullOrBlank() -> "the Lightning node is not running"
            shown.isNotBlank() && !shown.equals(now, ignoreCase = true) -> "the Lightning node changed"
            else -> null
        }

        /**
         * The amount the payment must carry, in millisatoshis: the code's own, or the one typed
         * for a code without one ([askedSats], null or 0 when nothing was typed).
         */
        fun expectedMsat(req: Lnd.PayReq, askedSats: Long?): Long =
            if (req.sats > 0) req.msat else (askedSats ?: 0L).coerceAtLeast(0L) * 1000

        /**
         * The BOLT 12 invoice LND names to retry with after a payment failed for an offer ("…;
         * retry with this invoice, not the offer: lni1…"). Only what follows those words counts:
         * an `lni1…` that shows up earlier in the message (inside the failure's own text) is not it.
         */
        fun retryInvoice(message: String): String? {
            val tail = message.substringAfterLast(RETRY_MARK, "").trim()
            return Regex("^lni1[0-9a-z]+").find(tail.lowercase())?.value
        }

        private const val RETRY_MARK = "retry with this invoice, not the offer:"

        /** Null when a retried BOLT 12 invoice for [invoiceMsat] may be paid for [expectedMsat]; else why not. */
        fun retryMismatch(expectedMsat: Long, invoiceMsat: Long): String? = when {
            invoiceMsat <= 0 -> "the offer's invoice has no amount"
            expectedMsat > 0 && invoiceMsat > expectedMsat -> "the offer's invoice asks for more than you accepted"
            else -> null
        }
    }
}

/**
 * Hands out a ticket for each READ: its answer is kept only while its ticket is the latest, so a
 * read that finishes after the field changed (or after a newer read) is dropped instead of
 * opening a dialog for a code that is no longer the one on screen.
 */
class ReadGate {
    @Volatile private var latest = 0L
    /** A new READ: the ticket its answer must still hold. Older tickets stop counting. */
    @Synchronized fun next(): Long = ++latest
    /** The field changed: every read under way is stale. */
    @Synchronized fun invalidate() { latest++ }
    fun current(ticket: Long): Boolean = ticket == latest
}
