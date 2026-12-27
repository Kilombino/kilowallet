package com.kilombino.pyblockwatch.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.data.AppUpdater
import com.kilombino.pyblockwatch.data.Store
import com.kilombino.pyblockwatch.data.UpdateCheck
import com.kilombino.pyblockwatch.ui.i18n.I18n
import com.kilombino.pyblockwatch.ui.i18n.Text

/**
 * Debug builds only (1.8.1 hand tests against two regtests, BTC by its node's RPC and Spamcoin by Electrum): the
 * real screens and view model, pointed at local servers reached through `adb reverse`.
 *  - SETUP: BTC = Electrum TCP 127.0.0.1:[btc], Spamcoin = Electrum TCP 127.0.0.1:[sha]; consent to ask Spamcoin;
 *    no header proofs for a BTC sweep (TestSeams, debug builds only).
 *  - WALLET: the hot wallet from [words], stored behind the device credential as always.
 *  - the real "Recover coins sent from Spamcoin" sheet and the real private-key sweep sheet, on the chain picked.
 *  - UPDATE A / B: the in-app updater on an APK served at 127.0.0.1:8099 (a/b.apk) with its hash.
 * `adb shell am start -n com.kilombino.pyblockwatch/.ui.RegtestHarnessActivity --es words "…" --ei btc 50761 --ei sha 50771 --es hashA … --es hashB …`
 */
class RegtestHarnessActivity : FragmentActivity() {
    private val vm: WalletViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        I18n.init(this)
        val words = intent.getStringExtra("words")?.trim()?.split(Regex("\\s+")).orEmpty()
        val btc = intent.getIntExtra("btc", 50761); val sha = intent.getIntExtra("sha", 50771)
        val hashA = intent.getStringExtra("hashA"); val hashB = intent.getStringExtra("hashB")
        setContent {
            PyBlockWatchTheme {
                val state by vm.state.collectAsState()
                val upd by AppUpdater.state.collectAsState()
                var log by remember { mutableStateOf("") }
                val accent = Color(0xFFF7B500)
                Column(Modifier.fillMaxSize().background(ScreenBrush).verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("HARNESS · hot=${state.isHot} · selected=${state.selected} · " +
                        "BTC rows=${state.chains[Chain.BLAKE2B]?.rows?.size} · SHA rows=${state.chains[Chain.SHA256]?.rows?.size}",
                        color = TextMain, style = MaterialTheme.typography.bodySmall)
                    Text("updater: $upd", color = TextMain, style = MaterialTheme.typography.bodySmall)
                    if (log.isNotEmpty()) Text(log, color = Warn, style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = {
                            val s = Store(this@RegtestHarnessActivity, Store.HOT)
                            // BTC by Electrum too: a node's RPC wallet takes only mainnet keys (xpub), not on a regtest.
                            s.useRpc = false; s.setCustomEndpoint(Chain.BLAKE2B, "127.0.0.1", btc)
                            s.setCustomEndpoint(Chain.SHA256, "127.0.0.1", sha); s.spamchainAccepted = true
                            com.kilombino.pyblockwatch.data.TestSeams.skipSweepSpv = true
                            vm.allowOtherChainLookups(); log = "setup done"
                        }) { Text("SETUP") }
                        TextButton(onClick = {
                            val c = runCatching { com.kilombino.pyblockwatch.data.SeedVault(this@RegtestHarnessActivity).encryptCipher() }
                                .getOrElse { log = "cipher: ${it.message}"; return@TextButton }
                            Biometric.authenticate(this@RegtestHarnessActivity, "Store the words", "test wallet", c,
                                onSuccess = { ok -> vm.createHotWallet(words, "", ok, onDone = { log = "wallet created" }, onError = { e -> log = "wallet: $e" }) },
                                onError = { log = "auth: $it" })
                        }) { Text("WALLET") }
                        TextButton(onClick = { vm.select(Chain.BLAKE2B); vm.scan(Chain.BLAKE2B) }) { Text("BTC") }
                        TextButton(onClick = { vm.select(Chain.SHA256); vm.scan(Chain.SHA256) }) { Text("SPAM") }
                    }
                    Row {
                        TextButton(onClick = { AppUpdater.reset(); AppUpdater.start(this@RegtestHarnessActivity,
                            UpdateCheck.Release("9.9.9", "http://127.0.0.1:8099/", "http://127.0.0.1:8099/a.apk", hashA)) }) { Text("UPDATE A") }
                        TextButton(onClick = { AppUpdater.reset(); AppUpdater.start(this@RegtestHarnessActivity,
                            UpdateCheck.Release("9.9.9", "http://127.0.0.1:8099/", "http://127.0.0.1:8099/b.apk", hashB)) }) { Text("UPDATE B") }
                    }
                    LnRecoverSheet(vm, accent) {}
                    SweepSheet(vm, accent) {}
                }
            }
        }
    }
}
