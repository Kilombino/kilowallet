package com.kilombino.pyblockwatch.data

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * One at a time for anything that signs or sends: a second tap (or a second screen) asking for the same kind of
 * spend while one is under way does nothing, instead of signing a second, conflicting transaction whose failure
 * could hide the first one's success. Keys name the kind of spend ("send:BLAKE2B", "sweep", "ln-sendcoins", …).
 */
object SpendGuard {
    private val busy = ConcurrentHashMap.newKeySet<String>()

    /** True when [key] was free and is now taken; the caller must [end] it. */
    fun begin(key: String): Boolean = busy.add(key)
    fun end(key: String) { busy.remove(key) }
    fun isBusy(key: String): Boolean = key in busy

    /** Runs [block] unless a spend under [key] is already running; null when it was (nothing done). */
    suspend fun <T> once(key: String, block: suspend () -> T): T? {
        if (!begin(key)) return null
        try { return block() } finally { end(key) }
    }

    /** [scope].launch([block]) unless a spend under [key] is already running (then nothing, null); [key] is free again when it ends. */
    fun launch(scope: CoroutineScope, key: String, block: suspend CoroutineScope.() -> Unit): Job? {
        if (!begin(key)) return null
        return try { scope.launch(block = block).also { it.invokeOnCompletion { end(key) } } }
        catch (e: Throwable) { end(key); throw e }
    }
}
