package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.ui.i18n.I18n
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** The language tables and the translator, as the app ships them (assets/i18n). */
class I18nTest {
    private val dir = listOf(File("src/main/assets/i18n"), File("app/src/main/assets/i18n"), File("../app/src/main/assets/i18n"))
        .first { it.isDirectory }

    @Before fun tables() {
        I18n.loader = { l -> File(dir, "$l.json").takeIf { it.exists() }?.readText() }
    }

    @Test fun eachLanguageAndEnglishAsWritten() {
        I18n.lang.value = I18n.ES
        assertEquals("Recibir", I18n.tr("Receive"))
        assertEquals("Monedero caliente", I18n.tr("Hot wallet"))
        I18n.lang.value = I18n.EN
        assertEquals("Receive", I18n.tr("Receive"))
        I18n.lang.value = I18n.ZH
        assertEquals("接收", I18n.tr("Receive"))
        I18n.lang.value = I18n.ES
    }

    /** 1.8.13: coin labels, sign / verify, keysend, the bridge and the moves between wallets. */
    @Test fun texts1813() {
        I18n.lang.value = I18n.ES
        assertEquals("Etiquetas de monedas (3)", I18n.tr("Coin labels (3)"))
        assertEquals("Importadas: 2 etiquetas.", I18n.tr("Imported: 2 labels."))
        assertEquals("🏷 AÑADIR ETIQUETA", I18n.tr("🏷 ADD LABEL"))
        assertEquals("Válida: firmada por Kilombino (02ab).", I18n.tr("Valid: signed by Kilombino (02ab)."))
        assertEquals("Keysend (sin factura)", I18n.tr("Keysend (no invoice)"))
        assertEquals("21,000 sats en SHA-256 · 21,500 sats pagados", I18n.tr("21,000 sats on SHA-256 · 21,500 sats paid"))
        assertEquals("Bitcoin · 150,000 sats · comisión 209 sats · 1 conf.", I18n.tr("Bitcoin · 150,000 sats · fee 209 sats · 1 conf"))
        I18n.lang.value = I18n.ZH
        assertEquals("币标签（3）", I18n.tr("Coin labels (3)"))
        I18n.lang.value = I18n.ES
    }

    /** 1.8.10: the open-channel and resize confirmations, and the Lightning lists' lines. */
    @Test fun channelConfirmation1810Texts() {
        I18n.lang.value = I18n.ES
        assertEquals("¿Abrir este canal?", I18n.tr("Open this channel?"))
        assertEquals("unos 444 sats · 2 sat/vB · ~222 vB", I18n.tr("about 444 sats · 2 sat/vB · ~222 vB"))
        assertEquals("Sale del monedero on-chain del nodo: 100,444 sats", I18n.tr("Leaves the node's on-chain wallet: 100,444 sats"))
        assertEquals("29,556 sats vuelven al nodo como una sola moneda (las monedas se consolidan)",
            I18n.tr("29,556 sats back to the node as one coin (the coins consolidate)"))
        assertEquals("ACEPTAR · ABRIR CANAL", I18n.tr("ACCEPT · OPEN CHANNEL"))
        assertEquals("50,000 sats a tu monedero BTC", I18n.tr("50,000 sats to your BTC wallet"))
        assertEquals("1 dic 14:02 · quedan 120,000", I18n.tr("1 dic 14:02 · left 120,000"))
        I18n.lang.value = "de"
        assertEquals("Diesen Kanal öffnen?", I18n.tr("Open this channel?"))
        I18n.lang.value = I18n.ES
    }

    /** The JoinMarket wallet's texts, as the code builds them (values, upper-case labels, " · " pieces). */
    @Test fun joinMarketTexts() {
        I18n.lang.value = I18n.ES
        assertEquals("El fidelity bond se desbloquea en 7 días", I18n.tr("Fidelity bond unlocks in 7 days"))
        assertEquals("JoinMarket · Fidelity bond desbloqueado", I18n.tr("JoinMarket · Fidelity bond unlocked"))
        assertEquals("🔒 Bloqueado hasta el 2026-11-01 (dentro de 12 días)", I18n.tr("🔒 Locked until 2026-11-01 (in 12 days)"))
        assertEquals("MONEDERO JOINMARKET · TOTAL", I18n.tr("JOINMARKET WALLET · TOTAL"))
        assertEquals("JOINMARKET · SOLO LECTURA", I18n.tr("JOINMARKET · READ-ONLY"))
        assertEquals("bote #2 · m/84'/0'/2'", I18n.tr("jar #2 · m/84'/0'/2'"))
        I18n.lang.value = I18n.ZH
        assertEquals("忠诚保证金已解锁", I18n.tr("Fidelity bond unlocked"))
        I18n.lang.value = I18n.ES
    }

    /** Recovering coins from Spamcoin: a recovery stopped by a wallet change or by closing the panel (1.8.3). */
    @Test fun recoveryStoppedTexts() {
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            listOf("Stopped before anything was sent.", "Stopped.").forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Detenido antes de enviar nada.", I18n.tr("Stopped before anything was sent."))
    }

    /** The JoinMarket tab's open jar (coins, its movements, Earns) and the Earns section: every text in every language. */
    @Test fun joinMarketJarTexts() {
        val keys = listOf("Movements of this jar", "Earns", "No coins in this jar.", "Not every transaction is at hand yet: pull down to refresh.",
            "confirmations: {0}", "output {0}", "🔒 Fidelity bond", "1 CoinJoin as a maker", "{0} CoinJoins as a maker",
            "In each CoinJoin where you were a maker: what came back to you over what you put in " +
                "(the maker's fee less your part of the mining fee). Each one counts in the jar its coins came from.")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("GANANCIAS", I18n.tr("EARNS"))
        assertEquals("12 345 sats · 3 coinjoins como maker", I18n.tr("12 345 sats · 3 CoinJoins as a maker"))
        assertEquals("1 coinjoin como maker", I18n.tr("1 CoinJoin as a maker"))
        assertEquals("50 250 sats · salida 3", I18n.tr("50 250 sats · output 3"))
        assertEquals("confirmaciones: 12", I18n.tr("confirmations: 12"))
        assertEquals("Apricot · bote #0 · cambio", I18n.tr("Apricot · jar #0 · change"))
        I18n.lang.value = I18n.ZH
        assertEquals("作为做市方参与 2 次 CoinJoin", I18n.tr("2 CoinJoins as a maker"))
        I18n.lang.value = I18n.ES
    }

    /** The note once a perfect coin is sent from the coinjoin sheet (it closes and goes to IN PROGRESS): every language. */
    @Test fun exactCoinSentNotes() {
        val keys = listOf(exactCoinSentNote(opensPool = true), exactCoinSentNote(opensPool = false))
        assertTrue(keys[0] != keys[1])
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Moneda exacta en camino: esperando su primera confirmación. Entonces tu pool se abre solo; síguelo en EN CURSO.",
            I18n.tr(exactCoinSentNote(opensPool = true)))
    }

    /** The open jars' movements card: "Movements · <jar names>", the names left as Jam shows them. */
    @Test fun jarMovementsCardTitle() {
        I18n.lang.value = I18n.ES
        assertEquals("Movimientos · Apricot, Blueberry", I18n.tr("Movements · Apricot, Blueberry"))
    }

    /** JoinBlaket's result: details, copy and explorer. */
    @Test fun joinBlaketResultTexts() {
        val keys = listOf("Total cost: {0} sats", "Transaction: {0} vB · whole mining fee {1} sats ({2} sat/vB)",
            "Broadcast by a maker.", "Broadcast by your server.")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Transacción: 270 vB · comisión de minería total 323 sats (1.20 sat/vB)",
            I18n.tr("Transaction: 270 vB · whole mining fee 323 sats (1.20 sat/vB)"))
    }

    /** JoinBlaket's coin check before unlocking: every text in every language. */
    @Test fun joinBlaketCoinCheckTexts() {
        val keys = listOf(
            "None of these coins has 5 confirmations yet: makers only accept one that has. The first will in about {0} blocks (~{1} min).",
            "Your coin is still unconfirmed: it needs {0} confirmations before it can open a CoinJoin (~{1} min).",
            "None of these coins can open this CoinJoin: one needs at least {0} sats (20% of the amount).")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Ninguna de estas monedas tiene aún 5 confirmaciones: los makers solo aceptan una que las tenga. La primera las tendrá en unos 3 bloques (~30 min).",
            I18n.tr("None of these coins has 5 confirmations yet: makers only accept one that has. The first will in about 3 blocks (~30 min)."))
        assertEquals("Ninguna de estas monedas puede abrir este coinjoin: hace falta una de al menos 30 000 sats (el 20 % del importe).",
            I18n.tr("None of these coins can open this CoinJoin: one needs at least 30 000 sats (20% of the amount)."))
    }

    /** The JoinBlaket market on the send screen: every text in every language, as the code builds it. */
    @Test fun joinBlaketMarketTexts() {
        val keys = listOf("Reading the JoinBlaket market…", "The JoinBlaket market can't be read right now.",
            "No makers with a fidelity bond right now.", "{0} maker with a fidelity bond", "{0} makers with a fidelity bond",
            "minimum {0} sats", "maximum {0} sats", "No maker takes {0} sats: it has to be between the minimum and the maximum.",
            "For {0} sats with {1} maker: {2} to the makers + about {3} mining fee = about {4} sats",
            "For {0} sats with {1} makers: {2} to the makers + about {3} mining fee = about {4} sats",
            "With a single maker, that maker can link your coin to your payment.",
            "🔀 PAY THROUGH JOINBLAKET")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("1 maker con fidelity bond · mínimo 100 000 sats · máximo 12 312 375 sats",
            I18n.tr("1 maker with a fidelity bond · minimum 100 000 sats · maximum 12 312 375 sats"))
        assertEquals("Por 200 000 sats con 1 maker: 4 para los makers + unos 542 de comisión de minería = unos 546 sats",
            I18n.tr("For 200 000 sats with 1 maker: 4 to the makers + about 542 mining fee = about 546 sats"))
        assertEquals("Ningún maker acepta 50 000 sats: tiene que estar entre el mínimo y el máximo.",
            I18n.tr("No maker takes 50 000 sats: it has to be between the minimum and the maximum."))
    }

    /** PAY THROUGH JOINBLAKET (send screen, sheet, notification, the round's reasons): every text in every language. */
    @Test fun joinBlaketTakerTexts() {
        val T = com.kilombino.pyblockwatch.joinblaket.TakerText
        val reasons = listOf(T.DIRECTORY, T.CONNECTION_LOST, T.NO_MAKERS, T.NO_PODLE_COIN, T.NO_FRESH_COMMITMENT, T.NOT_ENOUGH_COINS, T.NOT_ENOUGH_COINS_LOWER,
            T.FEE_CAP, T.CANCELLED, T.NOT_CONFIRMED, T.TOO_FEW, T.ABOVE_CEILING, T.BAD_TX, T.NO_SIGNATURE, T.BAD_SIGNATURE,
            T.INPUT_SPENT, T.NOT_BROADCAST, T.INVALID_REQUEST,
            com.kilombino.pyblockwatch.coinjoin.JoinBlaketPay.NO_TOR, com.kilombino.pyblockwatch.coinjoin.JoinBlaketPay.CHAIN)
        val keys = reasons + listOf("🔀 PAY THROUGH JOINBLAKET", "No confirmed bc1q coins to pay from.", "Pay through JoinBlaket",
            "Unlock to let the CoinJoin use your coins", "Another JoinBlaket payment is going: wait for it to end.",
            "One recipient only: JoinBlaket pays one address per CoinJoin.", "JoinBlaket pays a plain address (bc1q, bc1p, 1… or 3…), not a silent payment (sp1…) or a user@domain name.",
            "Less privacy with this address", "PAY ANYWAY",
            "JoinBlaket needs a spending wallet with native SegWit (bc1q) addresses.",
            "You confirm the makers' fees and the mining fee before anything is signed. It takes a few minutes, over Tor.",
            "🔀 Pay through JoinBlaket", "Paying {0} sats to {1}", "📋 COPY LOG", "LOG COPIED ✓",
            "MAX here leaves room for the makers' fees and the CoinJoin's mining fee.", "Your coins don't cover a CoinJoin's fees.", "CLOSE", "HIDE", "CANCEL", "CONFIRM & SIGN", "Confirm the CoinJoin",
            "maker {0}: fee {1} sats", "Makers' fees: {0} sats", "Mining fee: about {0} sats, at most {1} sats ({2} sat/vB)",
            "Total cost: about {0} sats, at most {1} sats", "From {0} coin(s) of yours ({1} sats); the change comes back to this wallet.",
            "Nothing about your coins has left the phone yet. If a maker drops out, another may take its place within these fees.",
            "Done: the CoinJoin was broadcast.", "Sent to the makers; your server doesn't show it yet.", "{0} maker(s)",
            "makers' fees {0} sats", "mining fee {0} sats", "Change back to you: {0} sats",
            "Connecting to JoinBlaket through Tor…", "Reading the makers' offers…", "Checking the makers' fidelity bonds…",
            "Confirm the CoinJoin: open the app.", "Waiting for the makers: {0} of {1} ready", "Collecting the makers' signatures…",
            "Signing and broadcasting…", "the amount must be above zero", "no coins to pay from", "the number of makers is wrong",
            "the address is not valid", "JoinBlaket can't pay this kind of address",
            "the change address is not valid", "the same coin twice")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
            assertTrue("$l still has the old button", !o.has("🔀 PAY THROUGH JOINBLAKET (coming in the next beta)"))
        }
        I18n.lang.value = I18n.ES
        assertEquals("Esperando a los makers: 1 de 2 listos", I18n.tr("Waiting for the makers: 1 of 2 ready"))
        assertEquals("makers: 1 · comisiones de los makers 10 000 sats · comisión de minería 925 sats",
            I18n.tr("1 maker(s) · makers' fees 10 000 sats · mining fee 925 sats"))
        assertEquals("Ahora mismo ningún maker con fidelity bond acepta 10\u202F000\u202F000 sats. No se ha enviado nada.",
            I18n.tr(T.fill(T.NO_MAKERS, 10_000_000L)))
        assertEquals("Han respondido muy pocos makers (1 de los 2 necesarios). No se ha enviado nada.", I18n.tr(T.fill(T.TOO_FEW, 1, 2)))
        assertEquals("Este pago no puede ir por JoinBlaket: la dirección no es válida", I18n.tr(T.fill(T.INVALID_REQUEST, "the address is not valid")))
        assertEquals("Comisión de minería: unos 771 sats, como mucho 1 235 sats (2,27 sat/vB)",
            I18n.tr("Mining fee: about 771 sats, at most 1 235 sats (2,27 sat/vB)"))
        I18n.lang.value = I18n.ZH
        assertEquals("确认 CoinJoin", I18n.tr("Confirm the CoinJoin"))
        I18n.lang.value = I18n.ES
    }

    /** Spending a bond with SeedSigner: every text in every language, as the code builds it. */
    @Test fun bondSpendTexts() {
        val keys = listOf("SPEND WITH SEEDSIGNER", "Spend fidelity bond · SeedSigner", "Unlocked since {0} · {1}",
            "Reading the signed PSBT: {0}%", "You receive {0} sats · fee {1} sats", "Fee: {0} sats ({1} vB)",
            "The bond was signed the old way, which is also valid on the SHA-256 chain (replayable). Use a signer that supports the BLAKE2b unified sighash (0x21). Nothing was sent.")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("GASTAR FIDELITY BOND · SEEDSIGNER", I18n.tr("SPEND FIDELITY BOND · SEEDSIGNER"))
        assertEquals("Desbloqueado desde el 2026-11-01 · m/84'/1'/0'/2/82", I18n.tr("Unlocked since 2026-11-01 · m/84'/1'/0'/2/82"))
        assertEquals("Recibes 49 999 680 sats · comisión 188 sats", I18n.tr("You receive 49 999 680 sats · fee 188 sats"))
        assertEquals("Leyendo el PSBT firmado: 44%", I18n.tr("Reading the signed PSBT: 44%"))
        I18n.lang.value = I18n.ES
    }

    /** What a send or a perfect coin being prepared says while it waits: every text in every language. */
    @Test fun preparingTexts() {
        val keys = listOf("Reading your coins from the server…", "Proving your coins in their blocks…",
            "Checking your coins with the server…", "Preparing the payment to yourself…",
            "Finding unused addresses in the other wallet…", "{0} sats to a fresh address of yours.", "choosing coins…")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Preparando el pago a ti mismo…", I18n.tr("Preparing the payment to yourself…"))
        assertEquals("12 345 sats a una dirección nueva tuya.", I18n.tr("12 345 sats to a fresh address of yours."))
        I18n.lang.value = I18n.ES
    }

    /**
     * The exact coin's panel and the coinjoin pools, as the code builds them: section labels upper-case
     * a template ("EXACT COIN · 12 345 SATS"), pieces joined with " · ", and whole sentences per case.
     */
    @Test fun exactCoinAndPoolTexts() {
        val keys = listOf(
            "A payment to yourself of exactly {0} sats, to a fresh {1} address of this wallet. It needs one confirmation before it can join; then it goes in with no change.",
            "native SegWit", "mixed", "ticked: {0} coin(s), {1} sats", "ticked: {0} coin(s), {1} sats — not enough for {2} plus the fee",
            "to {0} · from {1} coin(s) · fee {2} sats", "CONFIRM & SIGN", "Sent ✓", "one coin each", "up to {0} coins each", "closes in now",
            "this coin", "these {0} coins", "change address.", "{0} coin(s), {1} sats: {2} sats short",
            "{0} coin(s) · {1} sats → {2} mixed + {3} change · fee {4}", "Fee: 1 to 500 sat/vB.", "{0} sats  ★ EXACT", "TEST POOL",
            "Confirmed ✅", "Refused: {0}",
            "Checked: {0} people ({1} coins), {2} identical outputs of {3} sats, {4} of them yours; your change is right; total fee {5} sats.",
            "Checked: {0} people ({1} coins), {2} identical outputs of {3} sats, {4} of them yours; no change (an exact coin); total fee {5} sats.",
            "Checked: {0} people ({1} coins), {2} identical outputs of {3} sats, one of which is yours; your change is right; total fee {4} sats.",
            "Checked: {0} people ({1} coins), {2} identical outputs of {3} sats, one of which is yours; no change (an exact coin); total fee {4} sats.")
        val shown = listOf("EXACT COIN · 12 345 SATS", "JOIN · 3 × 12 345 SATS · TAPROOT",
            "A payment to yourself of exactly 12 345 sats, to a fresh native SegWit (bc1q) address of this wallet. It needs one confirmation before it can join; then it goes in with no change.",
            "Tick one or more coins, native SegWit and Taproot alike; with none ticked the biggest never-mixed ones go first. The exact coin itself is always native SegWit, the pool's type.",
            " · mixed", "ticked: 2 coin(s), 30 000 sats — not enough for 40 000 plus the fee",
            "to bc1q…abcd · from 2 coin(s) · fee 300 sats", "CONFIRM & SIGN",
            "Native SegWit (bc1q) coins only · up to 3 coins each", "Taproot (bc1p) coins only · one coin each",
            "Native SegWit (bc1q) coins only · up to 3 coins each · 3 outputs each (v4)",
            "3/5 people (min 2) · 2 sat/vB · closes in now",
            "With these 3 coins you get 1 234 sats of change back, and that change shows on the chain next to your coins. A single coin of exactly " +
                "12 345 sats goes in with no change at all, so nothing ties your mixed output to anything. You can make it now: a payment to " +
                "yourself (from any of your coins, bc1q and bc1p together), which needs one confirmation before it can join.",
            "Pick ONE confirmed native SegWit (bc1q) coin of at least 12 345 sats. Its leftover comes back to a fresh change address.\n\n" +
                "The mixed output goes to an unused address of the wallet chosen above.",
            "12 345 sats  ★ EXACT", "2 coin(s), 3 000 sats: 9 345 sats short", "2 coin(s) · 30 000 sats → 3 × 9 000 mixed + 2 700 change · fee 300",
            "Fee: 1 to 500 sat/vB.", "12 345 sats  · TEST POOL", "🔒 joined", "Confirmed ✅",
            "Checked: 3 people (4 coins), 3 identical outputs of 12 345 sats, one of which is yours; no change (an exact coin); total fee 900 sats.",
            "Checked: 3 people (4 coins), 6 identical outputs of 12 345 sats, 2 of them yours; your change is right; total fee 900 sats.",
            "POOLS",
            // The coinjoin intro, one line at a time as the screen translates it.
            "• Someone opens a pool (from 10 000 sats each to 1 BTC per output) and others join with one coin.\n",
            "• With enough people in, anyone asks to close and the rest accept.\n",
            "• Your wallet checks the transaction and you sign with your fingerprint. Nobody holds your ",
            "coins: the relay only passes encrypted messages.\n")
        val english = Regex("""\b(coins?|change address|fresh|ticked|mixed|each|yours|EXACT|of them|not enough|people)\b""")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
            I18n.lang.value = l
            // Nothing left in English: "POOLS" is a word of its own in every language but Chinese.
            shown.filter { it != "POOLS" || l == I18n.ZH }.forEach { s ->
                val t = I18n.tr(s)
                assertTrue("$l: \"$s\" -> \"$t\"", t != s && !english.containsMatchIn(t))
            }
        }
        I18n.lang.value = I18n.ES
        assertEquals("MONEDA EXACTA · 12 345 SATS", I18n.tr("EXACT COIN · 12 345 SATS"))
        assertEquals("Solo monedas SegWit nativo (bc1q) · hasta 3 monedas cada uno", I18n.tr("Native SegWit (bc1q) coins only · up to 3 coins each"))
        assertEquals("Solo monedas Taproot (bc1p) · una moneda cada uno", I18n.tr("Taproot (bc1p) coins only · one coin each"))
        assertEquals("Un pago a ti mismo de exactamente 12 345 sats, a una dirección SegWit nativo (bc1q) nueva de este monedero. " +
            "Necesita una confirmación antes de poder unirse; después entra sin cambio.",
            I18n.tr("A payment to yourself of exactly 12 345 sats, to a fresh native SegWit (bc1q) address of this wallet. " +
                "It needs one confirmation before it can join; then it goes in with no change."))
        assertEquals("12 345 sats  ★ EXACTA", I18n.tr("12 345 sats  ★ EXACT"))
        assertEquals(" · mezclada", I18n.tr(" · mixed"))
        I18n.lang.value = I18n.ZH
        // A template that starts with its value keeps to its own piece of a " · " line.
        assertEquals("仅限原生 SegWit（bc1q）币 · 每人最多 3 枚币 · 每人 3 个输出（v4）",
            I18n.tr("Native SegWit (bc1q) coins only · up to 3 coins each · 3 outputs each (v4)"))
        I18n.lang.value = I18n.ES
    }

    @Test fun templatesUpperCaseAndListItems() {
        I18n.lang.value = I18n.ES
        assertEquals("\"pato\" no es una palabra de recuperación.", I18n.tr("\"pato\" is not a seed word."))
        assertEquals("CONTROL DE MONEDAS", I18n.tr("COIN CONTROL"))
        assertEquals("•  Recibir", I18n.tr("•  Receive"))
        assertEquals("Recibir · Monedero caliente", I18n.tr("Receive · Hot wallet"))
        // Pieces with their own spaces around the dot keep them.
        assertEquals("m/84'/0'/0'/0/1  ·  recibir", I18n.tr("m/84'/0'/0'/0/1  ·  receive"))
        assertEquals("🔥 CALIENTE", I18n.tr("🔥 HOT"))
        // Not in the table: as is.
        assertEquals("xyzzy 42", I18n.tr("xyzzy 42"))
    }

    /** Lightning: BOLT 12 offers, payments that go on in the background, and their notifications. */
    @Test fun lightningOffersAndPaymentTexts() {
        I18n.lang.value = I18n.ES
        assertEquals("Pagar una factura u oferta Lightning", I18n.tr("Pay a Lightning invoice or offer"))
        assertEquals("¿Pagar esta oferta?", I18n.tr("Pay this offer?"))
        assertEquals("A Tienda · oferta BOLT 12", I18n.tr("To Tienda · BOLT 12 offer"))
        assertEquals("⏳ Pagando 1 000 sats: en camino. Si falla, los sats vuelven a tu canal.",
            I18n.tr("⏳ Paying 1 000 sats: on its way. If it fails, the sats come back to your channel."))
        assertEquals("OCULTAR", I18n.tr("HIDE"))
        assertEquals("❌ Lightning: 20 000 sats sin pagar", I18n.tr("❌ Lightning: 20 000 sats not paid"))
        assertEquals("⚡ Lightning: recibido", I18n.tr("⚡ Lightning: received"))
        assertEquals("esta oferta no se puede pagar: no es válida", I18n.tr("this offer can't be paid: it is not valid"))
        assertEquals("Oferta reutilizable (BOLT 12)", I18n.tr("Reusable offer (BOLT 12)"))
        assertEquals("MOSTRAR MI OFERTA", I18n.tr("SHOW MY OFFER"))
        assertEquals("comisión 2", I18n.tr("fee 2"))
    }

    @Test fun everyTableKeepsThePlaceholdersAndTheEdges() {
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN && File(dir, "$it.json").exists() }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            for (k in o.keys()) {
                val v = o.getString(k)
                val ph = { s: String -> Regex("""\{\d+\}""").findAll(s).map { it.value }.sorted().toList() }
                assertEquals("$l: $k", ph(k), ph(v))
                assertTrue("$l edges: $k", k.takeWhile { it.isWhitespace() } == v.takeWhile { it.isWhitespace() } &&
                    k.takeLastWhile { it.isWhitespace() } == v.takeLastWhile { it.isWhitespace() })
            }
        }
    }

    /**
     * 1.3.3: another seat in a pool, the perpetual coinjoin and mined rewards still locked, as the code
     * builds them (pieces joined with " · ", values inside, upper-case labels), in every language.
     */
    /** The perpetual coinjoin's explanation, as the checkbox shows it, in every language. */
    @Test fun perpetualExplainTranslated() {
        val k = "When the round confirms, your mixed coin joins another pool by itself (or opens one with the whole coin, no change), again and again; each round costs it its fee share. It stops when you turn it off or spend the coin, or when it falls below a pool's minimum. Its pools use the fee you chose for this one. Only the hot wallet's output remixes, never a change. If this pool ends without a round, the same pool opens again, with the same coins and addresses, until one happens. While it is on, the key of this wallet's receive addresses of this type stays on the phone, encrypted, so it can sign without you; until its first round, that of its change addresses too."
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            assertTrue("$l lacks the perpetual coinjoin's explanation", o.has(k) && o.getString(k) != k)
        }
    }

    @Test fun seatsPerpetualAndMinedRewardTexts() {
        val shown = listOf(
            "Another seat of yours counts as one more member: the others get less privacy than they see, and spending both results together later links them.",
            "ANOTHER SEAT · 100 000 SATS", "＋ JOIN WITH ANOTHER UTXO", "LEAVE THIS SEAT", "Leave with this seat?",
            "Your seat 2 of 2", "100 000 sats each · seat 2 of 2 · ♻ perpetual",
            "Joining in 42 s: a random wait, so your seats don't show up together.",
            "Only this seat leaves (its coin of 150 000 sats is yours to spend again); your other seat stays in the pool.",
            "♻ Perpetual coinjoin", "fee cap (sat/vB)", "Fee cap: 2 sat/vB", "Fee cap: 1 to 500 sat/vB.",
            "♻ Perpetual: in a round now", "♻ Perpetual: looking for its next pool in 37 s",
            "♻ Perpetual: stopped (the coin was spent or moved)", "♻ Perpetual: stopped (the fees rose above your cap (2 sat/vB))",
            "♻ Perpetual: stopped (turned off)", "Rounds so far: 3 (150 000 → 99 373 sats)", "99 373 sats · perpetual coin",
            "TURN ON AGAIN", "change the fee cap", "♻ perpetual coinjoin: sending it stops it",
            "Two or more of these coins came out of the same coinjoin round: spending them together links them, and shows they were one person's.",
            "⛏ mined reward · matures at block 979919 (~2026-11-02)",
            "of which 1 234 sats are mined rewards still locked (until block 979919, ~2026-11-02)",
            "of which 3 000 sats are mined rewards still locked: the next unlocks at block 979001 (~2026-10-28), the last at block 979919 (~2026-11-02)",
            "3 000 sats not spendable yet (mined rewards maturing)")
        val english = Regex("""\b(seats?|another|perpetual|stopped|mined|rewards?|locked|block|spendable|turned|fees?|coins?|links?)\b""")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            I18n.lang.value = l
            shown.forEach { s ->
                val t = I18n.tr(s)
                assertTrue("$l: \"$s\" -> \"$t\"", t != s && !english.containsMatchIn(t.replace("coinjoin", "").replace("UTXO", "")))
            }
        }
        I18n.lang.value = I18n.ES
        assertEquals("100 000 sats cada una · puesto 2 de 2 · ♻ perpetuo", I18n.tr("100 000 sats each · seat 2 of 2 · ♻ perpetual"))
        assertEquals("♻ Perpetuo: detenido (la moneda se gastó o se movió)", I18n.tr("♻ Perpetual: stopped (the coin was spent or moved)"))
        assertEquals("de los cuales 1 234 sats son recompensas de minería aún bloqueadas (hasta el bloque 979919, ~2026-11-02)",
            I18n.tr("of which 1 234 sats are mined rewards still locked (until block 979919, ~2026-11-02)"))
        assertEquals("⛏ recompensa de minería · madura en el bloque 979919 (~2026-11-02)", I18n.tr("⛏ mined reward · matures at block 979919 (~2026-11-02)"))
        // The watch-only PSBT's instructions, in its two pieces as the code joins them.
        assertEquals("Lleva este PSBT a tu firmante: SeedSigner (BLAKE2b, escanea el QR animado) o Bitcoin Knots (walletprocesspsbt). " +
            "Tiene que firmar con el sighash unificado de BLAKE2b (0x21): una firma a la antigua también valdría en la spamchain, así que se rechaza.",
            I18n.tr("Take this PSBT to your signer: SeedSigner (BLAKE2b, scan the animated QR) or Bitcoin Knots (walletprocesspsbt). It must sign with the " +
                "BLAKE2b unified sighash (0x21): an old-style signature would also be valid on the spamchain, so it is refused."))
        assertEquals("Apunta la cámara al QR del PSBT firmado", I18n.tr("Point the camera at the signed PSBT's QR"))
        assertEquals("Una persona, un nodo: pon aquí el tuyo (también vale una dirección .onion, a través del Tor de la app). " +
            "Déjalo vacío para usar fulcrum.kilombino.com:17717, pensado para emergencias.",
            I18n.tr("One person, one node: put your own here (a .onion address works too, through the app's Tor). Leave empty to use " +
                "fulcrum.kilombino.com:17717, meant for emergencies."))
        assertEquals("Conectar al servidor a través de Tor", I18n.tr("Connect to the server through Tor"))
        assertEquals("♻ Perpetuo: su primer pool terminó sin ronda; el mismo pool se vuelve a abrir en 42 s",
            I18n.tr("♻ Perpetual: its first pool ended without a round; the same pool opens again in 42 s"))
        assertEquals("♻ Perpetuo: detenido (su primer pool terminó sin ronda y no se puede volver a abrir igual (un pool privado, o uno de una versión anterior): la moneda no se movió)",
            I18n.tr("♻ Perpetual: stopped (its first pool ended without a round and can't be opened again the same (a private pool, or one from an older version): the coin did not move)"))
        assertEquals("♻ Coinjoin perpetuo: tras esa ronda sigue volviendo a mezclarse (tope de comisión 2.5 sat/vB).",
            I18n.tr("♻ Perpetual coinjoin: after that round it keeps remixing (fee cap 2.5 sat/vB)."))
        assertEquals("Después se une sola al pool como otro puesto tuyo, tras una espera aleatoria, y la ronda va sola.",
            I18n.tr("Then it joins the pool by itself as another seat of yours, after a random wait, and the round runs on its own."))
        // BTC, never XBT, on screen.
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            o.keys().forEach { k -> assertTrue("$l: XBT in \"$k\"", !k.contains("XBT") && !o.getString(k).contains("XBT")) }
        }
        I18n.lang.value = I18n.ES
    }
    /** Kilojoin v6 (asynchronous rounds): every text in every language, and how a pool's line and a vote read. */
    @Test fun asyncRoundTexts() {
        val keys = listOf("Asynchronous rounds (Kilojoin v6)", "Your yes is recorded by the pool's creator.",
            "Your yes is sent; waiting for the creator to record it.", "Signed. Sending your signature to the relay…",
            "Signed · your coins are held until the round resolves", "asynchronous (v6): {0} min to answer, {1} for outputs, {2} to sign",
            "the pool reached its final time", "a coin of the round was spent elsewhere: its transaction can never confirm, and your coins are free")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Solo monedas SegWit nativo (bc1q) · una moneda cada uno · asíncrono (v6): 60 min para responder, 30 para las salidas, 120 para firmar"
            .substringAfterLast(" · "), I18n.tr("Native SegWit (bc1q) coins only · one coin each · asynchronous (v6): 60 min to answer, 30 for outputs, 120 to sign")
            .substringAfterLast(" · "))
        assertEquals("Esperando a que respondan los demás, hasta las 14:05. Puedes cerrar la app. Si alguien no responde, sale del pool y se pregunta otra vez a los demás: nunca se cierra con menos gente sin preguntar.",
            I18n.tr("Waiting for the others to answer, until 14:05. You can close the app. If someone doesn't answer, they leave the pool and the rest are asked again: it never closes with fewer people without asking."))
        assertEquals("Cancelado: el pool llegó a su hora final. Tu moneda no se ha movido.", I18n.tr("Cancelled: the pool reached its final time. Your coin did not move."))
        I18n.lang.value = I18n.ES
    }

    /** 1.7.3: a round card's minimum, the depth a sent round waits for, and a held round with FREE MY COIN: every language. */
    @Test fun heldRoundAndMinimumTexts() {
        val keys = listOf(
            "Waiting for people · {0}/{1} people · min. {2}",
            "{0} · waiting for more people · min. {1}",
            "{0} · {1}/{2} people · min. {3}",
            "Signed · the round stopped · your coins are held",
            "Signed · the round stopped · you freed your coins",
            "{0} people · the round stopped · coins held", "{0} people · coins held",
            "Signed · the round stopped · your coin is held", "Signed · the round stopped · you freed your coin",
            "Coinjoin: a round you freed went out after all",
            "its transaction appeared: your mixed coin comes to your wallet as usual, and a payment made meanwhile with the freed coin will not go through.",
            "{0}. You had freed your coin; the round's transaction never went out.",
            "{0}. You had freed your coins; the round's transaction never went out.",
            "Your coin left in the group transaction. Waiting for {0} confirmations.",
            "The payment left in the group transaction. Waiting for {0} confirmations.",
            "The round was called off after you signed: {0}.",
            "The time to sign ended before every signature arrived.",
            "Signatures arrived for {0} of {1} coins in the round.",
            "Your coins are safe in your wallet, but held: the round's transaction can still go out if the missing signatures arrive. They are free once it confirms, or once a coin of the round is spent elsewhere. To use them now, free them.",
            "Your coin is safe in your wallet, but held: the round's transaction can still go out if the missing signatures arrive. It is free once it confirms, or once a coin of the round is spent elsewhere. To use it now, free it.",
            "You freed your coins: they are in your wallet and you can spend them. If the round's transaction still goes out, it shows here.",
            "You freed your coin: it is in your wallet and you can spend it. If the round's transaction still goes out, it shows here.",
            "Free your coins?",
            "Free your coin?",
            "Nothing is sent: the coin just stops being held, and you can spend it. The round's transaction only pays to your own addresses, so if it still goes out later you lose nothing; a payment you make with this coin meanwhile would then fail.",
            "Nothing is sent: the coin just stops being held, and you can spend it. But if the missing signature turns up later and the round's transaction goes out, the payment is made then: don't pay it again another way meanwhile.",
            "FREE MY COINS",
            "FREE MY COIN",
            "KEEP IT HELD",
            "Your coins are free to spend.",
            "Your coin is free to spend.",
            "You freed your coins: they are yours to spend.",
            "Your coins are safe but held: open the app to see why, or to free them.")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Esperando gente · 3/20 personas · mín. 3", I18n.tr("Waiting for people · 3/20 people · min. 3"))
        assertEquals("Tu moneda ha salido en la transacción de grupo. Esperando 6 confirmaciones.",
            I18n.tr("Your coin left in the group transaction. Waiting for 6 confirmations."))
        assertEquals("La ronda se canceló después de que firmaras: no todos firmaron a tiempo.",
            I18n.tr("The round was called off after you signed: not everyone signed in time."))
        assertEquals("Han llegado firmas de 2 de las 3 monedas de la ronda.", I18n.tr("Signatures arrived for 2 of 3 coins in the round."))
        assertEquals("Pool de 10 000 sats · 3/20 personas · mín. 3", I18n.tr("10 000 sats pool · 3/20 people · min. 3"))
        assertEquals("3 personas · la ronda se ha parado · monedas apartadas", I18n.tr("3 people · the round stopped · coins held"))
        assertEquals("No todos firmaron a tiempo. Habías liberado tu moneda; la transacción de la ronda nunca salió.",
            I18n.tr("Not everyone signed in time. You had freed your coin; the round's transaction never went out."))
        I18n.lang.value = I18n.ES
    }

    /** The JoinMarket tab's node (CHANGE THE NODE from the error and the settings, Electrum or RPC): every text in every language. */
    @Test fun jamNodeTexts() {
        val keys = listOf("JoinMarket node",
            "The JoinMarket wallet reads BTC through an Electrum server (Fulcrum, Frigate…). It is the same node setting as the BTC wallet's: changing it here changes it there too.",
            "The JoinMarket wallet reads BTC from your own node by RPC, like the BTC wallet: the node keeps a watch-only wallet with " +
                "the jars' public keys and the bonds' addresses (no private key). The first time it looks for their coins, which can " +
                "take a few minutes. It is the app's node setting: changing it here changes it for the BTC wallet too.",
            "Read from your own node by RPC, like the BTC wallet: the node watches the jars' public keys and the bonds' addresses, " +
                "no private key. Its connections are the app's, also in the BTC wallet's settings.",
            "your node (RPC)", "retry",
            "Now: {0}", "Now: {0} (the default server)", "REMOVE MY NODE", "SAVE AND RETRY",
            "Read through your Electrum server {0}.", "Read through the default server {0}. One person, one node: put your own here.",
            "CHANGE THE NODE", "change the node", "Type the server's host name or IP.",
            "Port 1 to 65535 (Fulcrum: 50002 with TLS, 50001 plain on your own network).")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Ahora: mi.nodo.lan:50002", I18n.tr("Now: mi.nodo.lan:50002"))
        assertEquals("Ahora: fulcrum.example:17717 (el servidor por defecto)", I18n.tr("Now: fulcrum.example:17717 (the default server)"))
        assertEquals("Se lee a través de tu servidor Electrum 10.0.0.2:50001.", I18n.tr("Read through your Electrum server 10.0.0.2:50001."))
        // Reading by RPC: the node as the status line names it, and the dialog's button.
        assertEquals("Ahora: tu nodo (RPC)", I18n.tr("Now: your node (RPC)"))
        assertEquals("REINTENTAR", I18n.tr("RETRY"))
        I18n.lang.value = I18n.ZH
        assertEquals("当前：你的节点（RPC）", I18n.tr("Now: your node (RPC)"))
        I18n.lang.value = I18n.ES
    }

    /** 1.6.6: "Your node" in one field, the LSP's needs_operator, a send's fee apart: every text in every language. */
    @Test fun nodeSetupLspAndFeeTexts() {
        val keys = listOf("Your node", "Now: your node by RPC ({0})", "Now: your Electrum server {0}",
            "Looks like: an Electrum server (Fulcrum, Electrs…)", "Looks like: the node's RPC (Bitcoin Knots)",
            "The node's RPC needs its user and password too.", "▸ Where do I copy the address?",
            "The .onion did not answer. Check it is copied whole and that the node is on; a .onion can take a minute the first time. If Orbot or a VPN is on, try with it off: Tor inside Tor often fails.",
            "⏸ Being reviewed by the operator", "The service says: {0}", "fee incl.", "fee only (to your own addresses)")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        // Built with values, as the code builds them.
        val onion = "a".repeat(56) + ".onion"
        assertEquals("Ahora: tu servidor Electrum mi.nodo.lan:50002", I18n.tr("Now: your Electrum server mi.nodo.lan:50002"))
        assertEquals("Esta dirección .onion no está completa: debería tener 56 letras y cifras antes de .onion y tiene 40. Vuelve a copiarla.",
            I18n.tr("This .onion address is not complete: it should have 56 letters and digits before .onion and it has 40. Copy it again."))
        assertEquals("Se llegó al .onion, pero nada responde en el puerto 8332. Seguramente el puerto está mal: Fulcrum suele ser 50001, el RPC del nodo 8332. Vuelve a copiar la dirección entera.",
            I18n.tr(com.kilombino.pyblockwatch.chain.NodeAddress.explain(com.kilombino.pyblockwatch.chain.NodeAddress.Kind.RPC,
                com.kilombino.pyblockwatch.chain.NodeAddress.parse("http://u:p@$onion:8332"), "connection refused")))
        // A send: the amount to the recipient and the fee, piece by piece.
        assertEquals("−50\u202F000 sats · comisión 210", I18n.tr("−50\u202F000 sats · fee 210"))
        assertEquals("−50\u202F210 sats · comisión incl.", I18n.tr("−50\u202F210 sats · fee incl."))
        I18n.lang.value = I18n.EN
    }

    /** 1.7.5: the tabs under RECEIVE and SEND (ACTIVITY · COINS · MINED · ADDRESSES), as the code builds the texts, in every language. */
    @Test fun walletTabsTexts() {
        val keys = listOf("Activity", "Coins", "Mined", "Addresses", "show {0} more of {1}", "looking up your coins…",
            "No coins yet. Each payment you receive is a coin; it shows here with its address and confirmations.",
            "{0} coins · tap one to copy its address or open it on the explorer", "No mined rewards.", "looking up your mined rewards…",
            "No mined rewards maturing. A reward of a block mined to this wallet shows here, with its confirmations, until it can be spent.",
            "mined reward · output {0} · {1} of {2} confirmations", "{0} of {1} confirmations", "spendable from block {0} (~{1})",
            "{0} maturing · {1}",
            "A mined reward can be spent only after enough confirmations, counted from its own block. Tap one for its transaction.",
            "spendable now", "spendable from block {0} (~{1}) · {2} blocks to go", "deriving your addresses…",
            "{0} used · {1} with balance · {2} unused at the end",
            "In derivation order. Tap an address to copy it or open it on the explorer.",
            "unused · to receive on", "has balance", "empty now", "(left: {0})")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        // The tab names, upper-cased as the tab row shows them.
        assertEquals(listOf("ACTIVIDAD", "MONEDAS", "MINADO", "DIRECCIONES"), WalletTabsLogic.Tab.entries.map { I18n.tr(it.label) })
        assertEquals("1000 de 25920 confirmaciones", I18n.tr("1000 of 25920 confirmations"))
        assertEquals("se puede gastar desde el bloque 1005938 (~2027-06-01) · faltan 24920 bloques",
            I18n.tr("spendable from block 1005938 (~2027-06-01) · 24920 blocks to go"))
        assertEquals("12 monedas · pulsa una para copiar su dirección o abrirla en el explorador",
            I18n.tr("12 coins · tap one to copy its address or open it on the explorer"))
        assertEquals("4 usadas · 2 con saldo · 20 sin usar al final", I18n.tr("4 used · 2 with balance · 20 unused at the end"))
        assertEquals("#3 · usada · con saldo", I18n.tr("#3 · used · has balance"))
        assertEquals("SIN USAR · PARA RECIBIR", I18n.tr("UNUSED · TO RECEIVE ON"))
        assertEquals("TAPROOT · RECIBIR", I18n.tr("TAPROOT · RECEIVE"))
        assertEquals("(queda: 0.00150000 BTC)", I18n.tr("(left: 0.00150000 BTC)"))
        assertEquals("−0.00050000 BTC · comisión 210 sats", I18n.tr("−0.00050000 BTC · fee 210 sats"))
        assertEquals("mostrar 50 más de 120", I18n.tr("show 50 more of 120"))
        I18n.lang.value = I18n.ZH
        assertEquals(listOf("动态", "币", "挖矿", "地址"), WalletTabsLogic.Tab.entries.map { I18n.tr(it.label) })
        I18n.lang.value = I18n.EN
    }

    /** beta2: the locked mined rewards and unconfirmed amounts in the balance's unit, MINED's order and dates, in every language. */
    @Test fun walletTabsBeta2Texts() {
        val keys = listOf("unconfirmed: {0}", "next unlocks at block {0} (~{1}) · last at block {2} (~{3})", "nearest first", "farthest first",
            "of which {0} are mined rewards still locked (until block {1}, ~{2})",
            "of which {0} are mined rewards still locked: the next unlocks at block {1} (~{2}), the last at block {3} (~{4})")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        val btc = com.kilombino.pyblockwatch.chain.Chain.BLAKE2B
        BalanceUnit.set(true)
        val amount = BalanceUnit.amount(7_242_926_925, btc)
        assertEquals("72.42926925 BTC", amount)
        I18n.lang.value = I18n.ES
        assertEquals("de los cuales 72.42926925 BTC son recompensas de minería aún bloqueadas: la próxima se desbloquea en el bloque 985210 (~2026-12-08), la última en el bloque 1010464 (~2027-07-05)",
            I18n.tr("of which $amount are mined rewards still locked: the next unlocks at block 985210 (~2026-12-08), the last at block 1010464 (~2027-07-05)"))
        assertEquals("sin confirmar: 0.00012000 BTC", I18n.tr("unconfirmed: " + BalanceUnit.amount(12_000, btc)))
        BalanceUnit.set(false)
        assertEquals("sin confirmar: 12\u202F000 sats", I18n.tr("unconfirmed: " + BalanceUnit.amount(12_000, btc)))
        I18n.lang.value = I18n.EN
    }

    /** 1.7.6: the move between our own addresses and the coins of one address, in every language. */
    @Test fun movedOwnAndCoinGroupTexts() {
        val keys = listOf("Moved between your addresses", "Moved between your addresses ✅", "▸ {0} coins", "▾ {0} coins",
            "{0} coins · {1} locked until ~{2}")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Bitcoin · comisión 400 sats · 0 conf", I18n.tr("Bitcoin · fee 400 sats · 0 conf"))
        assertEquals("▾ 12 monedas", I18n.tr("▾ 12 coins"))
        I18n.lang.value = I18n.EN
    }

    /** 1.8.0: RELEASE MY COIN and the JoinMarket tab's tabs, as the code builds them, in every language. */
    @Test fun releaseAndJamTabsTexts() {
        val shown = listOf(HELD_COIN_WARNING, HELD_COIN_PAY_WARNING, RELEASE_EXPLAINED, RELEASE_MANY_EXPLAINED, RELEASE_PAY_EXPLAINED,
            "Held by a Kilojoin round", "held by a round you signed whose time is over: tap to free it and use it",
            "held by a round you signed: it can be released from 14:05", "Use a coin held by a Kilojoin round?",
            "That round can't be released yet.", "FREE IT AND USE IT", "KEEP IT HELD", "CONTINUE TO SEND",
            "Releasing a coin held by a Kilojoin round: this sends it to a new address of your own. " +
                "The round's transaction can then never go out; it ends here once this one is 6 blocks deep.",
            "Your coin is on its way back",
            "Once this transaction is 6 blocks deep the round can never go out, and it ends. Follow it in the coinjoin tab.",
            "Releasing your coin: the transaction that moves it back to your wallet has 3 of 6 confirmations. At 6 the round can never go out, and it ends.",
            "Releasing your coins: the transaction that moves them back to your wallet has 0 of 6 confirmations. At 6 the round can never go out, and it ends.",
            "Your coin is safe in your wallet, but held: the round's transaction can still go out if the missing signatures arrive. " +
                "It is free once it confirms, or once a coin of the round is spent elsewhere.",
            "You can release it yourself from 2026-12-27 09:30: an hour after the time to sign, in case the last signatures are on their way.",
            "Release your coin?", "Release your coins?", "RELEASE MY COIN", "RELEASE MY COINS",
            "MOVE MY COIN TO A NEW ADDRESS", "MOVE MY COINS TO A NEW ADDRESS",
            "Signed · releasing your coin · 3/6", "Signed · releasing your coins · 0/6",
            "ALL JARS", "5 JARS", "EARNINGS", "12 coins · tap one for its details", "⛏ mined reward",
            "Blueberry · receive", "Apricot · change",
            "No addresses looked at yet: pull down to refresh.", "5 used · 2 with balance · 3 unused",
            "#3 · used · has balance", "#4 · used · empty now", "#5 · unused", "▸ 2 coins",
            "Tap a jar to see its activity, coins and addresses above.", "Earns · Cherry")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            I18n.lang.value = l
            shown.forEach { k -> val t = I18n.tr(k); assertTrue("$l: \"$k\" -> \"$t\"", t != k) }
            // Names some languages keep as they are (JoinMarket's own word): there all the same.
            val o = JSONObject(File(dir, "$l.json").readText())
            listOf("BONDS", "fidelity bonds", "🔒 fidelity bond").forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k)) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Firmado · liberando tu moneda · 3/6", I18n.tr("Signed · releasing your coin · 3/6"))
        assertEquals("LIBERAR MI MONEDA", I18n.tr("RELEASE MY COIN"))
    }

    /**
     * JoinMarket's jar names are proper names: never translated, in any language, wherever the app builds them into
     * a line ("Date · receive", "Earns · Date", "Date · jar #3 · change", a heading), though "Date" is also a word
     * the app translates elsewhere (Ark's movement details).
     */
    @Test fun jarNamesAreNeverTranslated() {
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            I18n.lang.value = l
            com.kilombino.pyblockwatch.data.JoinMarket.JARS.forEachIndexed { j, name ->
                val kept = com.kilombino.pyblockwatch.data.JoinMarket.jarName(j)
                for (line in listOf("$kept · receive", "$kept · change", "Earns · $kept", "$kept · jar #$j · change",
                        "m/84'/0'/$j'/0/2  ·  $kept · receive", kept, "$kept · 🔒 fidelity bond")) {
                    val out = I18n.tr(line)
                    assertTrue("$l: \"$line\" -> \"$out\"", out.contains(kept))
                    // The name shows as it is: the marks around it draw as nothing.
                    assertEquals(name, out.substring(out.indexOf(kept) + 1, out.indexOf(kept) + 1 + name.length))
                }
            }
        }
        // The same word where it is a word still goes through the table.
        I18n.lang.value = I18n.ES
        assertEquals("Fecha", I18n.tr("Date"))
        assertEquals("Date · recibir", I18n.tr(com.kilombino.pyblockwatch.data.JoinMarket.jarName(3) + " · receive").replace("\u2068", "").replace("\u2069", ""))
    }

    /** 1.8.0: recovering coins sent from the other chain to the Lightning node, and the BTC-only warnings, in every language. */
    @Test fun otherChainRecoveryTexts() {
        val shown = listOf(FUND_ONLY_BTC, RECEIVE_ONLY_BTC, "Recover coins sent from Spamcoin", "↩ Recover coins sent from Spamcoin",
            "Move the coins on Spamcoin", "ALLOW LOOKING AT SPAMCOIN", "LOOK FOR COINS", "LOOK AGAIN",
            "looking at the node's addresses…", "checked 40 addresses…", "signing for Spamcoin…",
            "Sent on Spamcoin", "Checked 207 addresses of the node: 5 used on BTC; on Spamcoin: nothing.",
            "Checked 186 addresses of the node: 26 used on BTC, 2 on Spamcoin.",
            "2 coins still unconfirmed on Spamcoin: look again once they confirm.",
            "1 coins also exist on Bitcoin BLAKE2b (BTC): they are the node's and are left alone.",
            "Nothing to recover: no confirmed coins on Spamcoin at the node's addresses.",
            "57 000 sats · 2 coins on Spamcoin", "Check before signing", "To",
            "2 coins at the Lightning node's addresses", "SIGN AND SEND", "Where to",
            "My Spamcoin wallet in Kilowallet", "Another address (paste or scan)", "address on Spamcoin",
            "📷 SCAN", "Not a valid mainnet address (bc1…, 1… or 3…).", "Enter an address.", "fee 312 sats",
            "312 sats · 2 sat/vB · replaceable", "That is one of the node's own addresses: pick another.",
            "The coins (500 sats) do not cover the fee (900 sats).")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            I18n.lang.value = l
            shown.forEach { k -> val t = I18n.tr(k); assertTrue("$l: \"$k\" -> \"$t\"", t != k) }
        }
        I18n.lang.value = I18n.ES
    }

    /** 1.8.0: "How to connect your own node" (Umbrel, StartOS), every text in every language. */
    @Test fun nodeGuideTexts() {
        val keys = listOf(
            "How to connect your own node",
            "📖 How to connect your own node (Umbrel, StartOS)",
            "One person, one node: with your own node, nobody else sees your addresses. Kilowallet talks to the Electrum server of your Bitcoin BLAKE2b (BTC) node (simplest), or to the node itself by RPC.",
            "First: the node and its Electrum server",
            "On your Umbrel, from Kilombino's app store, install Bitcoin Knots BLAKE2b (the node for Bitcoin BLAKE2b, BTC) and let it sync fully. A Spamcoin node won't do.",
            "Install Fulcrum from the same store (kilombino-fulcrum), or Electrs Pruned if your node is pruned (it works with Kilowallet 1.8.5 and later), and wait until it has indexed the whole chain.",
            "On StartOS, from Kilombino's registry (registry.kilombino.com), install Bitcoin Knots BLAKE2b (the node for Bitcoin BLAKE2b, BTC) and let it sync fully. A Spamcoin node won't do.",
            "Install Fulcrum for it and wait until it has indexed the whole chain.",
            "At home (same Wi-Fi)",
            "For the host, use your Umbrel's IP address (e.g. 192.168.1.20: your router's list of devices shows it); umbrel.local is the alternative, but Android often can't resolve it. For the port, open your Electrum server's app on the Umbrel and tap Connect: use the port your Electrum app on the Umbrel shows (50001 for Fulcrum and the official Electrs, 50201 for Paul's Electrs Pruned, 50601 for Kilombino's Electrs Pruned).",
            "Open Fulcrum › Interfaces › Electrum: copy the .local address with its SSL port (or use the node's IP).",
            "In Kilowallet: Settings › Your node. Paste it (host:port, or the whole ssl://… or tcp://… line) or scan the QR, then tap CONNECT.",
            "At home you need neither Orbot nor the \"Connect to the server through Tor\" switch: an address on your home network always connects directly. It only works while the phone is on the same Wi-Fi as the node.",
            "Away from home (recommended: Tor)",
            "On the same Connect page, copy the Tor address: the server's .onion and the port shown with it.",
            "In Fulcrum › Interfaces › Electrum, copy the Tor address: the .onion with port 50001.",
            "In Kilowallet: Settings › Your node, paste the .onion address and tap CONNECT. A .onion always goes through Kilowallet's own Tor (arm64 phones), so no Orbot is needed. The \"Connect to the server through Tor\" switch is for away from home too: with it on, the other servers the app asks never see your address (an address on your home network still connects directly).",
            "Never open ports on your router for this: Tor reaches the node from anywhere without it.",
            "It worked when it says ✓ Connected to your Electrum server: the wallet then looks at everything again from your node. The line \"Now:\" shows which server is in use.",
            "Without an Electrum server: the node's RPC",
            "Bitcoin Knots app › Connect › RPC: host, port 8332, user and password. Paste the address in the same field and fill in the user and password below it, or use the node's RPC section of the settings. No extra app, but the node's wallet must be on.",
            "Bitcoin Knots › Interfaces › RPC (https://….local:8332 at home, http://….onion:8332 from anywhere); user and password from Actions › Generate RPC User Credentials. The node's wallet must be on.",
            "If it doesn't connect",
            "\"not on BLAKE2b\" or the wrong chain",
            "That server follows Spamcoin. Use the Electrum server of your Bitcoin BLAKE2b node.",
            "A .onion doesn't answer",
            "Kilowallet has its own Tor: Orbot isn't needed. Turn off Orbot's VPN (Tor inside Tor often fails) and give the first connection a minute.",
            "SSL or not",
            "Use the port that matches: ssl:// with the SSL port, tcp:// with the plain one (the Umbrel's Electrum apps and most .onion addresses are plain: 50001, 50201, 50601). A mix-up shows as a closed or broken connection.",
            "umbrel.local or .local doesn't open",
            "Android often can't resolve .local names: use the node's IP address instead (e.g. 192.168.1.20:50001). The phone must be on the same Wi-Fi as the node.",
            "Nothing answers at home",
            "At home neither Orbot nor the Tor switch is needed. If Orbot's VPN (or another VPN) is on, turn it off: it blocks the way to your home network too. Check the port is the one your Electrum app on the node shows.",
            "It connects but shows nothing",
            "The Electrum server is still indexing: it answers in full only once it has caught up with the chain.",
            "copy this",
            "✓ Connected to your Electrum server")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
    }

    /** 1.8.4: a server on the home network goes direct (never through Tor), the .local hint, the LND rescue's checks: every language. */
    @Test fun homeNetworkAndRescue184Texts() {
        val keys = listOf(
            "Android often can't resolve .local names: use the node's IP address (e.g. 192.168.1.20) instead. The phone must be on the same Wi-Fi as the node.",
            "{0} did not answer in time. Is the node on, and is this phone on the same Wi-Fi? If Orbot's VPN (or another VPN) is on, turn it off: it can block the way to your home network.",
            "A VPN is on (Orbot or another). An address on your home network doesn't need it, and the VPN can block the way to it: if the node doesn't answer, turn the VPN off.",
            "A server on your home network (192.168.x.x, umbrel.local…) always connects directly: Tor can't reach it, and it doesn't need it.",
            "These seed words are not the ones the scan used: type them again and FIND BTC.",
            "The seed words are no longer on screen: type them again and FIND BTC.",
            "Could not read {0}… on the SHA-256 chain to check a close ({1}). Try again later.",
            "{0}… has no output {1} on the SHA-256 chain.",
            "Could not ask the BLAKE2b server whether a close is already there ({0}). Nothing was offered; try again later.")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("192.168.1.20:50001 no respondió a tiempo. ¿Está el nodo encendido y este móvil en la misma wifi? Si tienes activada la VPN de Orbot (u otra VPN), apágala: puede bloquear el camino a tu red de casa.",
            I18n.tr("192.168.1.20:50001 did not answer in time. Is the node on, and is this phone on the same Wi-Fi? If Orbot's VPN (or another VPN) is on, turn it off: it can block the way to your home network."))
        assertEquals("No se pudo leer aabbccdd… en la cadena SHA-256 para comprobar un cierre (timeout). Inténtalo más tarde.",
            I18n.tr("Could not read aabbccdd… on the SHA-256 chain to check a close (timeout). Try again later."))
    }

    /** 1.8.1: channel liquidity (reserves, max per payment), Spamcoin wording and the converter, in every language. */
    @Test fun consolidation181Texts() {
        val shown = listOf("active · can send 12 345 · can receive 439 375", "can send 12 345",
            "yours 295 000 · reserve kept in the channel: 7 494 yours, 7 494 theirs",
            "Can send 12 345 · can receive 439 375 sats", "Max per payment: send 12 345 · receive 439 375",
            "You can receive up to 439 375 sats; at most 439 375 in one payment.",
            "More than your channels can receive (439 375 sats): the payment would fail.",
            "More than one channel can take (439 375 sats): it arrives only if the payer splits it over several channels.",
            "Recover coins sent from Spamcoin", "ALLOW LOOKING AT SPAMCOIN",
            "Prices from mempool.kilombino.com, updated 12:00. Poolcoins and Poolsats are the units of Spamcoin (1 Poolcoin = 100 000 000 Poolsats).",
            "The BTC, sats, Poolcoins, Poolsats, EUR and USD converter, over the home screen.",
            JamViewModel.bondBroadcastError("non-final"),
            "A coin you ticked is not in the list (still loading, or spent): wait a moment, or untick it.",
            "Could not delete the node: unknown error",
            "The download is far bigger than an APK of this app. Nothing was installed.")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            I18n.lang.value = l
            shown.forEach { k -> val t = I18n.tr(k); assertTrue("$l: \"$k\" -> \"$t\"", t != k && "can send" !in t && "can receive" !in t) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("activo · puede enviar 12 345 · puede recibir 439 375", I18n.tr("active · can send 12 345 · can receive 439 375"))
    }

    /** 1.8.1: a plain send from the jars signed by SeedSigner, as the screen builds its lines, in every language. */
    @Test fun jarSpendTexts() {
        val apricot = com.kilombino.pyblockwatch.data.JoinMarket.jarName(0)
        val shown = listOf(JARS_LINKED, JAR_XBT_MODE, "Send from the jars · SeedSigner",
            "1. On SeedSigner: Scan, then hold it up to this code. Check the amount, the destination and the change on its screen, and approve.",
            "Sends 40 000 sats · fee 284 sats", "From: $apricot · 2 coins", "Change: 59 716 sats back to $apricot (its change addresses)",
            "No change: everything picked goes out (less the fee).", "No confirmed jar coins to send.", "Everything picked", "Amount (sats)",
            "Pick at least one coin.", "Only confirmed jar coins can be sent (not bonds, not immature rewards).",
            "The coins picked (10 000 sats) don't cover 9 990 sats and the fee.", "Enter an amount in sats, or MAX.",
            "📤 SEND FROM THE JARS WITH SEEDSIGNER",
            "This wallet has no keys. To spend, use Jam, or sign with SeedSigner from here: a plain send from the jars, or an unlocked fidelity bond.")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            I18n.lang.value = l
            shown.forEach { k -> val t = I18n.tr(k); assertTrue("$l: \"$k\" -> \"$t\"", t != k) }
            // The jar's name is never translated.
            assertTrue(I18n.tr("From: $apricot · 2 coins").contains("Apricot"))
        }
        I18n.lang.value = I18n.ES
    }

    /** 1.8.1: the consolidation's refusals (replay check, keys at signing time, the pinned update certificate), in every language. */
    @Test fun consolidationRefusalTexts() {
        val shown = listOf("The other chain's server can't be asked whether these coins are there too (no answer). Nothing was signed; try again later.",
            "2 of these coins also exist, unmoved, on BTC: this sweep could be replayed there and move them on BTC too. Sweep this key on BTC first (switch chain), then come back.",
            "The key in the field is not the one reviewed: look for its coins again.", "A coin's key does not match. Nothing was signed.",
            "The download is not signed with Kilowallet's release certificate. Nothing was installed.")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            I18n.lang.value = l
            shown.forEach { k -> val t = I18n.tr(k); assertTrue("$l: \"$k\" -> \"$t\"", t != k) }
        }
        I18n.lang.value = I18n.ES
    }

    /** 1.8.1 (TG 19608): a coin stuck in a pool, spent to unlock it, in every language. */
    @Test fun stuckCoinTexts() {
        val shown = listOf("Stuck in a pool", "Coin stuck in a pool — spend it to unlock it", "Coin stuck in a pool — available after 14:05",
            "Spend a coin stuck in a pool?", "SPEND IT", HELD_COIN_WARNING, HELD_COIN_PAY_WARNING)
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            I18n.lang.value = l
            shown.forEach { k -> val t = I18n.tr(k); assertTrue("$l: \"$k\" -> \"$t\"", t != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Moneda atascada en un pool — gástala para desbloquearla", I18n.tr("Coin stuck in a pool — spend it to unlock it"))
    }
}
