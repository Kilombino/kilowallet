package com.kilombino.pyblockwatch.ln

/**
 * What the PAY dialog shows, frozen when READ INVOICE decoded it: the payment is made from this
 * and only this, never from the invoice field (which can change under the dialog: a second
 * paste, scan or READ whose answer comes back late). Right before paying, [code] is decoded once
 * more and must still say what was shown, and the node must be the one that decoded it.
 */
class PayReview(
    /** The exact code that was decoded and is paid: a BOLT 11 invoice, or a BOLT 12 offer. */
    val code: String,
    /** What the dialog shows (amount, payee, description, payment hash). */
    val req: Lnd.PayReq,
    /** The node that decoded it (its identity key), or "" when not known yet. */
    val node: String,
) {
    /** The payment's key for [Lightning.startPayment]: one payment per invoice or offer at a time. */
    val key: String get() = req.offer ?: req.hash

    private val used = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Single use: true the first time only. A review pays at most once; paying again (after a
     * failure, say) takes a new READ, which decodes the code again.
     */
    fun claim(): Boolean = used.compareAndSet(false, true)

    /**
     * Right before paying: the node is still the one that decoded [code], and [code] decoded
     * once more still says what the dialog showed. Throws (nothing paid) when not.
     */
    /** Still the payment that was approved: the node running now is the one that read it. */
    fun owned(): Boolean = nodeMismatch(node, (Lightning.status.value as? Lightning.Status.Running)?.info?.pubkey) == null

    suspend fun recheck(nowSec: Long = System.currentTimeMillis() / 1000) {
        nodeMismatch(node, (Lightning.status.value as? Lightning.Status.Running)?.info?.pubkey)?.let { throw LndError(it) }
        val again = if (req.offer != null) Lnd.decodeOffer(code) else Lnd.decode(code)
        mismatch(req, again)?.let { throw LndError(it) }
        expired(again, nowSec)?.let { throw LndError(it) }
    }

    companion object {
        /**
         * Null when [again] (the same code decoded right before paying) still says what [shown]
         * showed; otherwise why not, and nothing may be paid.
         */
        fun mismatch(shown: Lnd.PayReq, again: Lnd.PayReq): String? = when {
            shown.offer?.lowercase() != again.offer?.lowercase() -> NOT_SHOWN_OFFER
            shown.hash.lowercase() != again.hash.lowercase() -> NOT_SHOWN_HASH
            shown.msat != again.msat -> NOT_SHOWN_AMOUNT
            shown.destination != again.destination -> NOT_SHOWN_PAYEE
            shown.description != again.description -> NOT_SHOWN_DESCRIPTION
            shown.blake2b != again.blake2b -> NOT_SHOWN_CHAIN
            else -> null
        }

        /** Null when the payment may leave from node [now]; else why not ([shown] "" = unknown then). */
        fun nodeMismatch(shown: String, now: String?): String? = when {
            now.isNullOrBlank() -> NODE_OFF
            shown.isNotBlank() && !shown.equals(now, ignoreCase = true) -> NODE_CHANGED
            else -> null
        }

        /**
         * Null when [req]'s amount can be shown exactly; else why not. An invoice (not an offer)
         * for a fraction of a sat would show rounded down, so it is not offered for paying.
         */
        fun amountProblem(req: Lnd.PayReq): String? = when {
            req.offer != null -> null
            req.msat < 0 || req.sats < 0 -> FRACTION
            req.msat % 1000 != 0L || req.msat / 1000 != req.sats -> FRACTION
            else -> null
        }

        /** The code to read from what was pasted or scanned: a BOLT 12 offer whole (its '+' parts joined), or null. */
        fun offerIn(text: String): String? =
            Regex("(?i)\\blno1[0-9a-z]+(?:\\+\\s*[0-9a-z]+)*").find(text)?.value?.replace(Regex("\\+\\s*"), "")?.lowercase()

        /** Null while [req] can still be paid at [nowSec] (with [marginSec] to reach the payee); else why not. */
        fun expired(req: Lnd.PayReq, nowSec: Long, marginSec: Long = 10): String? {
            // An invoice: created at timestamp, good for expiry seconds. An offer: expiry is its
            // absolute end (0: none).
            if (req.expiry <= 0) return null
            val end = req.timestamp + req.expiry
            return if (end - marginSec <= nowSec) EXPIRED else null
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

        // Whole sentences, each in the translation tables as it is (the app translates whole texts).
        const val NOT_SHOWN_OFFER = "Not paid: the offer is not the one shown. Read it again."
        const val NOT_SHOWN_HASH = "Not paid: the invoice is not the one shown (another payment hash). Read it again."
        const val NOT_SHOWN_AMOUNT = "Not paid: the amount is not the one shown. Read the invoice again."
        const val NOT_SHOWN_PAYEE = "Not paid: the payee is not the one shown. Read the invoice again."
        const val NOT_SHOWN_DESCRIPTION = "Not paid: the description is not the one shown. Read the invoice again."
        const val NOT_SHOWN_CHAIN = "Not paid: the invoice is not for the chain shown. Read it again."
        const val NODE_OFF = "Not paid: the Lightning node is not running. Try again once it is."
        const val NODE_CHANGED = "Not paid: the Lightning node changed since the invoice was read. Read it again."
        const val EXPIRED = "Not paid: the invoice has expired. Ask for a new one."
        const val RETRY_NO_AMOUNT = "Not paid: the offer's invoice has no amount."
        const val RETRY_MORE = "Not paid: the offer's invoice asks for more than you accepted."
        const val FRACTION = "Not paid: this invoice asks for a fraction of a sat, which can't be shown exactly."
        /** Every refusal above, for the translation tables' test. */
        val MESSAGES = listOf(NOT_SHOWN_OFFER, NOT_SHOWN_HASH, NOT_SHOWN_AMOUNT, NOT_SHOWN_PAYEE, NOT_SHOWN_DESCRIPTION,
            NOT_SHOWN_CHAIN, NODE_OFF, NODE_CHANGED, EXPIRED, RETRY_NO_AMOUNT, RETRY_MORE, FRACTION, OfferRetry.STALE)

        private const val RETRY_MARK = "retry with this invoice, not the offer:"

        /** Null when a retried BOLT 12 invoice for [invoiceMsat] may be paid for [expectedMsat]; else why not. */
        fun retryMismatch(expectedMsat: Long, invoiceMsat: Long): String? = when {
            invoiceMsat <= 0 -> RETRY_NO_AMOUNT
            expectedMsat > 0 && invoiceMsat > expectedMsat -> RETRY_MORE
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
