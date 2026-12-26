package com.kilombino.pyblockwatch.ui

import android.content.ClipboardManager
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.ui.i18n.I18n
import com.kilombino.pyblockwatch.ui.i18n.Text

/**
 * Debug builds only (issues #7 and #14), with no wallet and no network:
 * - `--es screen paycode` (default): an invoice with a 96-q feature run and an offer with a long
 *   zero run, through the same [PayCodeBlock] as Lightning → INVOICE; READ CLIPBOARD reads back
 *   what COPY put there and compares it with the source, byte for byte (also in logcat, tag
 *   PayCodePreview). `--ez broken true` shows the same invoice with 2 more q's.
 * - `--es screen node`: the "One person, one node" dialog. `--ez tor true` draws it as on an arm64
 *   phone (Tor available), for an emulator that has no Arti.
 * `adb shell am start -n <appId>/com.kilombino.pyblockwatch.ui.PayCodePreviewActivity --es screen node --es lang es`
 */
class PayCodePreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        I18n.init(this)
        I18n.lang.value = intent.getStringExtra("lang") ?: I18n.EN
        if (intent.getBooleanExtra("tor", false)) runCatching {
            val f = com.kilombino.pyblockwatch.chain.Tor::class.java.getDeclaredField("available"); f.isAccessible = true
            f.setBoolean(com.kilombino.pyblockwatch.chain.Tor, true)
        }
        val screen = intent.getStringExtra("screen") ?: "paycode"
        val broken = intent.getBooleanExtra("broken", false)
        val vm = if (screen == "node") ViewModelProvider(this)[WalletViewModel::class.java] else null
        setContent {
            PyBlockWatchTheme {
                val accent = Color(Chain.BLAKE2B.accent)
                if (vm != null) {
                    Column(Modifier.fillMaxSize().background(Color.Black)) {}
                    OwnNodeReminder(vm) {}
                    return@PyBlockWatchTheme
                }
                val inv = if (broken) PayCodeSamples.invoice.replace("9r8y" + "q".repeat(96), "9r8y" + "q".repeat(98)) else PayCodeSamples.invoice
                var readBack by remember { mutableStateOf<String?>(null) }
                Column(Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Spacer(Modifier.height(24.dp))
                    Panel(accent = accent) {
                        SectionLabel("Invoice", accent)
                        PayCodeBlock(inv, accent, 200)
                        TextButton(onClick = {
                            val clip = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
                            Log.i("PayCodePreview", "source=$inv")
                            Log.i("PayCodePreview", "clip=$clip")
                            readBack = when {
                                clip == null -> "clipboard empty"
                                clip == inv || clip == PayCodeSamples.offer -> "clipboard == source: YES, ${clip.length} chars, " +
                                    "longest q run ${Regex("q+").findAll(clip).maxOf { it.value.length }}"
                                else -> "clipboard != source: ${clip.length} vs ${inv.length} chars"
                            }
                        }) { Text("READ CLIPBOARD", color = accent) }
                        readBack?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (it.contains("YES")) Good else Bad) }
                    }
                    Panel(accent = accent) {
                        SectionLabel("Reusable offer (BOLT 12)", accent)
                        PayCodeBlock(PayCodeSamples.offer, accent, 200)
                    }
                }
            }
        }
    }
}

/** The strings of PayCodeTest, made the same way (valid checksum; made-up signature). */
internal object PayCodeSamples {
    private const val CS = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private fun polymod(v: List<Int>): Int {
        val gen = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        var chk = 1
        for (x in v) { val b = chk ushr 25; chk = ((chk and 0x1ffffff) shl 5) xor x; for (i in 0 until 5) if ((b ushr i) and 1 == 1) chk = chk xor gen[i] }
        return chk
    }
    private fun to5(b: ByteArray): List<Int> {
        val out = ArrayList<Int>(); var acc = 0; var bits = 0
        for (x in b) { acc = (acc shl 8) or (x.toInt() and 0xff); bits += 8; while (bits >= 5) { bits -= 5; out += (acc ushr bits) and 31 }; acc = acc and ((1 shl bits) - 1) }
        if (bits > 0) out += (acc shl (5 - bits)) and 31
        return out
    }
    private fun field(t: Char, d: List<Int>) = listOf(CS.indexOf(t), d.size / 32, d.size % 32) + d
    val invoice: String by lazy {
        val r = java.util.Random(7)
        val f = IntArray(103).also { g -> for (b in listOf(8, 14, 17, 25, 512)) g[102 - b / 5] = g[102 - b / 5] or (1 shl (b % 5)) }.toList()
        val data = List(7) { r.nextInt(32) } + field('p', List(52) { r.nextInt(32) }) + field('d', to5("coffee".toByteArray())) +
            field('9', f) + field('s', List(52) { r.nextInt(32) }) + List(104) { r.nextInt(32) }
        val hrp = "lnbc200u"
        val exp = hrp.map { it.code ushr 5 } + 0 + hrp.map { it.code and 31 }
        val mod = polymod(exp + data + List(6) { 0 }) xor 1
        hrp + "1" + (data + List(6) { i -> (mod ushr (5 * (5 - i))) and 31 }).joinToString("") { CS[it].toString() }
    }
    val offer: String by lazy {
        fun tlv(t: Int, v: ByteArray) = byteArrayOf(t.toByte(), v.size.toByte()) + v
        val key = ByteArray(33) { (it * 7 + 2).toByte() }.also { it[0] = 2 }
        "lno1" + to5(tlv(4, ByteArray(60)) + tlv(10, "zaragueles".toByteArray()) + tlv(22, key)).joinToString("") { CS[it].toString() }
    }
}
