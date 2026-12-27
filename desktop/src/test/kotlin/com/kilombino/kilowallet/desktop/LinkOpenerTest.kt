package com.kilombino.kilowallet.desktop

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A link button never does nothing: when no browser opens the page, the link is shown to copy. */
class LinkOpenerTest {
    private val page = "https://github.com/Kilombino/kilowallet-desktop/releases/tag/v0.1.0-beta99"

    @After fun restore() { LinkOpener.launcher = { false }; LinkOpener.failed.value = null }

    private fun waitFor(cond: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!cond() && System.currentTimeMillis() < end) Thread.sleep(20) }

    @Test fun noBrowserShowsTheLink() {
        LinkOpener.launcher = { false }
        LinkOpener.openUri(page)
        waitFor { LinkOpener.failed.value != null }
        assertEquals(page, LinkOpener.failed.value)
    }

    @Test fun anOpenerThatThrowsShowsTheLink() {
        LinkOpener.launcher = { error("Desktop.browse is not supported") }
        LinkOpener.openUri(page)
        waitFor { LinkOpener.failed.value != null }
        assertEquals(page, LinkOpener.failed.value)
    }

    @Test fun anOpenedPageShowsNothing() {
        var opened: String? = null
        LinkOpener.launcher = { opened = it; true }
        LinkOpener.openUri(page)
        waitFor { opened != null }
        Thread.sleep(100)
        assertEquals(page, opened)
        assertNull(LinkOpener.failed.value)
    }

    @Test fun onlyWebPagesAreOpened() {
        var called = false
        LinkOpener.launcher = { called = true; true }
        LinkOpener.openUri("file:///etc/passwd")
        assertEquals("file:///etc/passwd", LinkOpener.failed.value)
        assertFalse(called)
    }

    @Test fun xdgOpenExitCodesCount() {
        // xdg-open ends with 3 or 4 when no browser is set: that is a failure, not "opened".
        assertFalse(LinkOpener.command(listOf("sh", "-c", "exit 3")))
        assertFalse(LinkOpener.command(listOf("kw-no-such-opener-here")))
        assertTrue(LinkOpener.command(listOf("true")))
        // Still running after the wait: a browser started in the foreground.
        assertTrue(LinkOpener.command(listOf("sleep", "2"), waitSeconds = 1))
    }
}
