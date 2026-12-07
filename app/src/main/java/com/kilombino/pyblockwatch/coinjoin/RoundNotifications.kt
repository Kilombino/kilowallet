package com.kilombino.pyblockwatch.coinjoin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.widget.RemoteViews
import com.kilombino.pyblockwatch.R

/**
 * Each coinjoin round as a card on the lock screen, as on the COINJOIN tab: the amount, the
 * step it is on, the bar of its five steps, where your coin is and, while it waits for
 * people, the countdown to its close. A round going stays (it cannot be swiped away); one that
 * ends leaves a last card ("Done · Confirmed", or cancelled) that can be.
 *
 * Silent: the alerts that ask for something (vote, sign) still come from [CoinjoinHub].
 */
object RoundNotifications {
    const val CHANNEL = "coinjoin_rounds"
    private const val PREFS = "cj_round_cards"
    private const val STEPS = 5

    private val final = setOf(PoolSession.Phase.CONFIRMED, PoolSession.Phase.ABORTED, PoolSession.Phase.REJECTED)

    fun idFor(poolId: String) = 5000 + (poolId.hashCode() and 0x7fff)

    /** What each card on screen was drawn from, by notification id. */
    private val drawn = HashMap<Int, String>()

    /** Everything a card shows; the same signature draws the same card. */
    fun signature(ctx: Context, st: PoolSession.State): String {
        val masked = ctx.getSharedPreferences("pyblockwatch", Context.MODE_PRIVATE).getBoolean("street_mode_default", true) &&
            com.kilombino.pyblockwatch.ui.StreetMode.hidden
        return listOf(st.key, st.phase, st.seats.size, st.round.size, st.terms.maxPeers, st.postedSig, st.phaseDeadline,
            st.voteDeadline, st.terms.expiresAt, st.txid, masked, com.kilombino.pyblockwatch.ui.i18n.I18n.lang.value,
            st.confs, st.reason, st.freedAt, st.holdOver(System.currentTimeMillis() / 1000)).joinToString("|")
    }

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val ch = NotificationChannel(CHANNEL, "Coinjoin rounds", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Each round going, with its steps, on the lock screen"
            setSound(null, null); enableVibration(false); setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
    }

    private fun stepOf(st: PoolSession.State): Int = when (st.phase) {
        PoolSession.Phase.JOINING, PoolSession.Phase.OPEN -> 1
        PoolSession.Phase.VOTING -> 2
        PoolSession.Phase.CLOSING, PoolSession.Phase.SIGNING -> 3
        PoolSession.Phase.BROADCAST -> 4
        PoolSession.Phase.CONFIRMED -> 5
        else -> 0
    }

    private fun sats(v: Long, masked: Boolean) = if (masked) "•••" else "%,d".format(v).replace(',', ' ')

    /** The card of [st]; with the amounts hidden when the app keeps them hidden (street mode). */
    fun card(ctx: Context, st: PoolSession.State): Notification {
        ensureChannel(ctx)
        // Hidden when street mode is on by default and the app does not show amounts right now
        // (unlocked with the eye). A process without the app on screen keeps them hidden.
        val masked = ctx.getSharedPreferences("pyblockwatch", Context.MODE_PRIVATE).getBoolean("street_mode_default", true) &&
            com.kilombino.pyblockwatch.ui.StreetMode.hidden
        val step = stepOf(st)
        // v6: signed, and the round can no longer finish on time; until the user frees them, the coins stay held.
        val held = st.holdOver(System.currentTimeMillis() / 1000)
        val people = if (st.round.isNotEmpty()) st.round.size else st.seats.size
        // The people first: "Step 1 of 5" read as one person of five when the line was cut short.
        // The bar of dots already says the step.
        val status = when (st.phase) {
            PoolSession.Phase.JOINING -> "Asking to join"
            // The fewest it needs to close, not "waiting for more": whether it can already close is below.
            PoolSession.Phase.OPEN -> "$people/${st.terms.maxPeers} people · min. ${st.terms.minPeers}"
            PoolSession.Phase.VOTING -> "$people people · closing vote"
            PoolSession.Phase.CLOSING -> "$people people · collecting outputs"
            PoolSession.Phase.SIGNING -> if (held) "$people people · the round stopped · coins held"
                else if (st.postedSig) "$people people · signed, waiting for the others" else "$people people · signing"
            PoolSession.Phase.BROADCAST -> if (st.reason.startsWith(PoolSession.NOT_SENT)) "Signed · not sent yet, it goes again"
                else if (st.confs > 0) "Sent · confirmed ${st.confs}/${PoolSession.DEPTH}" else "Sent · waiting for a block"
            PoolSession.Phase.CONFIRMED -> "Done · Confirmed"
            PoolSession.Phase.ABORTED -> "Cancelled"
            PoolSession.Phase.REJECTED -> "Refused"
        }
        // A payment through the pool: its outputs went to the recipients, not to this wallet.
        val pay = Destination.of(ctx, st.key) == Destination.Kind.PAY
        val where = when (st.phase) {
            PoolSession.Phase.BROADCAST -> if (st.confs > 0) {
                    if (pay) "The payment left in the group transaction. Waiting for ${PoolSession.DEPTH} confirmations."
                    else "Your coin left in the group transaction. Waiting for ${PoolSession.DEPTH} confirmations."
                } else if (pay) "The payment left in the group transaction. Waiting for a block."
                else "Your coin left in the group transaction. Waiting for a block."
            PoolSession.Phase.SIGNING -> if (held && st.freedAt > 0) "You freed your coins: they are yours to spend."
                else if (held) "Your coins are safe but held: open the app to see why, or to free them."
                else if (pay) "Not paid yet: the payment goes out when the pool closes." else "Your coin is still in your wallet — it hasn't left."
            PoolSession.Phase.CONFIRMED -> if (pay) "Done: paid ${sats(st.terms.mixTotal, masked)} sats to the recipients" +
                (if (st.seat.changeValue > 0) ", plus ${sats(st.seat.changeValue, masked)} sats change in your wallet." else ".")
                else "Done: ${sats(st.terms.amount, masked)} sats mixed in your wallet" +
                (if (st.seat.changeValue > 0) ", plus ${sats(st.seat.changeValue, masked)} sats change." else ".")
            PoolSession.Phase.ABORTED, PoolSession.Phase.REJECTED -> "${st.reason.replaceFirstChar { it.uppercase() }}. " +
                if (st.freedAt > 0) (if (st.seat.coins.size > 1) "You had freed your coins; the round's transaction never went out."
                    else "You had freed your coin; the round's transaction never went out.")
                else if (pay) "Nothing was paid: send it normally if you like." else "Your coin did not move."
            // Two lines on the card: the payment's note kept short, so whether it can close still fits.
            PoolSession.Phase.OPEN -> (if (pay) "Not paid yet. " else "Your coin is still in your wallet. ") +
                when (val missing = st.terms.minPeers - people) {
                    in Int.MIN_VALUE..0 -> "It can close now: waiting for someone to close it."
                    1 -> "Waiting for one more person."
                    else -> "Waiting for $missing more people."
                }
            else -> if (pay) "Not paid yet: the payment goes out when the pool closes." else "Your coin is still in your wallet — it hasn't left."
        }
        val color = when {
            step == 0 -> 0xFFFF5D5D.toInt()
            step == STEPS -> 0xFF34D399.toInt()
            else -> 0xFF278BF5.toInt()
        }
        val title = (if (st.terms.v5 && st.creator) "${sats(st.terms.mixTotal, masked)} sats to ${st.terms.payments.size} recipient(s)"
            else "${sats(st.terms.amount, masked)} sats each") + (if (st.terms.script == com.kilombino.pyblockwatch.crypto.ScriptType.P2TR) " · Taproot" else "") +
            (CoinjoinHub.seatLabel(st)?.let { " · $it" } ?: "") + (if (st.perpId != null) " · ♻ perpetual" else "")
        val counting = st.phase == PoolSession.Phase.OPEN && st.terms.expiresAt > System.currentTimeMillis() / 1000

        fun views(layout: Int, big: Boolean) = RemoteViews(ctx.packageName, layout).apply {
            // Folded there is room for one line: the amount and the people (the dots say the step).
            setTextViewText(R.id.cj_title, com.kilombino.pyblockwatch.ui.i18n.I18n.tr(if (big) title else "${sats(st.terms.amount, masked)} sats · " + when (st.phase) {
                PoolSession.Phase.JOINING -> "joining"
                PoolSession.Phase.OPEN -> "$people/${st.terms.maxPeers} · min. ${st.terms.minPeers}"
                PoolSession.Phase.VOTING -> "$people people · vote"
                PoolSession.Phase.CLOSING -> "$people people · signing"
                PoolSession.Phase.SIGNING -> if (held) "$people people · coins held" else "$people people · signing"
                PoolSession.Phase.BROADCAST -> "$people people · sent"
                PoolSession.Phase.CONFIRMED -> "confirmed"
                else -> "cancelled"
            }))
            setTextViewText(R.id.cj_status, com.kilombino.pyblockwatch.ui.i18n.I18n.tr(status))
            if (big) setTextViewText(R.id.cj_timer_label, com.kilombino.pyblockwatch.ui.i18n.I18n.tr("closes in"))
            setTextColor(R.id.cj_status, color)
            if (big) setTextViewText(R.id.cj_where, com.kilombino.pyblockwatch.ui.i18n.I18n.tr(where))
            val dots = intArrayOf(R.id.cj_dot1, R.id.cj_dot2, R.id.cj_dot3, R.id.cj_dot4, R.id.cj_dot5)
            val bars = intArrayOf(R.id.cj_bar1, R.id.cj_bar2, R.id.cj_bar3, R.id.cj_bar4)
            for (i in 1..STEPS) {
                setImageViewResource(dots[i - 1], when {
                    step == 0 -> R.drawable.cj_dot_empty
                    i < step || step == STEPS -> R.drawable.cj_dot_done
                    i == step -> R.drawable.cj_dot_now
                    else -> R.drawable.cj_dot_empty
                })
                if (i < STEPS) setInt(bars[i - 1], "setBackgroundColor", if (step > 0 && i < step) 0xFF34D399.toInt() else 0xFF3A2E4E.toInt())
            }
            if (counting) {
                val left = (st.terms.expiresAt - System.currentTimeMillis() / 1000) * 1000
                setChronometer(R.id.cj_timer, SystemClock.elapsedRealtime() + left, null, true)
                setChronometerCountDown(R.id.cj_timer, true)
                setViewVisibility(R.id.cj_timer_box, android.view.View.VISIBLE)
            } else setViewVisibility(R.id.cj_timer_box, android.view.View.GONE)
        }

        val live = st.phase !in final
        return Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(com.kilombino.pyblockwatch.ui.i18n.I18n.tr(title)).setContentText(com.kilombino.pyblockwatch.ui.i18n.I18n.tr(status))
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(views(R.layout.cj_round_small, false))
            .setCustomBigContentView(views(R.layout.cj_round_big, true))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOngoing(live).setAutoCancel(!live).setOnlyAlertOnce(true)
            // The cards never sound or pop up themselves: the steps that need you notify on their own.
            .setGroup("coinjoin_rounds").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY).setSortKey(st.created.toString())
            .setContentIntent(CoinjoinHub.openApp(ctx))
            .build()
    }

    /**
     * Brings the cards in line with the rounds: one per round going (the first one is the
     * coinjoin service's own, [skip]), a last one when a round ends, nothing for older ones.
     */
    @Synchronized
    fun update(ctx: Context, skip: String? = null) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Redrawn every minute: a card still showing what it shows is left alone. Posted again,
        // every round's card came back on the phone, minute after minute, with nothing new.
        val showing = runCatching { nm.activeNotifications.map { it.id }.toSet() }.getOrDefault(emptySet())
        fun post(id: Int, st: PoolSession.State) {
            val sig = signature(ctx, st)
            if (id in showing && drawn[id] == sig) return
            runCatching { nm.notify(id, card(ctx, st)) }.onSuccess { drawn[id] = sig }
        }
        val shownFinal = prefs.getStringSet("final", emptySet())!!.toMutableSet()
        val states = CoinjoinHub.states.value
        for (st in states) {
            // One card per seat: a pool's first seat under the pool's id as before, another next to it.
            val k = st.key
            val id = idFor(k)
            when {
                // Freed by hand: watched quietly, no card (a transaction that still turns up is notified on its own).
                st.freedAt > 0 && st.phase !in final -> {
                    if (id in showing) nm.cancel(id); drawn.remove(id); prefs.edit().remove("live:" + k).apply()
                }
                st.phase in final -> if (k !in shownFinal) {
                    // Only a round seen going here gets its last card (not old ones loaded at start).
                    if (prefs.getBoolean("live:" + k, false)) post(id, st)
                    shownFinal += k
                }
                k == skip -> { if (id in showing) nm.cancel(id); drawn.remove(id); prefs.edit().putBoolean("live:" + k, true).apply() }
                else -> { post(id, st); prefs.edit().putBoolean("live:" + k, true).apply() }
            }
        }
        // Rounds removed from the list: their cards and marks go too.
        val ids = states.map { it.key }.toSet()
        shownFinal.retainAll(ids)
        prefs.edit().putStringSet("final", shownFinal).apply {
            prefs.all.keys.filter { it.startsWith("live:") && it.removePrefix("live:") !in ids }
                .forEach { k -> nm.cancel(idFor(k.removePrefix("live:"))); remove(k) }
        }.apply()
    }
}
