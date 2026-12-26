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
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.coinjoin.CoinjoinTx
import com.kilombino.pyblockwatch.coinjoin.PoolSession
import com.kilombino.pyblockwatch.crypto.Address
import com.kilombino.pyblockwatch.crypto.ScriptType
import com.kilombino.pyblockwatch.crypto.Secp256k1
import com.kilombino.pyblockwatch.data.Scanner
import com.kilombino.pyblockwatch.ui.i18n.I18n
import com.kilombino.pyblockwatch.ui.i18n.Text
import java.math.BigInteger

/**
 * Debug builds only, for screenshots: RELEASE MY COIN (1.8.0) with made-up rounds and coins, no wallet, no relay.
 * `adb shell am start -n com.kilombino.pyblockwatch/.ui.ReleasePreviewActivity --es lang es --es show cards|dialog|send`
 * cards: a held round within its hour, one past it (RELEASE MY COIN), one releasing 3/6; dialog: the question;
 * send: coin control's held coins and SEND's line while releasing.
 */
class ReleasePreviewActivity : ComponentActivity() {
    private fun pub(k: Long) = Secp256k1.compress(Secp256k1.multiply(BigInteger.valueOf(k), Secp256k1.G))

    /** A v6 round this wallet signed, its time to sign over [ago] seconds ago, with 2 of 3 signatures. */
    private fun heldRound(ago: Long, freed: Boolean = false, confs: Int = -1): PoolSession.State {
        val np = PoolSession.newPool(100_000, 1.0, 5, 2, 2, v3 = true, async = true)
        val coin = CoinjoinTx.Coin("%064x".format(ago), 1, 102_500, pub(11))
        val st = PoolSession.newState(np.terms, false, np.secret, listOf(coin), listOf(BigInteger.valueOf(11)), listOf("m/84'/0'/0'/0/3"),
            listOf(Address.scriptPubKey(pub(12), ScriptType.P2WPKH)), Address.scriptPubKey(pub(13), ScriptType.P2WPKH))
        val now = System.currentTimeMillis() / 1000
        st.phase = PoolSession.Phase.SIGNING; st.phaseDeadline = now - ago; st.reason = PoolSession.SIGNED_WAITING
        st.sigs[coin.outpoint] = "00"; st.sigs["%064x:0".format(ago + 1)] = "00"
        if (freed) { st.freedAt = now - 60; st.releaseTxid = "ab".repeat(32); st.conflictConfs = confs }
        return st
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
        val show = intent.getStringExtra("show") ?: "cards"
        val now = System.currentTimeMillis() / 1000
        val rounds = listOf(heldRound(20 * 60), heldRound(9 * 86_400), heldRound(9 * 86_400, freed = true, confs = 3))
        val held = listOf(
            HeldUtxo(Scanner.SpendableUtxo("c3".repeat(32), 1, 100_000, 0, 3, 984_100), "a", now - 3600, false),
            HeldUtxo(Scanner.SpendableUtxo("d4".repeat(32), 0, 50_000, 0, 5, 985_000), "b", now + 40 * 60, false))
        setContent {
            PyBlockWatchTheme {
                val accent = Color(Chain.BLAKE2B.accent)
                Column(Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Spacer(Modifier.height(24.dp))
                    when (show) {
                        "send" -> Panel(accent = accent) {
                            SectionLabel("send", accent)
                            Spacer(Modifier.height(8.dp))
                            Text("Releasing a coin held by a Kilojoin round: this sends it to a new address of your own. " +
                                "The round's transaction can then never go out; it ends here once this one is 6 blocks deep.",
                                color = Warn, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                            Text("Coin control", color = TextMain, style = MaterialTheme.typography.bodyMedium)
                            HeldCoinsList(held, Chain.BLAKE2B) { }
                        }
                        else -> rounds.forEach { st ->
                            Panel(accent = accent) {
                                Text("100 000 sats each", style = MaterialTheme.typography.titleMedium, color = TextMain)
                                Text(heldStatus(st, st.freedAt > 0), style = MaterialTheme.typography.bodySmall, color = accent)
                                Spacer(Modifier.height(6.dp))
                                HeldRoundView(st, st.freedAt > 0, 3, now) { }
                            }
                        }
                    }
                    if (show == "dialog") ReleaseDialog(many = false, pay = false, onDismiss = {}) { }
                }
            }
        }
    }
}
