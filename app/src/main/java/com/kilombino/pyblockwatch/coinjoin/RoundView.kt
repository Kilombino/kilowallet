package com.kilombino.pyblockwatch.coinjoin

/**
 * 1.8.9: how a round is SHOWN, apart from how it is run. A round counts as done for the person
 * from its first confirmation ("Done · Confirmed · 1 conf"); before it, "awaiting confirmation".
 * The session itself keeps waiting for [PoolSession.DEPTH] (6) confirmations before it ends:
 * that is what frees the outputs for another round, closes the release path and writes the
 * history, and it does not change here.
 */
object RoundView {
    /** In a block (and really sent): done for the person, whatever depth the session waits for. */
    fun done(phase: PoolSession.Phase, confs: Int, reason: String): Boolean =
        phase == PoolSession.Phase.CONFIRMED ||
            (phase == PoolSession.Phase.BROADCAST && confs >= 1 && !reason.startsWith(PoolSession.NOT_SENT))

    fun done(st: PoolSession.State): Boolean = done(st.phase, st.confs, st.reason)

    /** The phase the screens and the lock-screen card draw: CONFIRMED from the first confirmation. */
    fun shown(phase: PoolSession.Phase, confs: Int, reason: String): PoolSession.Phase =
        if (done(phase, confs, reason)) PoolSession.Phase.CONFIRMED else phase

    fun shown(st: PoolSession.State): PoolSession.Phase = shown(st.phase, st.confs, st.reason)

    /** "Done · Confirmed", with the depth while it is below the session's ("· 2 conf"). */
    fun confirmedLabel(confs: Int, prefix: String = "Done · Confirmed"): String =
        if (confs in 1 until PoolSession.DEPTH) "$prefix · $confs conf" else prefix

    /** Sent, nothing in a block yet. */
    const val AWAITING = "Sent · awaiting confirmation"

    /**
     * The people of an open round, the minimum never cut off: numbers first ("2/5 · min 3
     * people"), so a narrow card loses the last word, not the minimum.
     */
    fun peopleLine(people: Int, max: Int, min: Int): String = "$people/$max · min $min people"

    /** Folded card: the shortest form, both numbers kept. */
    fun peopleShort(people: Int, max: Int, min: Int): String = "$people/$max · min $min"
}
