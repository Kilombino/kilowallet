package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.data.JamLedger
import com.kilombino.pyblockwatch.data.JoinMarket
import com.kilombino.pyblockwatch.ui.WalletTabsLogic.Tab
import com.kilombino.pyblockwatch.ui.i18n.Text

/**
 * The jar the JoinMarket tab's ACTIVITY · COINS · MINED · ADDRESSES show: ALL JARS or one of the five, by name
 * (JoinMarket's own names, never translated, as Jam shows them). Scrolls sideways on a narrow phone.
 */
@Composable
internal fun JarPicker(jar: Int?, accent: Color, onJar: (Int?) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf<Int?>(null) + JoinMarket.JARS.indices).forEach { j ->
            val on = j == jar
            Box(Modifier.clip(RoundedCornerShape(50)).background(if (on) accent else accent.copy(alpha = 0.12f))
                .clickable { onJar(j) }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                if (j == null) Text("ALL JARS", style = MaterialTheme.typography.labelMedium, color = if (on) Ink else accent,
                    fontWeight = FontWeight.Bold)
                else androidx.compose.material3.Text(JoinMarket.JARS[j], style = MaterialTheme.typography.labelMedium,
                    color = if (on) Ink else accent, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * The JoinMarket wallet's tabs, as the hot wallet's (1.8.0): ACTIVITY (the movements), COINS (by address, with
 * their confirmations), MINED (rewards still maturing) and ADDRESSES (in derivation order), each for the jar
 * picked above them or for all of them. Read-only like the rest of this wallet: everything opens its details.
 * [vm] only for the explorer and the movement windows.
 */
@Composable
internal fun JamWalletTabs(js: JamUi, vm: WalletViewModel, accent: Color, jar: Int?, onJar: (Int?) -> Unit,
                           initialTab: String? = null, onOpenCoin: (JamLedger.Coin) -> Unit) {
    var tabName by rememberSaveable { mutableStateOf(initialTab ?: Tab.ACTIVITY.name) }
    val tab = runCatching { Tab.valueOf(tabName) }.getOrDefault(Tab.ACTIVITY)
    val moves = remember(js, jar) { JamTabsLogic.moves(js, jar) }
    val coins = remember(js, jar) { JamTabsLogic.coins(js, jar) }
    val mined = remember(js, jar) { JamTabsLogic.mined(js, jar, js.height) }
    Panel(accent = accent) {
        JarPicker(jar, accent, onJar)
        Spacer(Modifier.height(8.dp))
        WalletTabRow(tab, mapOf(Tab.ACTIVITY to moves.size, Tab.COINS to coins.size, Tab.MINED to mined.coins.size), accent) { tabName = it.name }
        Spacer(Modifier.height(10.dp))
        val explorer = vm.explorerFor(Chain.BLAKE2B)
        when (tab) {
            Tab.ACTIVITY -> if (moves.isEmpty()) Explain("No movements yet.")
                else MovementList(moves, accent, explorer, vm, isHot = false, balance = JamTabsLogic.balance(js, jar), inTab = true, tagsFor = MovementTags.JAM)
            Tab.COINS -> JamCoinsTab(js, coins, accent, onOpenCoin)
            Tab.MINED -> JamMinedTab(js, vm, mined, accent)
            Tab.ADDRESSES -> JamAddressesTab(js, vm, jar, accent)
        }
    }
}

private fun jamConf(c: JamLedger.Coin) = if (c.pending) "in mempool · 0 conf" else "${c.confirmations} conf" + if (c.confirmations >= 6) "  ✓" else ""

/** Where a coin sits: its jar and branch, or the fidelity bond. */
private fun jamWhere(c: JamLedger.Coin): String = if (c.bond) "🔒 fidelity bond"
    else JoinMarket.jarName(c.jar ?: 0) + " · " + if (c.chainIndex == 0) "receive" else "change"

@Composable
private fun JamCoinsTab(js: JamUi, coins: List<JamLedger.Coin>, accent: Color, onOpen: (JamLedger.Coin) -> Unit) {
    if (coins.isEmpty()) { Explain("No coins in this jar."); return }
    Text("${coins.size} coins · tap one for its details", style = MaterialTheme.typography.bodySmall, color = TextFaint)
    Spacer(Modifier.height(4.dp))
    val groups = remember(coins) { JamTabsLogic.coinGroups(coins) }
    var unfolded by remember { mutableStateOf(setOf<String>()) }
    var shown by remember(coins) { mutableStateOf(WalletTabsLogic.PAGE) }
    @Composable fun coinRow(c: JamLedger.Coin, inner: Boolean) {
        Row(Modifier.padding(start = if (inner) 16.dp else 0.dp).itemCard { onOpen(c) }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (inner) Text("${c.txid.take(8)}…:${c.vout}", style = MaterialTheme.typography.bodySmall, color = TextSoft)
                else {
                    Text(shortAddress(c.address), style = MaterialTheme.typography.bodyMedium, color = TextMain)
                    Text("${c.path}  ·  ${jamWhere(c)}", style = MaterialTheme.typography.bodySmall, color = TextFaint)
                }
                if (c.coinbase) Text("⛏ mined reward", style = MaterialTheme.typography.bodySmall, color = Warn)
                CoinLabelLine("${c.txid}:${c.vout}")
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(street(BalanceUnit.amount(c.value, Chain.BLAKE2B)), style = MaterialTheme.typography.bodyMedium,
                    color = accent, fontWeight = FontWeight.Bold)
                Text(jamConf(c), style = MaterialTheme.typography.bodySmall,
                    color = if (c.pending) Warn else if (c.confirmations >= 6) Good else TextSoft)
            }
        }
    }
    groups.take(shown).forEach { (addr, l) ->
        if (l.size == 1) { coinRow(l[0], inner = false); return@forEach }
        val isOpen = addr in unfolded
        Row(Modifier.itemCard { unfolded = if (isOpen) unfolded - addr else unfolded + addr }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(shortAddress(addr), style = MaterialTheme.typography.bodyMedium, color = TextMain)
                Text("${l[0].path}  ·  ${jamWhere(l[0])}", style = MaterialTheme.typography.bodySmall, color = TextFaint)
                Text((if (isOpen) "▾ " else "▸ ") + "${l.size} coins", style = MaterialTheme.typography.bodySmall, color = accent,
                    modifier = Modifier.padding(vertical = 2.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(street(BalanceUnit.amount(l.sumOf { it.value }, Chain.BLAKE2B)), style = MaterialTheme.typography.bodyMedium,
                color = accent, fontWeight = FontWeight.Bold)
        }
        if (isOpen) l.forEach { coinRow(it, inner = true) }
    }
    MoreButton(groups.size - shown, accent) { shown += WalletTabsLogic.PAGE }
    // Some transaction was not at hand: the list may be short (or keep a coin already spent).
    if (!js.coins.complete) Text("Not every transaction is at hand yet: pull down to refresh.", style = MaterialTheme.typography.bodySmall, color = Warn)
}

@Composable
private fun JamMinedTab(js: JamUi, vm: WalletViewModel, im: com.kilombino.pyblockwatch.data.Scanner.Immature, accent: Color) {
    if (im.coins.isEmpty()) {
        Explain("No mined rewards maturing. A reward of a block mined to this wallet shows here, with its confirmations, until it can be spent.")
        return
    }
    var open by remember { mutableStateOf<WalletTabsLogic.MinedRow?>(null) }
    fun coinOf(c: com.kilombino.pyblockwatch.data.Scanner.ImmatureCoin) = js.coins.coins.firstOrNull { it.txid == c.coin.txid && it.vout == c.coin.vout }
    open?.let { r ->
        val m = r.maturity
        val coin = coinOf(r.coin)
        TxDetailDialog(r.coin.coin.txid, accent, vm.explorerFor(Chain.BLAKE2B),
            status = "mined reward · output ${r.coin.coin.vout} · ${m.confirmations} of ${m.needed} confirmations",
            onSpeedUp = null, onClose = { open = null }, vm = vm, chain = Chain.BLAKE2B,
            extra = {
                Text(street(BalanceUnit.amount(r.coin.coin.value, Chain.BLAKE2B)), style = MaterialTheme.typography.bodyMedium, color = TextMain)
                Text("spendable from block ${m.maturesAt} (~${approxDay(im, m.maturesAt)})", style = MaterialTheme.typography.bodySmall, color = Warn)
                coin?.let { c ->
                    Text("${c.path} · ${jamWhere(c)}", style = MaterialTheme.typography.bodySmall, color = TextFaint)
                    SelectionContainer { Text(c.address, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = TextSoft) }
                }
            })
    }
    MinedList(im, js.height, Chain.BLAKE2B, accent, { c -> coinOf(c)?.let { "${shortAddress(it.address)}  ·  ${jamWhere(it)}" } }) { open = it }
}

@Composable
private fun JamAddressesTab(js: JamUi, vm: WalletViewModel, jar: Int?, accent: Color) {
    val list = remember(js, jar) { JamTabsLogic.addresses(js, jar) }
    if (list.isEmpty()) { Explain("No addresses looked at yet: pull down to refresh."); return }
    var open by remember { mutableStateOf<JamTabsLogic.Entry?>(null) }
    open?.let { e ->
        val coins = js.coins.coins.filter { it.address == e.row.address }
        TxDetailDialog(e.row.address, accent, vm.explorerFor(Chain.BLAKE2B),
            status = "${e.row.path} · " + if (e.row.total > 0) "used · " + street(BalanceUnit.amount(e.row.total, Chain.BLAKE2B))
                else if (e.row.isUsed) "used · empty now" else "unused",
            onSpeedUp = null, onClose = { open = null }, vm = vm, chain = Chain.BLAKE2B, kind = "address",
            extra = if (coins.isEmpty()) null else ({
                coins.forEach { c ->
                    Text(street(BalanceUnit.amount(c.value, Chain.BLAKE2B)) + " · " + jamConf(c) + " · ${c.txid.take(8)}…:${c.vout}",
                        style = MaterialTheme.typography.bodySmall, color = TextSoft)
                }
            }))
    }
    val (used, funded, fresh) = remember(list) { JamTabsLogic.addressSummary(list) }
    Text("$used used · $funded with balance · $fresh unused", style = MaterialTheme.typography.bodySmall, color = TextSoft)
    Text("In derivation order. Tap an address to copy it or open it on the explorer.", style = MaterialTheme.typography.bodySmall, color = TextFaint)
    Spacer(Modifier.height(4.dp))
    var shown by remember(list) { mutableStateOf(WalletTabsLogic.PAGE) }
    var lastHeader: String? = null
    list.take(shown).forEachIndexed { i, e ->
        if (e.heading != lastHeader) {
            if (i > 0) Spacer(Modifier.height(6.dp))
            SectionLabel(e.heading, TextSoft)
            lastHeader = e.heading
        }
        val r = e.row
        Row(Modifier.fillMaxWidth().clickable { open = e }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(shortAddress(r.address), style = MaterialTheme.typography.bodyMedium, color = if (r.isUsed && r.total == 0L) TextSoft else TextMain)
                Text("#${r.index} · " + if (r.total > 0) "used · has balance" else if (r.isUsed) "used · empty now" else "unused",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (r.total > 0) accent else if (r.isUsed) TextFaint else Good)
            }
            Text(if (r.total > 0) street(BalanceUnit.amount(r.total, Chain.BLAKE2B)) else "—",
                style = MaterialTheme.typography.bodyMedium, color = if (r.total > 0) accent else TextFaint,
                fontWeight = if (r.total > 0) FontWeight.Bold else null)
        }
    }
    MoreButton(list.size - shown, accent) { shown += WalletTabsLogic.PAGE }
}

/**
 * The bottom of the JoinMarket tab (1.8.0): 5 JARS (each jar's balance, and what it earned as a maker; tapping one
 * picks it for the tabs above), EARNINGS (what the wallet earned as a maker, for the picked jar or all) and BONDS
 * (the fidelity bonds with their locktime and unlock). [earnings] and [bonds] are the screen's own sections.
 */
@Composable
internal fun JamBottomTabs(js: JamUi, accent: Color, jar: Int?, onJar: (Int?) -> Unit, initialTab: String? = null,
                           earnings: @Composable () -> Unit, bonds: @Composable () -> Unit) {
    var tabName by rememberSaveable { mutableStateOf(initialTab ?: JamTabsLogic.Bottom.JARS.name) }
    val tab = runCatching { JamTabsLogic.Bottom.valueOf(tabName) }.getOrDefault(JamTabsLogic.Bottom.JARS)
    Panel(accent = accent) {
        Row(Modifier.fillMaxWidth()) {
            JamTabsLogic.Bottom.entries.forEach { t ->
                val on = t == tab
                Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { tabName = t.name }.padding(top = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t.label, style = MaterialTheme.typography.labelMedium, color = if (on) accent else TextSoft,
                        fontWeight = if (on) FontWeight.Bold else null, maxLines = 1, softWrap = false)
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth(0.8f).height(2.dp).clip(RoundedCornerShape(1.dp))
                        .background(if (on) accent else Color.Transparent))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(TextFaint.copy(alpha = 0.25f)))
        Spacer(Modifier.height(10.dp))
        when (tab) {
            JamTabsLogic.Bottom.JARS -> JarsList(js, accent, jar, onJar)
            JamTabsLogic.Bottom.EARNINGS -> earnings()
            JamTabsLogic.Bottom.BONDS -> bonds()
        }
    }
}

/** The five jars with their balances and what each earned as a maker; the picked one in the accent. */
@Composable
private fun JarsList(js: JamUi, accent: Color, jar: Int?, onJar: (Int?) -> Unit) {
    JoinMarket.JARS.forEachIndexed { j, name ->
        val on = j == jar
        val earned = js.earnings.forJar(j)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) accent.copy(alpha = 0.12f) else Color.Transparent)
            .clickable { onJar(if (on) null else j) }.padding(horizontal = 6.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                // JoinMarket's own names for the jars: never translated (Jam shows them as they are).
                androidx.compose.material3.Text(name, style = MaterialTheme.typography.bodyLarge, color = if (on) accent else TextMain)
                Text("jar #$j · m/84'/0'/$j'", style = MaterialTheme.typography.bodySmall, color = TextFaint)
                if (earned.count > 0) Text(street("+" + groupSats(earned.total) + " sats") + " · " +
                    if (earned.count == 1) "1 CoinJoin as a maker" else "${earned.count} CoinJoins as a maker",
                    style = MaterialTheme.typography.bodySmall, color = Good)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(street(BalanceUnit.amount(js.jarTotal(j), Chain.BLAKE2B)), style = MaterialTheme.typography.bodyMedium,
                    color = if (js.jarTotal(j) > 0) TextMain else TextFaint, fontWeight = FontWeight.Bold)
                Text("${js.jarCoins(j).size} coins", style = MaterialTheme.typography.bodySmall, color = TextFaint)
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    Text("Tap a jar to see its activity, coins and addresses above.", style = MaterialTheme.typography.bodySmall, color = TextFaint)
}
