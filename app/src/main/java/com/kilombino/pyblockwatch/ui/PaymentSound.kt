package com.kilombino.pyblockwatch.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.kilombino.pyblockwatch.R

/**
 * The little chimes of a payment: one when a payment of ours goes out, one when one comes in
 * (res/raw, made by tools/make-sounds.py). They follow the phone's notification volume and
 * silent mode, and settings can turn them off ([enabled]).
 */
object PaymentSound {
    private const val PREFS = "pyblockwatch"
    private const val KEY = "payment_sounds"

    enum class Kind { SENT, RECEIVED }

    @Volatile private var pool: SoundPool? = null
    private val ids = HashMap<Kind, Int>()
    private val loaded = HashSet<Int>()
    private val pending = HashMap<Int, Boolean>()

    fun enabled(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }

    /** Plays [kind]'s chime, unless sounds are off or the phone is on silent or vibrate. */
    fun play(ctx: Context, kind: Kind) {
        if (!enabled(ctx)) return
        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        if (audio != null && audio.ringerMode != android.media.AudioManager.RINGER_MODE_NORMAL) return
        synchronized(this) {
            val p = pool ?: SoundPool.Builder().setMaxStreams(2).setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            ).build().also { sp ->
                pool = sp
                sp.setOnLoadCompleteListener { s, id, status ->
                    synchronized(this) {
                        if (status == 0) loaded += id
                        if (status == 0 && pending.remove(id) == true) s.play(id, 1f, 1f, 1, 0, 1f)
                    }
                }
            }
            val id = ids.getOrPut(kind) {
                p.load(ctx.applicationContext, if (kind == Kind.SENT) R.raw.pay_sent else R.raw.pay_received, 1)
            }
            if (id in loaded) p.play(id, 1f, 1f, 1, 0, 1f) else pending[id] = true
        }
    }
}
