package com.kilombino.pyblockwatch.chain

import org.junit.Assert.assertEquals
import org.junit.Test

/** Issue #14: Lightning's lookups at mempool.kilombino.com follow "Connect to the server through Tor". */
class TorLookupRouteTest {
    @Test fun onStartsTorInsteadOfGoingDirect() {
        assertEquals(Tor.Route.START_TOR, Tor.lookupRoute(throughTor = true, available = true, running = false))
        assertEquals(Tor.Route.TOR, Tor.lookupRoute(throughTor = true, available = true, running = true))
    }

    @Test fun onWithoutTorSendsNothing() {
        assertEquals(Tor.Route.NONE, Tor.lookupRoute(throughTor = true, available = false, running = false))
    }

    @Test fun offGoesThroughTorOnlyWhenItIsUpAnyway() {
        assertEquals(Tor.Route.DIRECT, Tor.lookupRoute(throughTor = false, available = true, running = false))
        assertEquals(Tor.Route.TOR, Tor.lookupRoute(throughTor = false, available = true, running = true))
        assertEquals(Tor.Route.DIRECT, Tor.lookupRoute(throughTor = false, available = false, running = false))
    }

    @Test fun theReminderSwitchIsOnUntilTheUserChose() {
        assertEquals(true, Tor.reminderDefault(available = true, chosen = false, current = false))
        assertEquals(false, Tor.reminderDefault(available = true, chosen = true, current = false))
        assertEquals(true, Tor.reminderDefault(available = true, chosen = true, current = true))
        assertEquals(false, Tor.reminderDefault(available = false, chosen = false, current = false))
    }
}
