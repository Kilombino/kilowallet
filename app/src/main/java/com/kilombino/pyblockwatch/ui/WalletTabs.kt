package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.data.AddressRow
import com.kilombino.pyblockwatch.data.Scanner
import com.kilombino.pyblockwatch.ui.WalletTabsLogic.Kind
import com.kilombino.pyblockwatch.ui.WalletTabsLogic.Tab
import com.kilombino.pyblockwatch.ui.i18n.I18n
import com.kilombino.pyblockwatch.ui.i18n.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The coins of the addresses with balance, with what is marked on them (worked out off the screen). */
private class HeldCoins(
    /** By script hash, as [WalletViewModel.addressCoins] gives them. */
    val byAddress: Map<String, List<Scanner.SpendableUtxo>>,
    /** Every coin with its address, in COINS order ([WalletTabsLogic.coinOrder]). */
    val flat: List<Pair<AddressRow, Scanner.SpendableUtxo>>,
    /** "txid:vout" of the coins that came out of a coinjoin, and of those seated in a pool still waiting for people. */
    val mixed: Set<String>, val seated: Set<String>,
    /** 1.8.1: coins stuck in a pool (a signed round past its time), "txid:vout" → their round. */
    val stuck: Map<String, com.kilombino.pyblockwatch.coinjoin.CoinjoinHub.Held> = emptyMap(),
)

/** One address of ADDRESSES, with its text worked out ([reserved]: a skipped one a coinjoin round holds). */
private class AddressEntry(val slot: WalletTabsLogic.Slot, val address: String, val path: String, val reserved: Boolean)

/**
 * Under RECEIVE and SEND, in simple and advanced mode, hot and watch-only, BTC and the spamchain:
 * ACTIVITY (the movements, as before), COINS (every coin with its address and confirmations), MINED
 * (mined rewards still maturing: n of M confirmations and when they can be spent) and ADDRESSES (every
 * address in derivation order, used or not, with its balance, and unused ones to receive on at the end).
 * Everything opens its details as before (copy, explorer). The tab is kept per wallet and chain.
 * Nothing here waits on the network or a lock while drawing: coins, marks and addresses are looked up
 * in effects, the slow parts off the main thread; long lists draw [WalletTabsLogic.PAGE] rows at a time.
 */
@Composable
internal fun WalletTabs(state: UiState, vm: WalletViewModel, chain: Chain, accent: Color) {
    val cs = state.chains[chain] ?: return
    val wallet = "${state.xpub}/${state.isHot}/${chain.name}"
    var tabName by rememberSaveable(wallet) { mutableStateOf(Tab.ACTIVITY.name) }
    val tab = runCatching { Tab.valueOf(tabName) }.getOrDefault(Tab.ACTIVITY)

    // The coins of the addresses that hold something: looked up again when one changes or confirms and on each block.
    val held = remember(cs.rows) { cs.rows.filter { it.total > 0 && it.jar == null } }
    var coins by remember(wallet) { mutableStateOf<HeldCoins?>(null) }
    LaunchedEffect(wallet, held.map { Triple(it.scriptHash, it.total, it.confirmed) }, cs.height) {
        if (held.isEmpty()) { coins = HeldCoins(emptyMap(), emptyList(), emptySet(), emptySet()); return@LaunchedEffect }
        val by = runCatching { vm.addressCoins(chain, held) }.getOrNull() ?: return@LaunchedEffect
        coins = withContext(Dispatchers.Default) {
            val rowOf = held.associateBy { it.scriptHash }
            val pairs = by.flatMap { (sh, us) -> rowOf[sh]?.let { r -> us.map { r to it } }.orEmpty() }
            val order = WalletTabsLogic.coinOrder(pairs.map { it.second }).withIndex().associate { (i, u) -> "${u.txid}:${u.vout}" to i }
            val btc = chain == Chain.BLAKE2B
            HeldCoins(by, pairs.sortedBy { order["${it.second.txid}:${it.second.vout}"] ?: 0 },
                if (btc) runCatching { vm.mixedOutpoints(pairs.map { it.second }) }.getOrDefault(emptySet()) else emptySet(),
                if (btc) runCatching { vm.seatedInWaitingPools() }.getOrDefault(emptySet()) else emptySet(),
                if (btc) runCatching { vm.stuckCoins() }.getOrDefault(emptyMap()) else emptyMap())
        }
    }
    // Mined rewards still locked (the balance card looks them up too; asked again only when something changed).
    LaunchedEffect(chain, cs.height, cs.total, cs.rows.size) { vm.refreshImmature(chain) }
    val allImmature by vm.immature.collectAsState()
    val im = vm.immatureFor(chain, allImmature)

    Panel(accent = accent) {
        WalletTabRow(tab, mapOf(Tab.ACTIVITY to cs.transactions.size, Tab.COINS to (coins?.flat?.size ?: 0),
            Tab.MINED to (im?.coins?.size ?: 0)), accent) { tabName = it.name }
        Spacer(Modifier.height(10.dp))
        when (tab) {
            Tab.ACTIVITY -> ActivityTab(state, vm, chain, cs, accent)
            Tab.COINS -> CoinsTab(vm, chain, cs, coins, im, accent)
            Tab.MINED -> MinedTab(vm, chain, cs, coins, im, accent)
            Tab.ADDRESSES -> AddressesTab(state, vm, chain, cs, coins, im, accent)
        }
    }
}

/**
 * ACTIVITY · COINS · MINED · ADDRESSES: the chosen one in the accent, underlined; ACTIVITY, COINS and MINED with
 * their count in a bold badge under the name ([WalletTabsLogic.compactCount]: "380", "1.2k"; none while unknown or 0). Each tab
 * takes a quarter of the row at least; when a language's names and the badges need more (a 360 dp phone in
 * German), the row scrolls sideways instead of wrapping or cutting a name.
 */
@Composable
internal fun WalletTabRow(tab: Tab, counts: Map<Tab, Int>, accent: Color, onTab: (Tab) -> Unit) {
    val lang = I18n.lang.value
    val base = MaterialTheme.typography.labelMedium
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val quarter = maxWidth / 4
            // The same letters in every language, made to fit: the app's tracking first, then narrower, then
            // smaller (never under 9 sp) until the four names fit the row; past that the row scrolls sideways.
            val names = Tab.entries.map { I18n.tr(it.label) }
            val label = remember(names, maxWidth, base, density) {
                val room = with(density) { (maxWidth - 6.dp * 4 - 12.dp).toPx() }   // a margin for rounding
                fun need(st: androidx.compose.ui.text.TextStyle) = names.sumOf {
                    maxOf(measurer.measure(it, st.copy(fontWeight = FontWeight.Bold)).size.width,
                        with(density) { quarter.roundToPx() } - with(density) { 6.dp.roundToPx() }).toDouble()
                }
                val wide = base.copy(letterSpacing = 0.6.sp)
                val narrow = base.copy(letterSpacing = 0.sp)
                when {
                    need(wide) <= room -> wide
                    need(narrow) <= room -> narrow
                    else -> {
                        val f = (room / need(narrow)).toFloat()
                        narrow.copy(fontSize = (base.fontSize.value * f).coerceAtLeast(9f).sp)
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Tab.entries.forEach { t ->
                    val on = t == tab
                    Column(Modifier.widthIn(min = quarter).width(IntrinsicSize.Max).clip(RoundedCornerShape(8.dp))
                        .clickable { onTab(t) }.padding(start = 3.dp, end = 3.dp, top = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(t.label, style = label, color = if (on) accent else TextSoft, fontWeight = if (on) FontWeight.Bold else null,
                            maxLines = 1, softWrap = false)
                        // The count under the name, not beside it: the tab is no wider than its name, so four fit
                        // on a 360 dp phone in every language. The same room is kept where there is none.
                        Spacer(Modifier.height(4.dp))
                        val n = counts[t] ?: 0
                        Box(Modifier.height(18.dp), contentAlignment = Alignment.Center) {
                            if (n > 0) Text(WalletTabsLogic.compactCount(n, lang),
                                style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp, fontSize = 12.sp, lineHeight = 14.sp),
                                fontWeight = FontWeight.ExtraBold, color = Ink, maxLines = 1, softWrap = false,
                                modifier = Modifier.clip(CircleShape).background(if (t == Tab.MINED) Warn else if (on) accent else TextSoft)
                                    .padding(horizontal = 7.dp, vertical = 1.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.fillMaxWidth(0.8f).height(2.dp).clip(RoundedCornerShape(1.dp))
                            .background(if (on) accent else Color.Transparent))
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(TextFaint.copy(alpha = 0.25f)))
    }
}

/** "show 50 more of 120": the next page of a long list. */
@Composable
internal fun MoreButton(left: Int, accent: Color, onMore: () -> Unit) {
    if (left <= 0) return
    TextButton(onClick = onMore) {
        Text("show ${minOf(WalletTabsLogic.PAGE, left)} more of $left", style = MaterialTheme.typography.bodySmall, color = accent)
    }
}

private fun branchName(chainIndex: Int) = if (chainIndex == 0) "receive" else "change"

private fun confText(c: Int) = if (c == 0) "in mempool · 0 conf" else "$c conf" + if (c >= 6) "  ✓" else ""

// ------------------------------------------------------------------------------------------ ACTIVITY

@Composable
private fun ActivityTab(state: UiState, vm: WalletViewModel, chain: Chain, cs: ChainState, accent: Color) {
    if (cs.transactions.isEmpty()) {
        Explain("No movements yet.")
        return
    }
    val explorer = vm.explorerFor(chain)
    Text("tap a movement for its details: copy the txid or open it on ${explorer.removePrefix("https://").removePrefix("http://")}",
        style = MaterialTheme.typography.bodySmall, color = TextFaint)
    Spacer(Modifier.height(4.dp))
    MovementList(cs.transactions, accent, explorer, vm, state.isHot, if (chain == Chain.BLAKE2B) "sats" else "poolsats",
        balance = cs.total, inTab = true)
}

// ------------------------------------------------------------------------------------------ COINS

/** The lines under a coin: mixed, seated in a pool, a mined reward still locked. */
@Composable
private fun CoinMarks(u: Scanner.SpendableUtxo, held: HeldCoins, im: Scanner.Immature?) {
    val op = "${u.txid}:${u.vout}"
    if (op in held.mixed) Text("🌀 mixed", style = MaterialTheme.typography.bodySmall, color = Good)
    if (op in held.seated) Text("in a pool waiting for people: sending it leaves that pool", style = MaterialTheme.typography.bodySmall, color = Warn)
    held.stuck[op]?.let { Text(stuckLine(it.releasableFrom), style = MaterialTheme.typography.bodySmall, color = Warn) }
    im?.of(u)?.let { Text(immatureLine(im, it), style = MaterialTheme.typography.bodySmall, color = Warn) }
}

/** An address's details (copy, explorer) with its coins listed, as the addresses with balance opened before. */
@Composable
private fun AddressDialog(vm: WalletViewModel, chain: Chain, address: String, status: String, coins: List<Scanner.SpendableUtxo>,
                          held: HeldCoins?, im: Scanner.Immature?, tip: Int, accent: Color, onClose: () -> Unit) {
    val extra: (@Composable () -> Unit)? = if (coins.isEmpty()) null else {
        {
            coins.forEach { u ->
                Text(street(BalanceUnit.amount(u.value, chain)) + " · " + confText(WalletTabsLogic.confirmations(u.height, tip)) +
                    " · ${u.txid.take(8)}…:${u.vout}", style = MaterialTheme.typography.bodySmall, color = TextSoft)
                if (held != null) CoinMarks(u, held, im)
                // 1.8.13: its label, and the button to add or change it.
                CoinLabelLine("${u.txid}:${u.vout}")
                CoinLabelButton("${u.txid}:${u.vout}", accent)
                // A coin stuck in a pool is spent from here (1.8.1): asked once, then SEND opens with it ticked.
                val st = held?.stuck?.get("${u.txid}:${u.vout}")
                if (st != null && System.currentTimeMillis() / 1000 >= st.releasableFrom) StuckSpendButton(vm, u, st)
            }
        }
    }
    TxDetailDialog(address, accent, vm.explorerFor(chain), status = status, onSpeedUp = null, onClose = onClose,
        vm = vm, chain = chain, kind = "address", extra = extra)
}

@Composable
private fun CoinsTab(vm: WalletViewModel, chain: Chain, cs: ChainState, held: HeldCoins?, im: Scanner.Immature?, accent: Color) {
    if (held == null) { Text("looking up your coins…", style = MaterialTheme.typography.bodySmall, color = TextFaint); return }
    if (held.flat.isEmpty()) { Explain("No coins yet. Each payment you receive is a coin; it shows here with its address and confirmations."); return }
    var open by remember { mutableStateOf<Pair<AddressRow, Scanner.SpendableUtxo>?>(null) }
    open?.let { (row, u) ->
        AddressDialog(vm, chain, row.address,
            "${row.path} · ${branchName(row.chainIndex)} · ${street(BalanceUnit.amount(row.total, chain))}",
            listOf(u), held, im, cs.height, accent) { open = null }
    }
    Text("${held.flat.size} coins · tap one to copy its address or open it on the explorer",
        style = MaterialTheme.typography.bodySmall, color = TextFaint)
    Spacer(Modifier.height(4.dp))
    // Coins on one address together (1.7.6): one row with its total and how many; ▸ opens it coin by coin.
    val rowOf = remember(held) { held.flat.associate { (r, u) -> "${u.txid}:${u.vout}" to r } }
    val groups = remember(held) { WalletTabsLogic.coinGroups(held.flat.map { (r, u) -> r.scriptHash to u }) }
    val wallet = vm.state.value.xpub + "/" + vm.state.value.isHot + "/" + chain.name
    var unfolded by rememberSaveable(wallet) { mutableStateOf("") }
    var shown by remember(held) { mutableStateOf(WalletTabsLogic.PAGE) }
    @Composable fun coinRow(row: AddressRow, u: Scanner.SpendableUtxo, inner: Boolean) {
        val lk = im?.of(u)
        val c = WalletTabsLogic.confirmations(u.height, cs.height)
        Row(Modifier.padding(start = if (inner) 16.dp else 0.dp).itemCard { open = row to u },
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (inner) Text("${u.txid.take(8)}…:${u.vout}", style = MaterialTheme.typography.bodySmall, color = if (lk != null) TextFaint else TextSoft)
                else {
                    Text(shortAddress(row.address), style = MaterialTheme.typography.bodyMedium, color = if (lk != null) TextFaint else TextMain)
                    Text("${row.path}  ·  ${branchName(row.chainIndex)}", style = MaterialTheme.typography.bodySmall, color = TextFaint)
                }
                CoinMarks(u, held, im)
                CoinLabelLine("${u.txid}:${u.vout}")
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(street(BalanceUnit.amount(u.value, chain)), style = MaterialTheme.typography.bodyMedium,
                    color = if (lk != null) TextSoft else accent, fontWeight = FontWeight.Bold)
                Text(confText(c), style = MaterialTheme.typography.bodySmall,
                    color = if (lk != null) TextFaint else if (c == 0) Warn else if (c >= 6) Good else TextSoft)
            }
        }
    }
    groups.take(shown).forEach { (sh, coins) ->
        val row = rowOf.getValue("${coins[0].txid}:${coins[0].vout}")
        if (coins.size == 1) { coinRow(row, coins[0], inner = false); return@forEach }
        val isOpen = sh in unfolded.split(',')
        val toggle = {
            val l = unfolded.split(',').filter { it.isNotEmpty() }
            unfolded = (if (isOpen) l - sh else l + sh).joinToString(",")
        }
        val (lo, hi) = WalletTabsLogic.confRange(coins, cs.height)
        val locked = coins.mapNotNull { im?.of(it) }
        Row(Modifier.itemCard { toggle() }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(shortAddress(row.address), style = MaterialTheme.typography.bodyMedium, color = TextMain)
                Text("${row.path}  ·  ${branchName(row.chainIndex)}", style = MaterialTheme.typography.bodySmall, color = TextFaint)
                if (coins.any { "${it.txid}:${it.vout}" in held.mixed }) Text("🌀 mixed", style = MaterialTheme.typography.bodySmall, color = Good)
                // 1.8.13: the labels of the coins folded here, together.
                val lbs = coinLabels()
                coins.mapNotNull { lbs["${it.txid}:${it.vout}"] }.distinct().takeIf { it.isNotEmpty() }?.let {
                    androidx.compose.material3.Text("🏷 " + it.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = LabelColor, maxLines = 2)
                }
                if (coins.any { "${it.txid}:${it.vout}" in held.seated })
                    Text("in a pool waiting for people: sending it leaves that pool", style = MaterialTheme.typography.bodySmall, color = Warn)
                locked.minByOrNull { it.maturesAt }?.let { next ->
                    Text("${coins.size} coins · ${locked.size} locked until ~${approxDay(im!!, next.maturesAt)}",
                        style = MaterialTheme.typography.bodySmall, color = Warn)
                }
                Text((if (isOpen) "▾ " else "▸ ") + "${coins.size} coins", style = MaterialTheme.typography.bodySmall, color = accent,
                    modifier = Modifier.padding(vertical = 2.dp))
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(street(BalanceUnit.amount(coins.sumOf { it.value }, chain)), style = MaterialTheme.typography.bodyMedium,
                    color = accent, fontWeight = FontWeight.Bold)
                Text(if (lo == hi) confText(lo) else "$lo–$hi conf", style = MaterialTheme.typography.bodySmall,
                    color = if (lo == 0) Warn else if (lo >= 6) Good else TextSoft)
            }
        }
        if (isOpen) coins.forEach { u -> coinRow(row, u, inner = true) }
    }
    MoreButton(groups.size - shown, accent) { shown += WalletTabsLogic.PAGE }
}

// ------------------------------------------------------------------------------------------ MINED

@Composable
private fun MinedTab(vm: WalletViewModel, chain: Chain, cs: ChainState, held: HeldCoins?, im: Scanner.Immature?, accent: Color) {
    if (im == null) {
        Text(if (cs.rows.isEmpty()) "No mined rewards." else "looking up your mined rewards…",
            style = MaterialTheme.typography.bodySmall, color = TextFaint)
        return
    }
    if (im.coins.isEmpty()) {
        Explain("No mined rewards maturing. A reward of a block mined to this wallet shows here, with its confirmations, until it can be spent.")
        return
    }
    var open by remember { mutableStateOf<WalletTabsLogic.MinedRow?>(null) }
    fun addressOf(c: Scanner.ImmatureCoin) = held?.flat?.firstOrNull { it.second.txid == c.coin.txid && it.second.vout == c.coin.vout }?.first
    open?.let { r ->
        val c = r.coin; val m = r.maturity
        val addr = addressOf(c)
        TxDetailDialog(c.coin.txid, accent, vm.explorerFor(chain),
            status = "mined reward · output ${c.coin.vout} · ${m.confirmations} of ${m.needed} confirmations",
            onSpeedUp = null, onClose = { open = null }, vm = vm, chain = chain,
            extra = {
                Text(street(BalanceUnit.amount(c.coin.value, chain)), style = MaterialTheme.typography.bodyMedium, color = TextMain)
                Text("spendable from block ${m.maturesAt} (~${approxDay(im, m.maturesAt)})", style = MaterialTheme.typography.bodySmall, color = Warn)
                addr?.let { a ->
                    Text("${a.path} · ${branchName(a.chainIndex)}", style = MaterialTheme.typography.bodySmall, color = TextFaint)
                    SelectionContainer { Text(a.address, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = TextSoft) }
                }
            })
    }
    MinedList(im, cs.height, chain, accent, { c -> addressOf(c)?.let { "${shortAddress(it.address)}  ·  ${it.path}" } }) { open = it }
}

/**
 * MINED's list: how many and how much, when the next and the last unlock, then each reward with "n of M
 * confirmations", the exact share and a bar whose part still to go always shows (see [WalletTabsLogic.barFill]),
 * nearest first or farthest first. Takes no view model, so a debug build can draw it with made-up coins.
 */
@Composable
internal fun MinedList(im: Scanner.Immature, screenTip: Int, chain: Chain, accent: Color,
                       addressLine: (Scanner.ImmatureCoin) -> String?, onOpen: (WalletTabsLogic.MinedRow) -> Unit) {
    var farthest by rememberSaveable { mutableStateOf(false) }
    val rows = remember(im, screenTip, farthest) { WalletTabsLogic.minedRows(im.coins, im.tip, screenTip, farthest) }
    val first = rows.minByOrNull { it.maturity.maturesAt }!!.maturity; val last = rows.maxByOrNull { it.maturity.maturesAt }!!.maturity
    Text(street("${im.coins.size} maturing · ${BalanceUnit.amount(im.total, chain)}"), style = MaterialTheme.typography.bodySmall, color = Warn)
    Text("next unlocks at block ${first.maturesAt} (~${approxDay(im, first.maturesAt)}) · last at block ${last.maturesAt} (~${approxDay(im, last.maturesAt)})",
        style = MaterialTheme.typography.bodySmall, color = TextSoft)
    Text("A mined reward can be spent only after enough confirmations, counted from its own block. Tap one for its transaction.",
        style = MaterialTheme.typography.bodySmall, color = TextFaint)
    // One button that turns the order round: nearest first (the default) or farthest first.
    TextButton(onClick = { farthest = !farthest }) {
        Text("⇅ ", style = MaterialTheme.typography.bodySmall, color = accent)
        Text(if (farthest) "farthest first" else "nearest first", style = MaterialTheme.typography.bodySmall, color = accent,
            fontWeight = FontWeight.Bold)
    }
    var shown by remember(rows) { mutableStateOf(WalletTabsLogic.PAGE) }
    rows.take(shown).forEach { r ->
        val c = r.coin; val m = r.maturity
        val fill = WalletTabsLogic.barFill(m)
        val done = if (m.mature) Good else Warn
        val toGo = TextFaint.copy(alpha = 0.35f)
        Column(Modifier.fillMaxWidth().clickable { onOpen(r) }.padding(vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(street(BalanceUnit.amount(c.coin.value, chain)), style = MaterialTheme.typography.bodyMedium,
                    color = accent, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text("${m.confirmations} of ${m.needed} confirmations", style = MaterialTheme.typography.bodySmall, color = TextSoft)
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Drawn by hand: the done part from the left, the part still to go in a visible track after it.
                Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).drawBehind {
                    drawRect(toGo)
                    drawRect(done, size = Size(size.width * fill, size.height))
                })
                Spacer(Modifier.width(8.dp))
                Text(WalletTabsLogic.percent(m), style = MaterialTheme.typography.bodySmall, color = done)
            }
            Spacer(Modifier.height(4.dp))
            Text(if (m.mature) "spendable now" else
                "spendable from block ${m.maturesAt} (~${approxDay(im, m.maturesAt)}) · ${m.blocksLeft} blocks to go",
                style = MaterialTheme.typography.bodySmall, color = if (m.mature) Good else Warn)
            addressLine(c)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = TextFaint) }
        }
    }
    MoreButton(rows.size - shown, accent) { shown += WalletTabsLogic.PAGE }
}

// ------------------------------------------------------------------------------------------ ADDRESSES

@Composable
private fun AddressesTab(state: UiState, vm: WalletViewModel, chain: Chain, cs: ChainState, held: HeldCoins?, im: Scanner.Immature?, accent: Color) {
    val wallet = "${state.xpub}/${state.isHot}/${chain.name}"
    var entries by remember(wallet) { mutableStateOf<List<AddressEntry>?>(null) }
    // Worked out off the main thread: the next index to hand out (it looks at coinjoin seats) and the
    // addresses no look has found used (each one derived from the xpub, cached) are not for the screen to wait on.
    LaunchedEffect(wallet, cs.rows, state.gapLimit, state.receiveTaproot, state.taprootXpub) {
        entries = withContext(Dispatchers.Default) {
            runCatching {
                val next = vm.nextReceiveIndex()
                val reserved = vm.reservedReceiveScripts()
                WalletTabsLogic.addressSlots(cs.rows, vm.addressAccounts(), vm.newAddressTag(), next, state.gapLimit).mapNotNull { s ->
                    val (addr, path) = s.row?.let { it.address to it.path } ?: vm.addressOf(s.tag, s.chainIndex, s.index) ?: return@mapNotNull null
                    val isReserved = s.kind == Kind.SKIPPED && reserved.isNotEmpty() && runCatching {
                        com.kilombino.pyblockwatch.crypto.Address.decodeToScriptPubKey(addr).toList() in reserved }.getOrDefault(false)
                    AddressEntry(s, addr, path, isReserved)
                }
            }.getOrDefault(emptyList())
        }
    }
    val list = entries
    if (list == null) { Text("deriving your addresses…", style = MaterialTheme.typography.bodySmall, color = TextFaint); return }
    var open by remember { mutableStateOf<AddressEntry?>(null) }
    open?.let { e ->
        val what = entryState(e, chain)
        AddressDialog(vm, chain, e.address, "${e.path} · ${branchName(e.slot.chainIndex)} · $what",
            e.slot.row?.let { held?.byAddress?.get(it.scriptHash) }.orEmpty(), held, im, cs.height, accent) { open = null }
    }
    val (used, funded, fresh) = remember(list) { WalletTabsLogic.addressSummary(list.map { it.slot }) }
    Text("$used used · $funded with balance · $fresh unused at the end", style = MaterialTheme.typography.bodySmall, color = TextSoft)
    Text("In derivation order. Tap an address to copy it or open it on the explorer.", style = MaterialTheme.typography.bodySmall, color = TextFaint)
    Spacer(Modifier.height(4.dp))
    var shown by remember(list) { mutableStateOf(WalletTabsLogic.PAGE) }
    var unfolded by rememberSaveable(wallet) { mutableStateOf("") }
    var lastHeader: String? = null
    list.take(shown).forEachIndexed { i, e ->
        // A small heading where a branch (or the unused tail) starts.
        val header = when {
            e.slot.kind == Kind.FRESH -> "unused · to receive on"
            else -> (if (e.slot.tag == com.kilombino.pyblockwatch.crypto.ScriptType.P2TR) "Taproot · " else "") + branchName(e.slot.chainIndex)
        }
        if (header != lastHeader) {
            if (i > 0) Spacer(Modifier.height(6.dp))
            SectionLabel(header, TextSoft)
            lastHeader = header
        }
        val k = e.slot.kind
        // An address with several coins opens to them (1.7.6), as in COINS; each coin opens the address with it.
        val coins = e.slot.row?.let { r -> held?.byAddress?.get(r.scriptHash) }?.let { l -> WalletTabsLogic.coinOrder(l) }.orEmpty()
        val many = k == Kind.FUNDED && coins.size > 1
        val isOpen = many && e.address in unfolded.split(',')
        Row(Modifier.fillMaxWidth().clickable { open = e }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(shortAddress(e.address), style = MaterialTheme.typography.bodyMedium,
                    color = when (k) { Kind.FUNDED -> TextMain; Kind.FRESH -> TextMain; else -> TextSoft })
                Text("#${e.slot.index} · ${entryState(e, chain, short = true)}", style = MaterialTheme.typography.bodySmall,
                    color = when { e.reserved -> Warn; k == Kind.FRESH -> Good; k == Kind.FUNDED -> accent; else -> TextFaint })
                if (many) Text((if (isOpen) "▾ " else "▸ ") + "${coins.size} coins", style = MaterialTheme.typography.bodySmall, color = accent,
                    modifier = Modifier.clickable {
                        val l = unfolded.split(',').filter { it.isNotEmpty() }
                        unfolded = (if (isOpen) l - e.address else l + e.address).joinToString(",")
                    }.padding(vertical = 2.dp))
            }
            Text(if (k == Kind.FUNDED) street(BalanceUnit.amount(e.slot.balance, chain)) else "—",
                style = MaterialTheme.typography.bodyMedium, color = if (k == Kind.FUNDED) accent else TextFaint,
                fontWeight = if (k == Kind.FUNDED) FontWeight.Bold else null)
        }
        if (isOpen) coins.forEach { u ->
            val c = WalletTabsLogic.confirmations(u.height, cs.height)
            Row(Modifier.fillMaxWidth().clickable { open = e }.padding(start = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${u.txid.take(8)}…:${u.vout}", style = MaterialTheme.typography.bodySmall, color = TextSoft, modifier = Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text(street(BalanceUnit.amount(u.value, chain)), style = MaterialTheme.typography.bodySmall, color = accent, fontWeight = FontWeight.Bold)
                    Text(confText(c), style = MaterialTheme.typography.bodySmall, color = if (c == 0) Warn else if (c >= 6) Good else TextSoft)
                }
            }
        }
    }
    MoreButton(list.size - shown, accent) { shown += WalletTabsLogic.PAGE }
}

/** "used · has balance", "used · empty now", "unused", "reserved for a coinjoin"; the short form for the row's second line. */
private fun entryState(e: AddressEntry, chain: Chain, short: Boolean = false): String = when {
    e.reserved -> "reserved for a coinjoin"
    e.slot.kind == Kind.FUNDED -> if (short) "used · has balance" else "used · " + street(BalanceUnit.amount(e.slot.balance, chain))
    e.slot.kind == Kind.USED -> "used · empty now"
    else -> "unused"
}

/** SPEND IT under a coin stuck in a pool: the warning, then the round freed and SEND opened with only that coin ticked. */
@Composable
private fun StuckSpendButton(vm: WalletViewModel, u: Scanner.SpendableUtxo, st: com.kilombino.pyblockwatch.coinjoin.CoinjoinHub.Held) {
    var ask by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (ask) StuckCoinDialog(st.pay, onDismiss = { ask = false }) {
        ask = false
        scope.launch {
            if (!vm.releaseHeld(listOf(st.key))) {
                android.widget.Toast.makeText(ctx, com.kilombino.pyblockwatch.ui.i18n.I18n.tr("That round can't be released yet."),
                    android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }
            com.kilombino.pyblockwatch.coinjoin.CoinjoinPayment.backToSend.value = com.kilombino.pyblockwatch.coinjoin.CoinjoinPayment.Draft(
                "", "", "2", true, listOf("${u.txid}:${u.vout}"), emptyList(), emptyList())
        }
    }
    androidx.compose.material3.TextButton(onClick = { ask = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
        Text("SPEND IT", color = Warn, style = MaterialTheme.typography.labelMedium)
    }
}
