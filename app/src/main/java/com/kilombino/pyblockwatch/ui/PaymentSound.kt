package com.kilombino.pyblockwatch.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.kilombino.pyblockwatch.R

/**
 * The little chimes of a payment: one when a payment of ours goes out, one when one comes in
 * (res/raw, made by tools/make-sounds.py). Settings can turn them off ([enabled]).
 *
 * Two volumes, as Kilombino asked (TG 18482): with the app open ([Stream.APP], the celebration of
 * a send) the chime is part of the app and follows the media volume, silent mode or not; from a
 * notification ([Stream.NOTIFICATION]) it follows the notification volume and stays quiet in
 * silent or vibrate mode.
 */
object PaymentSound {
    private const val PREFS = "pyblockwatch"
    private const val KEY = "payment_sounds"

    /** [BRIDGE] (1.8.13): a payment made through Kilombino's bridge, its own little fanfare. */
    enum class Kind { SENT, RECEIVED, BRIDGE }
    enum class Stream { APP, NOTIFICATION }

    private val pools = HashMap<Stream, SoundPool>()
    private val ids = HashMap<Pair<Stream, Kind>, Int>()
    private val loaded = HashSet<Pair<Stream, Int>>()
    private val pending = HashSet<Pair<Stream, Int>>()

    fun enabled(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }

    /** Plays [kind]'s chime on [stream], unless sounds are off (or, for a notification, the phone is silent). */
    /**
     * [quietWhenSilent]: stays quiet with the phone in silent or vibrate mode even on [Stream.APP]
     * (the bridge's fanfare, 1.8.13: longer than a chime, so it asks for the ringer to be on).
     */
    fun play(ctx: Context, kind: Kind, stream: Stream = Stream.NOTIFICATION, quietWhenSilent: Boolean = false) {
        if (!enabled(ctx)) return
        if (stream == Stream.NOTIFICATION || quietWhenSilent) {
            val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
            if (audio != null && audio.ringerMode != android.media.AudioManager.RINGER_MODE_NORMAL) return
        }
        synchronized(this) {
            val p = pools.getOrPut(stream) {
                SoundPool.Builder().setMaxStreams(2).setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(if (stream == Stream.APP) AudioAttributes.USAGE_GAME else AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                ).build().also { sp ->
                    sp.setOnLoadCompleteListener { s, id, status ->
                        synchronized(this) {
                            if (status == 0) loaded += stream to id
                            if (status == 0 && pending.remove(stream to id)) s.play(id, 1f, 1f, 1, 0, 1f)
                        }
                    }
                }
            }
            val id = ids.getOrPut(stream to kind) {
                p.load(ctx.applicationContext, when (kind) {
                    Kind.SENT -> R.raw.pay_sent
                    Kind.RECEIVED -> R.raw.pay_received
                    Kind.BRIDGE -> R.raw.pay_bridge
                }, 1)
            }
            if ((stream to id) in loaded) p.play(id, 1f, 1f, 1, 0, 1f) else pending += stream to id
        }
    }
}
