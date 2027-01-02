package com.kilombino.pyblockwatch.ui

import android.content.Context

/**
 * The desktop's payment chimes: the same sounds as the phone (res/raw, tools/make-sounds.py),
 * played with Java Sound. A computer has no silent mode for apps, so both streams simply play;
 * settings can turn them off ([enabled]), as on the phone.
 */
object PaymentSound {
    private const val PREFS = "pyblockwatch"
    private const val KEY = "payment_sounds"

    enum class Kind { SENT, RECEIVED, BRIDGE }
    enum class Stream { APP, NOTIFICATION }

    fun enabled(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }

    /** [quietWhenSilent]: the phone's silent mode; a computer has none, so it plays (sounds off in settings still silence it). */
    fun play(ctx: Context, kind: Kind, @Suppress("UNUSED_PARAMETER") stream: Stream = Stream.NOTIFICATION,
             @Suppress("UNUSED_PARAMETER") quietWhenSilent: Boolean = false) {
        if (!enabled(ctx)) return
        val file = when (kind) {
            Kind.SENT -> "/res/raw/pay_sent.wav"
            Kind.RECEIVED -> "/res/raw/pay_received.wav"
            Kind.BRIDGE -> "/res/raw/pay_bridge.wav"
        }
        Thread {
            runCatching {
                val bytes = PaymentSound::class.java.getResourceAsStream(file)?.use { it.readBytes() } ?: return@runCatching
                val ais = javax.sound.sampled.AudioSystem.getAudioInputStream(java.io.ByteArrayInputStream(bytes))
                val clip = javax.sound.sampled.AudioSystem.getClip()
                clip.addLineListener { e -> if (e.type == javax.sound.sampled.LineEvent.Type.STOP) clip.close() }
                clip.open(ais)
                clip.start()
            }
        }.apply { isDaemon = true; name = "chime" }.start()
    }
}
