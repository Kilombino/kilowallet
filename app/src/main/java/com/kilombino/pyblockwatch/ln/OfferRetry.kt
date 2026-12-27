package com.kilombino.pyblockwatch.ln

/**
 * A BOLT 12 payment and its one retry (Lnd.payOffer): right after the phone reconnects, the first
 * try can fail with no_route although the issuer's invoice was already fetched; LND names that
 * invoice, and it is paid once more a little later. That later request must still be the one the
 * user approved: [approved] is asked immediately before EACH request (the same Lightning node and
 * the same running engine as when PAY was pressed), and when it says no nothing more is sent.
 * Nothing can take back a request already handed to the node; this only stops the next one.
 */
object OfferRetry {
    const val STALE = "Not paid: the Lightning node changed before the payment could be retried. Read the invoice again."

    /**
     * Sends [first] through [submit]; after a no_route that names an invoice, checks it with
     * [checkInvoice], waits [delayMs] and sends [retry] of that invoice once. Returns the preimage.
     */
    suspend fun run(
        first: ByteArray,
        retry: (invoice: String) -> ByteArray,
        approved: () -> Boolean,
        submit: suspend (ByteArray) -> String,
        checkInvoice: suspend (invoice: String) -> Unit = {},
        delayMs: Long = 15_000,
    ): String {
        if (!approved()) throw LndError(STALE)
        val tried = runCatching { submit(first) }
        val e = tried.exceptionOrNull() ?: return tried.getOrThrow()
        if (e is kotlinx.coroutines.CancellationException) throw e
        val invoice = PayReview.retryInvoice(e.message ?: "")
        if (invoice == null || "no_route" !in (e.message ?: "")) throw e
        checkInvoice(invoice)
        // Cancelled here (the payment called off, the app's scope gone): nothing more is sent.
        kotlinx.coroutines.delay(delayMs)
        if (!approved()) throw LndError(STALE)
        return submit(retry(invoice))
    }
}
