package com.kilombino.pyblockwatch.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.crypto.Bip32Priv
import com.kilombino.pyblockwatch.crypto.Bip39
import com.kilombino.pyblockwatch.crypto.ScriptType
import com.kilombino.pyblockwatch.ln.LnOtherChain
import com.kilombino.pyblockwatch.ui.i18n.I18n
import com.kilombino.pyblockwatch.ui.i18n.Text

/**
 * Debug builds only, for screenshots (1.8.0), with the public test words "abandon … about" and made-up coins:
 * `adb shell am start -n com.kilombino.pyblockwatch/.ui.LnRecoverPreviewActivity --es show fund|intro|own|other|review|sent|howto|howto-os|howto-errors --es lang es`
 */
class LnRecoverPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        I18n.init(this)
        I18n.lang.value = intent.getStringExtra("lang") ?: I18n.EN
        BalanceUnit.init(this)
        runCatching {
            val f = StreetMode::class.java.getDeclaredField("hidden\$delegate"); f.isAccessible = true
            @Suppress("UNCHECKED_CAST") (f.get(StreetMode) as androidx.compose.runtime.MutableState<Boolean>).value = false
        }
        val show = intent.getStringExtra("show") ?: "own"
        val master = LnOtherChain.master(Bip39.toSeed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" ")))
        val coins = listOf(
            LnOtherChain.Coin(LnOtherChain.key(master, "m/86'/0'/0'/0", ScriptType.P2TR, 24), "c1".repeat(32), 0, 50_000, 930_100),
            LnOtherChain.Coin(LnOtherChain.key(master, "m/86'/0'/0'/1", ScriptType.P2TR, 3), "d2".repeat(32), 1, 7_000, 930_200))
        val found = LnOtherChain.Found(coins, emptyList(), listOf(LnOtherChain.Coin(coins[0].key, "e3".repeat(32), 0, 120_000, 930_000)), 26, 2, 186)
        val own = Bip32Priv.derivePath(Bip32Priv.fromSeed(Bip39.toSeed("legal winner thank year wave sausage worth useful legal winner thank yellow".split(" "))),
            "m/84'/0'/0'/0/0").let { com.kilombino.pyblockwatch.crypto.Address.encode(it.publicKey(), ScriptType.P2WPKH) }
        val phase = when (show) {
            "intro" -> LnRecoverPhase.Idle
            "sent" -> LnRecoverPhase.Sent("9f".repeat(32))
            else -> LnRecoverPhase.Review(found)
        }
        val fee: (String, Double) -> Long? = { to, r -> runCatching { LnOtherChain.fee(coins, com.kilombino.pyblockwatch.crypto.Address.decodeToScriptPubKey(to), r) }.getOrNull() }
        setContent {
            PyBlockWatchTheme {
                val accent = Color(0xFFF7B500)
                if (show.startsWith("howto")) Box(Modifier.fillMaxSize().background(ScreenBrush)) {
                    NodeGuide(Color(com.kilombino.pyblockwatch.chain.Chain.BLAKE2B.accent), {}, startOs = show == "howto-os", errors = show == "howto-errors")
                } else Column(Modifier.fillMaxSize().background(ScreenBrush).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Spacer(Modifier.height(24.dp))
                    if (show == "fund") Panel(accent = accent) {
                        SectionLabel("Fund the node", accent)
                        Spacer(Modifier.height(6.dp))
                        Explain("Channels are opened from the node's own on-chain coins. Send to this address from the BTC tab (or anywhere), then open a channel once it confirms.")
                        Spacer(Modifier.height(8.dp))
                        WarnBox(FUND_ONLY_BTC)
                        Spacer(Modifier.height(8.dp))
                        Column(Modifier.padding(0.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            QrImage("bitcoin:" + coins[0].key.address, 200)
                            Text(coins[0].key.address, style = MaterialTheme.typography.bodySmall, color = TextMain)
                        }
                        Text("↩ Recover coins sent from the other chain", color = accent, style = MaterialTheme.typography.bodySmall)
                    } else LnRecoverContent(phase, accent, consent = show != "intro", ownAddress = own, fee = fee,
                        onAllow = {}, onScan = {}, onSign = { _, _ -> }, onClose = {},
                        startOther = show == "other", startAddress = intent.getStringExtra("addr") ?: "", startReview = show == "review")
                }
            }
        }
    }
}
