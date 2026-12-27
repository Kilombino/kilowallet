package com.kilombino.pyblockwatch.data

/**
 * Switches for hand tests against local regtests, in debug builds only: in a release build every one reads false
 * whatever was set (BuildConfig.DEBUG is a constant false there).
 */
object TestSeams {
    @Volatile private var noSpv = false

    /**
     * A private-key sweep on BTC skips the block-header proofs (a regtest's headers are not the real chain's).
     * Set by the debug harness only.
     */
    var skipSweepSpv: Boolean
        get() = noSpv && com.kilombino.pyblockwatch.BuildConfig.DEBUG
        set(v) { noSpv = v && com.kilombino.pyblockwatch.BuildConfig.DEBUG }
}
