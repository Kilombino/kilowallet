package com.kilombino.pyblockwatch.ui

import android.os.Bundle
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.data.Scanner
import com.kilombino.pyblockwatch.ui.i18n.I18n

/**
 * Debug builds only, for screenshots: the tab row with its count badges and the MINED list with made-up
 * rewards at very different depths, in any language and unit, with no wallet and no network.
 * `adb shell am start -n com.kilombino.pyblockwatch/.ui.TabsPreviewActivity --es lang de --ez btc true
 *  --ei activity 1234 --ei coins 380 --ei mined 380`
 */
class TabsPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        I18n.init(this)
        I18n.lang.value = intent.getStringExtra("lang") ?: I18n.EN
        BalanceUnit.init(this)
        BalanceUnit.set(intent.getBooleanExtra("btc", false))
        // Amounts shown (street mode is for the real wallet).
        runCatching {
            val f = StreetMode::class.java.getDeclaredField("hidden\$delegate"); f.isAccessible = true
            @Suppress("UNCHECKED_CAST") (f.get(StreetMode) as androidx.compose.runtime.MutableState<Boolean>).value = false
        }
        val counts = mapOf(
            WalletTabsLogic.Tab.ACTIVITY to intent.getIntExtra("activity", 1234),
            WalletTabsLogic.Tab.COINS to intent.getIntExtra("coins", 380),
            WalletTabsLogic.Tab.MINED to intent.getIntExtra("mined", 380),
        )
        val tip = 985_200
        // From one 6 confirmations short of spendable to one mined in the last block; 6 480 and 25 920 maturities.
        val heights = listOf(978_728, 979_000, 979_601, 979_919, 981_500, 983_000, 984_400, 985_100, 985_200)
        val coins = heights.mapIndexed { i, h ->
            Scanner.ImmatureCoin(Scanner.SpendableUtxo("%064x".format(i + 1), 0, 1_906_000L + i * 1_000, 0, 3, h), Scanner.maturesAt(h))
        }
        val im = Scanner.Immature(tip, coins.sortedBy { it.maturesAt }, 600.0)
        setContent {
            PyBlockWatchTheme {
                val accent = Color(Chain.BLAKE2B.accent)
                val tab = mutableStateOf(WalletTabsLogic.Tab.MINED)
                Column(Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Spacer(Modifier.height(24.dp))
                    Panel(accent = accent) {
                        WalletTabRow(tab.value, counts, accent) { tab.value = it }
                        Spacer(Modifier.height(10.dp))
                        MinedList(im, tip, Chain.BLAKE2B, accent, { "bc1q58rx…preview  ·  m/84'/0'/0'/0/3" }) { }
                    }
                }
            }
        }
    }
}
