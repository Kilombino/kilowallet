package com.kilombino.pyblockwatch.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kilombino.pyblockwatch.R
import com.kilombino.pyblockwatch.ln.Lnd
import com.kilombino.pyblockwatch.ui.i18n.I18n
import com.kilombino.pyblockwatch.ui.i18n.Text

/**
 * Debug builds only (1.8.1), with made-up channels: the channel list's liquidity bars and totals, the widget's
 * layouts at their smallest sizes (CALC), and the converter.
 * `adb shell am start -n com.kilombino.pyblockwatch/.ui.ConsolidationPreviewActivity --es show channels|widget|converter --es lang es`
 */
class ConsolidationPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        I18n.init(this)
        I18n.lang.value = intent.getStringExtra("lang") ?: I18n.EN
        BalanceUnit.init(this)
        runCatching {
            val f = StreetMode::class.java.getDeclaredField("hidden\$delegate"); f.isAccessible = true
            @Suppress("UNCHECKED_CAST") (f.get(StreetMode) as androidx.compose.runtime.MutableState<Boolean>).value = false
        }
        val show = intent.getStringExtra("show") ?: "channels"
        if (show == "converter") { startActivity(android.content.Intent(this, ConverterActivity::class.java)); finish(); return }
        val chans = listOf(
            // The reported case: an LSP channel of 749 424 with a 7 494 reserve each side.
            Lnd.Channel(true, "02aa", "aa:0", 749_424, 295_061, 446_869, "Kilombino LSP", 1, localReserve = 7_494, remoteReserve = 7_494,
                initiator = false, feePerKw = 253, receiveCapMsat = 742_000_000, sendCapMsat = 742_000_000),
            Lnd.Channel(true, "02bb", "bb:0", 2_000_000, 1_650_000, 330_000, "ACINQ-ish", 2, localReserve = 20_000, remoteReserve = 20_000,
                initiator = true, feePerKw = 1_000),
            Lnd.Channel(false, "02cc", "cc:0", 500_000, 120_000, 375_000, "", 3, localReserve = 5_000, remoteReserve = 5_000))
        setContent {
            PyBlockWatchTheme {
                val accent = Color(0xFFF7B500)
                Column(Modifier.fillMaxSize().background(ScreenBrush).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Spacer(Modifier.height(24.dp))
                    if (show == "widget") {
                        for ((layout, w, h) in listOf(Triple(R.layout.widget_small, 110, 40), Triple(R.layout.widget_small, 150, 50), Triple(R.layout.widget_small, 150, 70), Triple(R.layout.widget_small, 180, 70),
                                Triple(R.layout.widget_full, 250, 180))) {
                            Text("${w}×${h} dp", color = TextFaint, style = MaterialTheme.typography.labelSmall)
                            AndroidView(factory = { ctx ->
                                LayoutInflater.from(ctx).inflate(layout, null).also { v ->
                                    v.findViewById<TextView?>(R.id.price)?.text = "$ 98 765"
                                    v.findViewById<TextView?>(R.id.change)?.text = "+2.31 % 24h"
                                    // As XbtWidget does for its two small sizes.
                                    if (layout == R.layout.widget_small) {
                                        val one = h < 60
                                        v.findViewById<android.view.View>(R.id.coin).visibility = if (one) android.view.View.GONE else android.view.View.VISIBLE
                                        v.findViewById<android.view.View>(R.id.calc).visibility = if (one) android.view.View.VISIBLE else android.view.View.GONE
                                        v.findViewById<android.view.View>(R.id.calc2).visibility = if (one) android.view.View.GONE else android.view.View.VISIBLE
                                    }
                                }
                            }, modifier = Modifier.size(w.dp, h.dp))
                        }
                    } else Panel(accent = accent) {
                        SectionLabel("Channels (${chans.size})", accent)
                        LiquidityTotals(chans)
                        chans.forEach { c ->
                            Spacer(Modifier.height(6.dp))
                            Text(c.peerAlias.ifBlank { c.peer.take(16) + "…" } + "  " + groupSats(c.capacity) + " sats", style = MaterialTheme.typography.bodySmall, color = TextMain)
                            LiquidityBar(c, accent)
                            Text((if (c.active) "active" else "offline") + " · can send " + groupSats(c.sendable) + " · can receive " + groupSats(c.receivable),
                                style = MaterialTheme.typography.bodySmall, color = if (c.active) TextSoft else Warn)
                            Text("yours " + groupSats(c.local) + " · reserve kept in the channel: " + groupSats(c.localReserve) + " yours, " +
                                groupSats(c.remoteReserve) + " theirs", style = MaterialTheme.typography.labelSmall, color = TextFaint)
                        }
                    }
                }
            }
        }
    }
}
