package com.kilombino.pyblockwatch.data

import com.kilombino.pyblockwatch.chain.OtherChain
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** 1.8.1: one spend at a time per kind; the replay check fails closed. */
class SpendGuardAndOtherChainTest {
    @Test fun aSecondSpendOfTheSameKindDoesNothingWhileTheFirstRuns() = runBlocking {
        val ran = AtomicInteger(); val gate = CompletableDeferred<Unit>()
        val first = async(Dispatchers.Default) { SpendGuard.once("t-send") { ran.incrementAndGet(); gate.await(); "first" } }
        while (!SpendGuard.isBusy("t-send")) Thread.sleep(1)
        assertNull(SpendGuard.once("t-send") { ran.incrementAndGet(); "second" })
        // Another kind is not held back.
        assertEquals("other", SpendGuard.once("t-other") { "other" })
        gate.complete(Unit)
        assertEquals("first", first.await())
        assertEquals(1, ran.get())
        assertFalse(SpendGuard.isBusy("t-send"))
        // Free again after a failure too.
        assertTrue(runCatching { SpendGuard.once("t-send") { error("boom") } }.isFailure)
        assertEquals("again", SpendGuard.once("t-send") { "again" })
    }

    @Test fun launchedSpendsAreSingleFlightToo() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val scope = kotlinx.coroutines.CoroutineScope(Dispatchers.Default)
        val a = SpendGuard.launch(scope, "t-launch") { gate.await() }
        assertTrue(a != null)
        assertNull(SpendGuard.launch(scope, "t-launch") { })
        gate.complete(Unit); a!!.join()
        // invokeOnCompletion frees it.
        var free = false
        repeat(100) { if (!SpendGuard.isBusy("t-launch")) free = true else Thread.sleep(5) }
        assertTrue(free)
    }

    @Test fun otherChainCheckAnswersOrThrowsNeverGuesses() {
        val coins = listOf(OtherChain.Coin("aa".repeat(32), 0, 1_000, byteArrayOf(0x00, 0x14) + ByteArray(20)),
            OtherChain.Coin("bb".repeat(32), 1, 2_000, byteArrayOf(0x00, 0x14) + ByteArray(20) { 1 }))
        assertEquals(setOf("${"bb".repeat(32)}:1"), OtherChain.unspentOn(OtherChain.Lookup { _, txid, _, _, _ -> txid.startsWith("bb") }, coins))
        assertTrue(OtherChain.unspentOn(OtherChain.Lookup { _, _, _, _, _ -> false }, coins).isEmpty())
        assertTrue(runCatching { OtherChain.unspentOn(OtherChain.Lookup { _, _, _, _, _ -> error("server down") }, coins) }.isFailure)
    }
}
