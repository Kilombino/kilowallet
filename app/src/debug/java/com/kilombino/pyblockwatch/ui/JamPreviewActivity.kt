package com.kilombino.pyblockwatch.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.crypto.ScriptType
import com.kilombino.pyblockwatch.data.AddressRow
import com.kilombino.pyblockwatch.data.JamLedger
import com.kilombino.pyblockwatch.data.JoinMarket
import com.kilombino.pyblockwatch.data.Scanner
import com.kilombino.pyblockwatch.data.TxConf
import com.kilombino.pyblockwatch.ui.i18n.I18n

/**
 * Debug builds only, for screenshots: the JoinMarket tab's jar picker, ACTIVITY · COINS · MINED · ADDRESSES and
 * 5 JARS · EARNINGS · BONDS (1.8.0) on a made-up wallet: the public "abandon … about" test keys, invented
 * movements, coins, a mined reward, maker earnings and two bonds. No network.
 * `adb shell am start -n com.kilombino.pyblockwatch/.ui.JamPreviewActivity --es lang es --ei jar -1 --es tab COINS --es bottom JARS`
 */
class JamPreviewActivity : ComponentActivity() {
    private val vm: WalletViewModel by viewModels()
    private val jvm: JamViewModel by viewModels()

    // JoinMarket-NG's get_account_zpub(0..4) for the BIP-39 test words "abandon ×11 about" (as in JoinMarketTest).
    private val zpubs = listOf(
        "zpub6rFR7y4Q2AijBEqTUquhVz398htDFrtymD9xYYfG1m4wAcvPhXNfE3EfH1r1ADqtfSdVCToUG868RvUUkgDKf31mGDtKsAYz2oz2AGutZYs",
        "zpub6rFR7y4Q2AijF6Gk1bofHLs1d66hKFamhXWdWBup1Em25wfabZqkDqvaieV63fDQFaYmaatCG7jVNUpUiM2hAMo6SAVHcrUpSnHDpNzucB7",
        "zpub6rFR7y4Q2AijHxf5H8YD9SZ1S1hrLi3PmbR9iJeVVZSJmK8R86EPCwBhyTaycoeXEVqLigViktQUy2tt3yLnvcZ7BcXz9QxHrLjaTeJn3xL",
        "zpub6rFR7y4Q2AijKtJ66XKz29oDCtvXLTHgJ71fjNCS5kWGi97AcTfHkPPxL9GNPzR2TaqfcJx2WrcfQEHCjx7LcJz3jwwvQm4D1fcW7aiGxfT",
        "zpub6rFR7y4Q2AijM8GBWicX3FmPEK8juiGC1TueN7qQzGFLTKQbFrQsgBwrco3DgKidS4DwYUC12UULUux5XvPtgzmy1HoDpDhGABnnEyBQzsL",
    )

    private fun fixture(): JamUi {
        val tip = 990_400
        val now = System.currentTimeMillis() / 1000
        val export = JoinMarket.Export("mainnet", zpubs, listOf(JoinMarket.Bond(82, 1_793_491_200), JoinMarket.Bond(70, now - 30 * 86_400)))
        // Each jar's first addresses: [jar][branch][index] → (address, script hash).
        val derived = zpubs.map { z -> (0..1).map { b -> Scanner.derivedRange(JoinMarket.parseKey(z), ScriptType.P2WPKH, b, 4) } }
        fun addr(j: Int, b: Int, i: Int) = derived[j][b][i].first
        fun txid(n: Int) = "%02x".format(n).repeat(32)
        // Coins: (jar, branch, index, value, confirmations, coinbase).
        val spec = listOf(
            listOf(0, 0, 0, 1_250_000, 412, 0), listOf(0, 0, 0, 380_000, 37, 0), listOf(0, 1, 0, 50_731, 2, 0),
            listOf(1, 0, 0, 3_125_000_000L, 1_240, 1), listOf(1, 0, 1, 2_010_000, 0, 0),
            listOf(2, 0, 0, 500_000, 95, 0), listOf(2, 0, 1, 500_000, 95, 0), listOf(2, 1, 0, 81_250, 95, 0),
            listOf(3, 0, 2, 750_000, 6, 0))
        val coins = spec.mapIndexed { n, s ->
            val (j, b, i) = Triple(s[0].toInt(), s[1].toInt(), s[2].toInt())
            JamLedger.Coin(txid(n + 1), n % 3, s[3].toLong(), addr(j, b, i), "m/84'/0'/$j'/$b/$i", j, b,
                s[4].toInt(), s[4].toInt() == 0, s[5].toInt() == 1)
        }
        val bonds = JoinMarket.bondScripts(export)
        val bondCoins = listOf(JamLedger.Coin(txid(40), 0, 5_000_000, bonds[0].address, bonds[0].path, 0, JoinMarket.BOND_BRANCH, 2_100, false),
            JamLedger.Coin(txid(41), 0, 1_000_000, bonds[1].address, bonds[1].path, 0, JoinMarket.BOND_BRANCH, 9_000, false))
        val all = coins + bondCoins
        val rows = zpubs.indices.flatMap { j -> (0..1).flatMap { b -> (0 until 4).map { i ->
            val a = addr(j, b, i)
            val held = all.filter { it.address == a }.sumOf { it.value }
            AddressRow(b, i, a, "m/84'/0'/$j'/$b/$i", derived[j][b][i].second,
                confirmed = all.filter { it.address == a && !it.pending }.sumOf { it.value },
                unconfirmed = all.filter { it.address == a && it.pending }.sumOf { it.value },
                txCount = if (held > 0) 2 else if (i == 3 && b == 0 && j == 0) 1 else 0, jar = j)
        } } } + bonds.mapIndexed { k, s -> AddressRow(JoinMarket.BOND_BRANCH, s.bond.timenumber, s.address, s.path, s.scriptHash,
            confirmed = bondCoins[k].value, txCount = 1, jar = 0) }
        val txs = all.map { c -> TxConf(c.txid, c.confirmations, c.pending, c.value) }.sortedBy { if (it.pending) 0 else it.confirmations } +
            listOf(TxConf(txid(60), 500, false, -400_000))
        val nets = all.associate { c -> c.txid to mapOf((c.jar ?: 0) to c.value) } + (txid(60) to mapOf(0 to -400_000L))
        val joins = listOf(JamLedger.MakerJoin(txid(6), 412, 2, 500_000, 7, 95, false), JamLedger.MakerJoin(txid(7), 389, 2, 500_000, 9, 95, false),
            JamLedger.MakerJoin(txid(3), 731, 0, 1_000_000, 5, 2, false))
        val states = bonds.mapIndexed { k, s -> JoinMarket.BondState(s, bondCoins[k].value, bondCoins[k].txid, tip - bondCoins[k].confirmations + 1,
            now - bondCoins[k].confirmations * 600L) }
        return JamUi(export = export, phase = ScanPhase.Complete, rows = rows, txs = txs, height = tip, bonds = states, jarNets = nets,
            coins = JamLedger.Coins(all, true), earnings = JamLedger.Earnings(joins))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        I18n.init(this)
        I18n.lang.value = intent.getStringExtra("lang") ?: I18n.EN
        BalanceUnit.init(this)
        runCatching {
            val f = StreetMode::class.java.getDeclaredField("hidden\$delegate"); f.isAccessible = true
            @Suppress("UNCHECKED_CAST") (f.get(StreetMode) as androidx.compose.runtime.MutableState<Boolean>).value = false
        }
        val js = fixture()
        val startJar = intent.getIntExtra("jar", -1).takeIf { it in 0..4 }
        val tab = intent.getStringExtra("tab")
        val bottom = intent.getStringExtra("bottom")
        // 1.8.1: `--es send one|several` opens SEND FROM THE JARS WITH SEEDSIGNER with made-up coins.
        val send = intent.getStringExtra("send")
        if (send != null) {
            jvm.showForPreview(js)
            jvm.startJarSpend(if (send == "one") 2 else 0)
            val ids = jvm.spendableJarCoins().filter { if (send == "one") it.jar == 2 else it.jar == 0 || it.jar == 2 }
                .map { "${it.coin.txid}:${it.coin.vout}" }.toSet()
            jvm.editJarDraft { it.copy(picked = ids, destination = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", amount = "600000", feeRate = 2.0) }
            if (intent.getStringExtra("step") == "qr") jvm.makeJarPsbt()
        }
        setContent {
            PyBlockWatchTheme {
                val accent = JamTeal
                var jar by remember { mutableStateOf(startJar) }
                Column(Modifier.fillMaxSize().background(ScreenBrush).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Spacer(Modifier.height(24.dp))
                    if (send != null) JarSpendDialog(jvm, accent)
                    if (bottom == null) JamWalletTabs(js, vm, accent, jar, onJar = { jar = it }, initialTab = tab) { }
                    JamBottomTabs(js, accent, jar, onJar = { jar = it }, initialTab = bottom,
                        earnings = { EarnsContent(js, jar, accent, "https://mempool.kilombino.com", vm) },
                        bonds = { BondsContent(js, jvm, accent) { } })
                }
            }
        }
    }
}
