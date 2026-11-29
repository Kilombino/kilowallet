package com.kilombino.pyblockwatch.widget

import java.util.concurrent.atomic.AtomicBoolean

/**
 * A broadcast's goAsync() handed back in time. A widget broadcast (the refresh button, the
 * countdown's alarm) is a foreground broadcast: Android allows it 10 seconds and then reports
 * an ANR ("Broadcast of Intent { act=…widget.REFRESH } Timeout: 10008"). The market refresh can
 * take longer than that over a slow network, so the receiver is let go after [budgetMs] even if
 * the work is still running; the work goes on in its thread and the widget is drawn again when
 * it ends. [finish] runs exactly once: at the end of the work or at the deadline, whichever
 * comes first. [schedule] runs a task after a delay (the main looper on the phone, a timer in tests).
 */
internal object BoundedFinish {
    const val BUDGET_MS = 8_000L

    fun start(
        work: () -> Unit,
        finish: () -> Unit,
        schedule: (Long, Runnable) -> Unit,
        budgetMs: Long = BUDGET_MS,
    ) {
        val done = AtomicBoolean(false)
        val once = Runnable { if (done.compareAndSet(false, true)) runCatching(finish) }
        schedule(budgetMs, once)
        Thread {
            try { runCatching(work) } finally { once.run() }   // a failed refresh never crashes the app
        }.apply { isDaemon = true; name = "widget-refresh" }.start()
    }
}
