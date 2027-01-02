package com.kilombino.pyblockwatch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import com.kilombino.pyblockwatch.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.launch
import com.kilombino.pyblockwatch.crypto.Bip39
import java.security.SecureRandom

// ------------------------------------------------------------------- create with dice

/**
 * Generate a seed the SeedSigner way: roll a physical die and tap what it shows, 50 times for
 * 12 words or 99 for 24. The rolls become entropy by SHA-256 (so the same rolls reproduce the
 * same seed on air-gapped hardware); the app never sees a network or the device RNG unless the
 * user picks the shortcut. The mnemonic is shown once to write down, then encrypted behind the
 * biometric gate on "create".
 */
@Composable
fun DiceScreen(vm: WalletViewModel, onBack: () -> Unit) {
    // The rolls are the seed (SHA-256 of them): no screenshots, recordings or recents thumbnail.
    SecureWhileShown()
    val activity = LocalContext.current as FragmentActivity
    var strength by remember { mutableStateOf(256) }          // 24 words by default
    var rolls by remember { mutableStateOf("") }
    var mnemonic by remember { mutableStateOf<List<String>?>(null) }
    // The Ark wallet's passphrase when its words are reused, so both stay one wallet.
    var arkPassphrase by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val needed = if (strength == 128) 50 else 99

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(8.dp)) // the status bar is already left out (safeDrawing at the root)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("New wallet", style = MaterialTheme.typography.titleLarge, color = Purple,
                 modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("back", color = TextSoft,
                style = MaterialTheme.typography.bodySmall) }
        }

        val words = mnemonic
        if (words == null) {
            Panel(accent = Purple) {
                SectionLabel("Roll dice for your seed")
                Spacer(Modifier.height(8.dp))
                Explain("Tap the number each roll of a real die shows. $needed rolls become your " +
                    "seed by SHA-256 — the same rolls give the same seed on a SeedSigner, so you " +
                    "can verify this offline. Nothing leaves the phone.")
            }

            val arkCtx = LocalContext.current.applicationContext
            if (com.kilombino.pyblockwatch.ark.Ark.hasWords(arkCtx)) {
                Panel(accent = Good) {
                    SectionLabel("You already have Ark words", Good)
                    Spacer(Modifier.height(6.dp))
                    Explain("Use the same words for this spending wallet, so one set of words backs up both.")
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            Biometric.confirm(activity, "Use your Ark words", "Confirm it is you",
                                onSuccess = {
                                    runCatching {
                                        val ark = com.kilombino.pyblockwatch.ark.Ark
                                        ark.words(arkCtx) to ark.passphrase(arkCtx)
                                    }.onSuccess { (w, p) -> arkPassphrase = p; mnemonic = w }
                                        .onFailure { error = it.message }
                                },
                                onError = { error = it })
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Good, contentColor = Ink),
                        shape = PillShape, modifier = Modifier.fillMaxWidth(),
                    ) { Text("USE MY ARK WORDS", style = MaterialTheme.typography.titleMedium) }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                WordCountChip("12 words", strength == 128, Modifier.weight(1f)) { strength = 128; rolls = "" }
                WordCountChip("24 words", strength == 256, Modifier.weight(1f)) { strength = 256; rolls = "" }
            }

            Panel(accent = Orange) {
                Text("${rolls.length} / $needed rolls",
                     style = MaterialTheme.typography.titleMedium, color = Orange)
                // The last rolls, so every tap visibly lands (and a wrong one is easy to spot and undo).
                Text(if (rolls.isEmpty()) "tap the number on the die" else "… " + rolls.takeLast(12).toList().joinToString(" "),
                     style = MaterialTheme.typography.bodyMedium, color = TextSoft, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    for (n in 1..6) {
                        DieButton(n, enabled = rolls.length < needed, modifier = Modifier.weight(1f)) {
                            if (rolls.length < needed) rolls += n.toString()
                        }
                    }
                }
                // Well below the dice, so a slip off a die never undoes or clears anything;
                // clearing asks first.
                Spacer(Modifier.height(36.dp))
                var askClear by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { if (rolls.isNotEmpty()) rolls = rolls.dropLast(1) }) {
                        Text("⌫ undo last", color = TextSoft, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { if (rolls.isNotEmpty()) askClear = true }) {
                        Text("clear all", color = TextFaint, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (askClear) KwAlertDialog(
                    onDismissRequest = { askClear = false },
                    title = { Text("Clear all ${rolls.length} rolls?") },
                    text = { Text("You would start again from the first roll.") },
                    confirmButton = { TextButton(onClick = { rolls = ""; askClear = false }) { Text("CLEAR", color = Bad) } },
                    dismissButton = { TextButton(onClick = { askClear = false }) { Text("KEEP THEM", color = TextSoft) } },
                    containerColor = PanelBg, titleContentColor = TextMain, textContentColor = TextSoft,
                )
            }

            error?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }

            // Rolls that look made up (Coldcard does the same) get a warning before they become a seed.
            var suspicious by remember { mutableStateOf<List<String>?>(null) }
            val generate = {
                error = null
                runCatching { Bip39.fromEntropy(Bip39.entropyFromDiceRolls(rolls, strength)) }
                    .onSuccess { mnemonic = it }
                    .onFailure { error = it.message }
            }
            suspicious?.let { why ->
                KwAlertDialog(
                    onDismissRequest = { suspicious = null },
                    title = { Text("These don't look like real dice") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            why.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                            Text("Numbers made up by hand are far easier to guess than real rolls, and anyone who " +
                                "guesses your seed takes your coins. Roll a real die for every number.",
                                style = MaterialTheme.typography.bodySmall, color = Warn)
                        }
                    },
                    confirmButton = { TextButton(onClick = { suspicious = null; rolls = "" }) { Text("ROLL AGAIN", color = Good) } },
                    dismissButton = { TextButton(onClick = { suspicious = null; generate() }) {
                        Text("I ROLLED REAL DICE", color = TextFaint) } },
                    containerColor = PanelBg, titleContentColor = TextMain, textContentColor = TextSoft,
                )
            }
            Button(
                onClick = {
                    val why = com.kilombino.pyblockwatch.crypto.DiceCheck.problems(rolls)
                    if (why.isNotEmpty()) suspicious = why else generate()
                },
                enabled = rolls.length == needed,
                colors = ButtonDefaults.buttonColors(containerColor = Purple, contentColor = Ink),
                shape = PillShape,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("GENERATE SEED", style = MaterialTheme.typography.titleMedium) }

        } else {
            SeedBackup(
                words = words,
                initialPassphrase = arkPassphrase,
                onDiscard = { mnemonic = null; rolls = ""; arkPassphrase = "" },
                onConfirm = { passphrase ->
                    error = null
                    runCatching { vm.seedEncryptCipher() }
                        .onSuccess { cipher ->
                            Biometric.authenticate(
                                activity, "Protect your seed",
                                "Unlock to encrypt and store it",
                                cipher,
                                onSuccess = { authed -> vm.createHotWallet(words, passphrase, authed) { error = it } },
                                onError = { error = it },
                            )
                        }
                        .onFailure { error = it.message }
                },
            )
            error?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun WordCountChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(11.dp))
            .background(if (selected) Purple.copy(alpha = 0.18f) else PanelSoft)
            .clickable(onClick = onClick).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = if (selected) Purple else TextSoft,
             style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun DieButton(n: Int, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    // Like a keyboard key: it lights up and gives a tick under the finger, so each tap is felt.
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Column(
        modifier.clip(RoundedCornerShape(10.dp))
            .background(when { !enabled -> PanelSoft; pressed -> Orange.copy(alpha = 0.55f); else -> Orange.copy(alpha = 0.16f) })
            .clickable(interactionSource = source, indication = androidx.compose.material3.ripple(color = Orange), enabled = enabled) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                onClick()
            }.padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("$n", color = if (!enabled) TextFaint else if (pressed) Ink else Orange,
             style = MaterialTheme.typography.titleLarge)
    }
}

/**
 * The optional BIP-39 passphrase ("25th word"), asked twice when creating a wallet and once
 * when restoring. Shows the master fingerprint of words + passphrase so the user can write
 * it down and later check they typed the same passphrase: a different one opens a different,
 * empty wallet without any error.
 */
@Composable
fun PassphraseFields(
    words: List<String>?, passphrase: String, onPassphrase: (String) -> Unit,
    repeat: String?, onRepeat: ((String) -> Unit)?,
) {
    var visible by remember { mutableStateOf(false) }
    Panel(accent = Orange) {
        SectionLabel("Passphrase (optional)", Orange)
        Spacer(Modifier.height(6.dp))
        Explain("Leave it EMPTY for a wallet without a passphrase, the usual choice. If you add one, read this first:")
        Spacer(Modifier.height(4.dp))
        listOf(
            "Without the passphrase, your words open a different wallet: an empty one. Words alone are no longer a backup.",
            "If you lose the passphrase, you lose the funds. Nobody can recover it, not even with the words.",
            "Write it down, and keep it apart from the words: whoever finds both has everything.",
            "Every character counts: upper and lower case, spaces (also at the start or the end) and accents.",
        ).forEach { Text("•  $it", style = MaterialTheme.typography.bodySmall, color = TextSoft) }
        Spacer(Modifier.height(8.dp))
        val transform = if (visible) androidx.compose.ui.text.input.VisualTransformation.None
            else androidx.compose.ui.text.input.PasswordVisualTransformation()
        OutlinedTextField(
            value = passphrase, onValueChange = { onPassphrase(it.replace("\n", "")) },
            label = { Text("passphrase (empty = none)", style = MaterialTheme.typography.bodySmall) },
            textStyle = MaterialTheme.typography.bodyMedium, singleLine = true,
            visualTransformation = transform,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        if (repeat != null && onRepeat != null && passphrase.isNotEmpty()) {
            OutlinedTextField(
                value = repeat, onValueChange = { onRepeat(it.replace("\n", "")) },
                label = { Text("repeat passphrase", style = MaterialTheme.typography.bodySmall) },
                textStyle = MaterialTheme.typography.bodyMedium, singleLine = true,
                visualTransformation = transform, isError = repeat.isNotEmpty() && repeat != passphrase,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (repeat != null && passphrase.isNotEmpty()) Text(
            when {
                repeat.isEmpty() -> "Type it again to confirm it. The wallet is not created until both match."
                repeat != passphrase -> "The two passphrases do not match."
                else -> "Both match."
            },
            color = if (repeat.isNotEmpty() && repeat != passphrase) Bad else if (repeat == passphrase) Good else TextFaint,
            style = MaterialTheme.typography.bodySmall)
        if (passphrase.isNotEmpty() && passphrase.length < 12) Text(
            "Short passphrase (${passphrase.length} characters): someone who finds your words could guess it. " +
                "Use at least 12 characters, or several words.",
            color = Warn, style = MaterialTheme.typography.bodySmall)
        if (passphrase.isNotEmpty() && passphrase != passphrase.trim()) Text(
            "It starts or ends with a space. That space is part of the passphrase and you will have to type it every time.",
            color = Warn, style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (passphrase.isEmpty()) "No passphrase." else "${passphrase.length} characters",
                 color = TextFaint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            if (passphrase.isNotEmpty()) TextButton(onClick = { visible = !visible }) {
                Text(if (visible) "hide" else "show", color = Orange, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (words != null && Bip39.isValid(words)) {
            var fp by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(words, passphrase) {
                fp = null
                kotlinx.coroutines.delay(300)
                fp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    com.kilombino.pyblockwatch.crypto.Bip32Priv.fromSeed(Bip39.toSeed(words, passphrase))
                        .fingerprint().joinToString("") { "%02x".format(it) }
                }
            }
            Text("Wallet fingerprint: ${fp ?: "…"}", color = TextSoft,
                 style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            Text("Write it down too: the same words and passphrase always give this fingerprint " +
                "(Sparrow and SeedSigner show the same one).",
                 color = TextFaint, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SeedBackup(
    words: List<String>, initialPassphrase: String, onDiscard: () -> Unit, onConfirm: (passphrase: String) -> Unit,
) {
    SecureWhileShown()
    var passphrase by remember { mutableStateOf(initialPassphrase) }
    var repeat by remember { mutableStateOf(initialPassphrase) }
    var checking by remember { mutableStateOf(false) }
    if (checking) { WordsCheck(words, onBack = { checking = false }, onOk = { onConfirm(passphrase) }); return }
    Panel(accent = Bad) {
        SectionLabel("Write these ${words.size} words down", Bad)
        Spacer(Modifier.height(6.dp))
        Explain("This is the ONLY backup of your money. Anyone who sees it can take your coins; " +
            "if you lose it, no one can recover them. Write it on paper — never a photo or the cloud.")
    }
    Spacer(Modifier.height(10.dp))
    Panel(accent = Purple) {
        SelectionContainer { WordColumns(words) }
    }
    Spacer(Modifier.height(12.dp))
    PassphraseFields(words, passphrase, { passphrase = it }, repeat, { repeat = it })
    Spacer(Modifier.height(12.dp))
    // Optional: ask some of the words back before creating it.
    TextButton(onClick = { checking = true }, enabled = passphrase.isEmpty() || repeat == passphrase,
        modifier = Modifier.fillMaxWidth()) {
        Text("CHECK MY WORDS FIRST (optional)", color = Purple, style = MaterialTheme.typography.bodyMedium)
    }
    Button(
        onClick = { onConfirm(passphrase) },
        enabled = passphrase.isEmpty() || repeat == passphrase,
        colors = ButtonDefaults.buttonColors(containerColor = Purple, contentColor = Ink),
        shape = PillShape, modifier = Modifier.fillMaxWidth(),
    ) { Text(if (passphrase.isEmpty()) "I'VE WRITTEN IT DOWN — CREATE"
             else "I'VE WRITTEN BOTH DOWN — CREATE", style = MaterialTheme.typography.titleMedium) }
    TextButton(onClick = onDiscard, modifier = Modifier.fillMaxWidth()) {
        Text("start over", color = TextFaint, style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * Before the wallet is created, three of the words asked back at random positions: proof they
 * were really written down (and in order), with the same suggestions as when restoring.
 */
@Composable
private fun WordsCheck(words: List<String>, onBack: () -> Unit, onOk: () -> Unit) {
    SecureWhileShown()
    val picks = remember { words.indices.shuffled().take(3).sorted() }
    val typed = remember { androidx.compose.runtime.mutableStateListOf("", "", "") }
    var wrong by remember { mutableStateOf(false) }
    Panel(accent = Purple) {
        SectionLabel("Check your words", Purple)
        Spacer(Modifier.height(6.dp))
        Explain("From what you wrote down, type these words. If one does not match, go back and correct your copy. " +
            "This check is optional: you can also go back and create the wallet straight away.")
        Spacer(Modifier.height(8.dp))
        picks.forEachIndexed { k, i ->
            OutlinedTextField(value = typed[k], onValueChange = { typed[k] = it.trim().lowercase(); wrong = false },
                label = { Text("word ${i + 1}", style = MaterialTheme.typography.bodySmall) },
                singleLine = true, textStyle = MaterialTheme.typography.bodyMedium,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None, autoCorrectEnabled = false,
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                modifier = Modifier.fillMaxWidth())
            val sugg = typed[k].takeIf { it.length >= 2 && it !in com.kilombino.pyblockwatch.crypto.Bip39Wordlist.WORDS }
                ?.let { t -> com.kilombino.pyblockwatch.crypto.Bip39Wordlist.WORDS.filter { it.startsWith(t) }.take(4) }.orEmpty()
            if (sugg.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                sugg.forEach { w -> TextButton(onClick = { typed[k] = w }) { Text(w, color = Purple, style = MaterialTheme.typography.bodySmall) } }
            }
        }
        if (wrong) Text("At least one does not match. Check your copy against the words shown.", color = Bad,
            style = MaterialTheme.typography.bodySmall)
    }
    Spacer(Modifier.height(10.dp))
    Button(
        onClick = { if (picks.indices.all { typed[it] == words[picks[it]] }) onOk() else wrong = true },
        enabled = typed.all { it.isNotBlank() },
        colors = ButtonDefaults.buttonColors(containerColor = Purple, contentColor = Ink),
        shape = PillShape, modifier = Modifier.fillMaxWidth(),
    ) { Text("CHECK — CREATE", style = MaterialTheme.typography.titleMedium) }
    TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
        Text("show the words again", color = TextFaint, style = MaterialTheme.typography.bodySmall)
    }
}

// ------------------------------------------------------------------- restore from words

@Composable
fun RestoreScreen(vm: WalletViewModel, onBack: () -> Unit) {
    val activity = LocalContext.current as FragmentActivity
    // The words as 12 (or 24) boxes; see SeedWordsInput.
    val words = remember { androidx.compose.runtime.mutableStateListOf<String>().apply { repeat(12) { add("") } } }
    var passphrase by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(8.dp)) // the status bar is already left out (safeDrawing at the root)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Restore wallet", style = MaterialTheme.typography.titleLarge, color = Purple,
                 modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("back", color = TextSoft,
                style = MaterialTheme.typography.bodySmall) }
        }
        Panel(accent = Purple) {
            SectionLabel("Enter your seed words")
            Spacer(Modifier.height(8.dp))
            Explain("Type your 12 or 24 BIP-39 words, one per box (or paste them all in the first). " +
                "Tap a suggestion to fill a word in. They are checked before anything is stored, and " +
                "then encrypted behind your biometric. If the wallet had a passphrase, type it below " +
                "exactly; if it had none, leave it empty.")
        }
        SeedWordsInput(words)
        PassphraseFields(words.toList(), passphrase, { passphrase = it }, null, null)
        error?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }
        Button(
            onClick = {
                val words = seedWordsOrNull(words) ?: run { error = "Fill in every word with a BIP-39 word."; return@Button }
                if (!Bip39.isValid(words)) { error = "These words are not a valid seed: one is wrong or out of order (the checksum fails)."; return@Button }
                runCatching { vm.seedEncryptCipher() }.onSuccess { cipher ->
                    Biometric.authenticate(
                        activity, "Protect your seed", "Unlock to encrypt and store it", cipher,
                        onSuccess = { authed -> vm.createHotWallet(words, passphrase, authed) { error = it } },
                        onError = { error = it },
                    )
                }.onFailure { error = it.message }
            },
            enabled = words.all { it.isNotBlank() },
            colors = ButtonDefaults.buttonColors(containerColor = Purple, contentColor = Ink),
            shape = PillShape, modifier = Modifier.fillMaxWidth(),
        ) { Text("RESTORE", style = MaterialTheme.typography.titleMedium) }
    }
}

// ------------------------------------------------------------------- send

@Composable
fun SendSheet(vm: WalletViewModel, accent: Color, onClose: () -> Unit) {
    FlowOpenWhileShown()
    val activity = LocalContext.current as FragmentActivity
    val state by vm.state.collectAsState()
    var to by remember { mutableStateOf("") }
    var askedSave by remember { mutableStateOf(false) }
    var amount by remember { mutableStateOf("") }
    var feeRate by remember { mutableStateOf("2") }
    var coinControl by remember { mutableStateOf(false) }
    val selectedOutpoints = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    // RELEASE MY COIN: the held Kilojoin round whose coins this send moves home, and MAX kept in step with the fee.
    var releasing by remember { mutableStateOf<String?>(null) }
    var sweep by remember { mutableStateOf(false) }
    // A held coin tapped in coin control: asked about before it is freed and ticked.
    var askHeld by remember { mutableStateOf<HeldUtxo?>(null) }
    val sheetScope = rememberCoroutineScope()
    // More recipients in the same transaction (BTC only): address and amount per row.
    val extraTo = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val extraAmount = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val multi = state.selected == com.kilombino.pyblockwatch.chain.Chain.BLAKE2B
    var showScanner by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val context = LocalContext.current
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) showScanner = true }
    LaunchedEffect(state.selected) { vm.loadUtxos() }
    // Back from a payment's pool sheet: the payment as it was, recipients, amounts and ticked coins.
    LaunchedEffect(Unit) {
        val d = com.kilombino.pyblockwatch.coinjoin.CoinjoinPayment.backToSend.value ?: return@LaunchedEffect
        com.kilombino.pyblockwatch.coinjoin.CoinjoinPayment.backToSend.value = null
        to = d.to; amount = d.amount; feeRate = d.feeRate; coinControl = d.coinControl
        releasing = d.release; sweep = d.sweep
        selectedOutpoints.clear(); selectedOutpoints.addAll(d.selected)
        extraTo.clear(); extraTo.addAll(d.extraTo); extraAmount.clear(); extraAmount.addAll(d.extraAmount)
    }
    // Sending all of the ticked coins (a release): the amount follows the fee rate and the coins as they load.
    LaunchedEffect(sweep, feeRate, state.utxos, selectedOutpoints.toList()) {
        if (!sweep) return@LaunchedEffect
        val sel = (state.utxos ?: return@LaunchedEffect).filter { "${it.txid}:${it.vout}" in selectedOutpoints }
        if (sel.isNotEmpty()) amount = vm.maxSendable(feeRate.toDoubleOrNull() ?: 1.0, sel).toString()
    }
    askHeld?.let { h ->
        val ctx = LocalContext.current
        StuckCoinDialog(h.pay, onDismiss = { askHeld = null }) {
            askHeld = null
            val op = "${h.utxo.txid}:${h.utxo.vout}"
            sheetScope.launch {
                if (vm.releaseHeld(listOf(h.key))) { if (op !in selectedOutpoints) selectedOutpoints.add(op) }
                else android.widget.Toast.makeText(ctx, com.kilombino.pyblockwatch.ui.i18n.I18n.tr("That round can't be released yet."),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    // Each payment gets its own offer to save the destination.
    val sent = state.sendPhase is SendPhase.Sent
    LaunchedEffect(sent) { if (!sent) askedSave = false }
    if (showScanner) {
        QrScannerDialog(
            onResult = { raw ->
                var v = raw.trim()
                // Accept a plain address or a BIP-21 URI (bitcoin:ADDR?amount=…), any case.
                val scheme = v.indexOf(':')
                if (scheme in 1..10 && v.substring(0, scheme).lowercase() == "bitcoin") v = v.substring(scheme + 1)
                v = v.substringBefore("?").trim()
                to = v
                showScanner = false
            },
            onDismiss = { showScanner = false },
        )
    }

    // On REVIEW and on the PSBT's export the screen goes back up to this sheet's top: what to check
    // (or the QR to show) is there, and the screen stayed at the bottom where the button was.
    val screen = LocalScreenScroll.current
    var topY by remember { mutableStateOf(0f) }
    val margin = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }
    val step = state.sendPhase.let { it is SendPhase.Review || it is SendPhase.AwaitingSignature }
    LaunchedEffect(state.sendPhase::class) {
        // Once the new step is laid out: the sheet's top a little under the screen's top.
        if (step && screen != null) { kotlinx.coroutines.delay(150); runCatching { screen.animateScrollBy(topY - margin) } }
    }
    // Back to edit from the review: coin control as it was, its coins read again (the ticked ones kept).
    val editing = state.sendPhase is SendPhase.Editing || state.sendPhase is SendPhase.Failed
    LaunchedEffect(editing, coinControl, state.utxos == null) {
        if (editing && coinControl && state.utxos == null && !state.utxosLoading) vm.loadUtxos()
    }
    Spacer(Modifier.height(1.dp).onGloballyPositioned { topY = it.positionInRoot().y })
    Panel(accent = accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("send", accent)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { vm.resetSend(); onClose() }) {
                Text("✕", color = TextSoft, style = MaterialTheme.typography.titleLarge)
            }
        }
        Spacer(Modifier.height(8.dp))
        if (releasing != null && state.sendPhase !is SendPhase.Sent) {
            Text("Releasing a coin held by a Kilojoin round: this sends it to a new address of your own. " +
                "The round's transaction can then never go out; it ends here once this one is 6 blocks deep.",
                color = Warn, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
        }

        when (val phase = state.sendPhase) {
            is SendPhase.Sent -> if (releasing != null) {
                PaymentDone("Your coin is on its way back", "Once this transaction is 6 blocks deep the round can never go out, and it ends. " +
                    "Follow it in the coinjoin tab.", accent)
                Spacer(Modifier.height(6.dp))
                Text(phase.txid, color = TextSoft, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { vm.resetSend(); onClose() },
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
                    shape = PillShape, modifier = Modifier.fillMaxWidth()) {
                    Text("DONE", style = MaterialTheme.typography.titleMedium)
                }
            } else {
                // A payment to yourself (an exact coin, a consolidation) is not a contact.
                // Checking every derived address is slow (pure-Kotlin EC math): once, off the main thread.
                val own by produceState<Boolean?>(null, phase.txid) {
                    value = withContext(Dispatchers.Default) { vm.isOwnAddress(to) }
                }
                if (!askedSave && own == false) SaveContactPrompt(to.trim(), accent) { askedSave = true }
                PaymentDone("Payment sent", "It's on its way: it shows in the mempool now and confirms with the next blocks.", accent)
                Spacer(Modifier.height(6.dp))
                // Tap the txid (or DETAILS) for the transaction window: copy it, or open it on the explorer.
                var details by remember(phase.txid) { mutableStateOf(false) }
                val sentChain = vm.state.collectAsState().value.selected
                if (details) TxDetailDialog(phase.txid, accent, vm.explorerFor(sentChain),
                    status = "just sent · in the mempool", onSpeedUp = null, onClose = { details = false }, vm = vm, chain = sentChain, pending = true)
                Text(phase.txid, color = TextSoft, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.clickable { details = true })
                val clip = androidx.compose.ui.platform.LocalClipboardManager.current
                var copied by remember(phase.txid) { mutableStateOf(false) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(phase.txid)); copied = true }) {
                        Text(if (copied) "COPIED ✓" else "📋 COPY TXID", color = accent) }
                    TextButton(onClick = { details = true }) { Text("🔎 DETAILS", color = accent) }
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { vm.resetSend(); onClose() },
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
                    shape = PillShape, modifier = Modifier.fillMaxWidth()) {
                    Text("DONE", style = MaterialTheme.typography.titleMedium)
                }
            }

            is SendPhase.Review -> {
                val d = phase.draft
                if (d.handle != null) {
                    // A user@domain handle: what gets paid is the address it resolved to, in full.
                    RowLine("To", d.handle, accent)
                    Text("resolves to " + d.toAddress, color = TextSoft, style = MaterialTheme.typography.bodySmall)
                } else RowLine("To", shortAddress(d.toAddress), accent)
                if (d.silentRecipient != null) {
                    Text("→ silent payment (BIP-352)", color = Good,
                         style = MaterialTheme.typography.bodySmall)
                }
                RowLine("Amount", "${groupSats(d.amount)} sats", accent)
                d.extra.forEachIndexed { i, (addr, sats) ->
                    if (addr.contains(" → ")) {
                        RowLine("To ${i + 2}", addr.substringBefore(" → "), accent)
                        Text("resolves to " + addr.substringAfter(" → "), color = TextSoft, style = MaterialTheme.typography.bodySmall)
                    } else RowLine("To ${i + 2}", shortAddress(addr), accent)
                    RowLine("Amount ${i + 2}", "${groupSats(sats)} sats", accent)
                }
                if (d.extra.isNotEmpty()) RowLine("Total sent", "${groupSats(d.totalSent)} sats", accent)
                if (d.chain == com.kilombino.pyblockwatch.chain.Chain.BLAKE2B)
                    Text("Signed with the unified sighash: valid only on BTC, it can't be replayed on the spamchain.",
                         color = TextFaint, style = MaterialTheme.typography.bodySmall)
                // A spamchain spend is signed the legacy way (the SHA-256 chain knows nothing
                // else), so if its coins existed before the fork the same bytes are also valid on
                // BTC: anyone can rebroadcast them there.
                if (d.chain == com.kilombino.pyblockwatch.chain.Chain.SHA256 &&
                    d.inputs.any { it.height in 1 until com.kilombino.pyblockwatch.chain.Chain.BLAKE2B_FORK_HEIGHT }) {
                    val atRisk = d.replayableOnBtc
                    if (atRisk != null && atRisk.isEmpty()) {
                        Text("Coins from before the fork, already split: they have moved on BTC, so this spend can't touch your BTC.",
                            color = TextFaint, style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("⚠️ " + (atRisk?.let { "${it.size} of these coins are" } ?: "Some of these coins may be") +
                            " from before the fork (block ${com.kilombino.pyblockwatch.chain.Chain.BLAKE2B_FORK_HEIGHT}) and still unmoved on BTC. " +
                            "This spend is then valid on BTC too: anyone can rebroadcast it there, moving the same coins on BTC " +
                            "to the same addresses. Split them first: a send to yourself on BTC, which can't be copied to the " +
                            "spamchain. Once it confirms, come back and send here.",
                            color = Warn, style = MaterialTheme.typography.bodySmall)
                        if (!atRisk.isNullOrEmpty()) androidx.compose.material3.OutlinedButton(
                            onClick = { vm.splitOnBtc(atRisk) }, modifier = Modifier.fillMaxWidth()) {
                            Text("SPLIT THEM ON BTC FIRST", color = Warn)
                        }
                    }
                }
                if (d.leavesPools.isNotEmpty())
                    Text("Some of these coins are seated in ${d.leavesPools.size} coinjoin pool" +
                        (if (d.leavesPools.size == 1) "" else "s") + " still waiting for people: sending gives up that seat.",
                        color = Warn, style = MaterialTheme.typography.bodySmall)
                RowLine("Fee", "${groupSats(d.fee)} sats", accent)
                RowLine("Change", if (d.change > 0) "${groupSats(d.change)} sats" else "—", accent)
                d.changeAddress?.let {
                    Text("back to your ${if (it.startsWith("bc1p")) "Taproot" else "SegWit"} address ${shortAddress(it)}",
                        color = TextFaint, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
                RowLine("Inputs", "${d.inputs.size}", accent)
                val concern = remember(d) { vm.feeConcern(d) }
                var feeOk by remember(d) { mutableStateOf(false) }
                if (concern != null) { Spacer(Modifier.height(6.dp)); FeeGate(concern, feeOk) { feeOk = !feeOk } }
                val canSign = concern == null || feeOk
                Spacer(Modifier.height(10.dp))
                if (!state.isHot) {
                    // Watch-only: the keys are elsewhere. Hand the signer a PSBT.
                    var origin by remember { mutableStateOf(vm.keyOrigin) }
                    OutlinedTextField(value = origin, onValueChange = { origin = it },
                        label = { Text("key origin (optional), e.g. [d34db33f/84'/0'/0']", style = MaterialTheme.typography.bodySmall) },
                        textStyle = MaterialTheme.typography.bodySmall, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Signers need it to find their key. Left empty, the usual path for this address type is used and SeedSigner fills in the fingerprint.",
                        color = TextFaint, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                    Button(onClick = { vm.exportPsbt(origin) }, enabled = canSign,
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
                        shape = PillShape, modifier = Modifier.fillMaxWidth(),
                    ) { Text("EXPORT PSBT", style = MaterialTheme.typography.titleMedium) }
                    TextButton(onClick = { vm.resetSend() }, modifier = Modifier.fillMaxWidth()) {
                        Text("edit", color = TextFaint, style = MaterialTheme.typography.bodySmall)
                    }
                    return@Panel
                }
                Button(
                    onClick = {
                        vm.seedCipherOrToast()?.let { cipher ->
                            Biometric.authenticate(
                                activity, "Confirm payment", "Unlock to sign and send", cipher,
                                onSuccess = { authed -> vm.confirmSend(authed) },
                                onError = { vm.toast(it) }, // stays on review; the user can retry
                            )
                        }
                    },
                    enabled = canSign,
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
                    shape = PillShape, modifier = Modifier.fillMaxWidth(),
                ) { Text("CONFIRM & SIGN", style = MaterialTheme.typography.titleMedium) }
                TextButton(onClick = { vm.resetSend() }, modifier = Modifier.fillMaxWidth()) {
                    Text("edit", color = TextFaint, style = MaterialTheme.typography.bodySmall)
                }
            }

            is SendPhase.AwaitingSignature -> PsbtExchange(vm, phase, accent)

            SendPhase.Preparing, SendPhase.Broadcasting -> {
                val step by vm.sendStep.collectAsState()
                WorkingLine(accent, if (phase is SendPhase.Broadcasting) "signing & broadcasting…" else "choosing coins…",
                    step = if (phase is SendPhase.Preparing) step else null)
            }

            else -> { // Editing or Failed
                if (state.sendPhase is SendPhase.Failed) {
                    Text((state.sendPhase as SendPhase.Failed).message, color = Bad,
                         style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = to, onValueChange = { to = it },
                        label = { Text("recipient address", style = MaterialTheme.typography.bodySmall) },
                        textStyle = MaterialTheme.typography.bodySmall, singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        val pasted = clipboard.getText()?.text?.trim()
                        if (!pasted.isNullOrBlank()) {
                            var v = pasted
                            val sc = v.indexOf(':')
                            if (sc in 1..10 && v.substring(0, sc).lowercase() == "bitcoin") v = v.substring(sc + 1)
                            to = v.substringBefore("?").trim()
                        }
                    }) { Text("PASTE", color = accent, style = MaterialTheme.typography.bodySmall) }
                    TextButton(onClick = {
                        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) showScanner = true else cameraPermission.launch(android.Manifest.permission.CAMERA)
                    }) { Text("📷", color = accent, style = MaterialTheme.typography.titleMedium) }
                }
                ContactName(to.trim(), accent)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("address · sp1… (silent payment) · user@domain",
                         style = MaterialTheme.typography.bodySmall, color = TextFaint, modifier = Modifier.weight(1f))
                    ContactsButton(accent, fits = { k ->
                        k == com.kilombino.pyblockwatch.data.Contacts.Kind.XBT || k == com.kilombino.pyblockwatch.data.Contacts.Kind.HANDLE
                    }) { to = it }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = amount, onValueChange = { amount = it.filter(Char::isDigit); sweep = false },
                        label = { Text("amount (sats)", style = MaterialTheme.typography.bodySmall) },
                        textStyle = MaterialTheme.typography.bodySmall, singleLine = true,
                        modifier = Modifier.weight(2f),
                    )
                    OutlinedTextField(
                        value = feeRate,
                        onValueChange = { feeRate = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("sat/vB", style = MaterialTheme.typography.bodySmall) },
                        textStyle = MaterialTheme.typography.bodySmall, singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                // The same amount in the wallet's currency: either box fills the other.
                FiatAmountField(amount, { amount = it }, Modifier.fillMaxWidth(0.66f),
                    chain = state.selected, market = state.market, fiat = state.fiat)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (extraTo.isEmpty()) "fee 0.1–1000 sat/vB · MAX sends everything minus fee" else "fee 0.1–1000 sat/vB",
                         style = MaterialTheme.typography.bodySmall, color = TextFaint,
                         modifier = Modifier.weight(1f))
                    if (extraTo.isEmpty()) TextButton(onClick = {
                        val sel = if (coinControl) {
                            (state.utxos ?: emptyList()).filter { "${it.txid}:${it.vout}" in selectedOutpoints }
                        } else emptyList()
                        amount = vm.maxSendable(feeRate.toDoubleOrNull() ?: 1.0, sel).toString()
                    }) { Text("MAX", color = accent, style = MaterialTheme.typography.bodyMedium) }
                }
                // Mined rewards still locked count in the balance but not in MAX.
                ImmatureSendNote(vm, state.selected)

                // More recipients, all paid by this one transaction.
                if (multi) {
                    extraTo.indices.forEach { i ->
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("recipient ${i + 2}", style = MaterialTheme.typography.bodySmall, color = TextSoft,
                                 modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                val p = clipboard.getText()?.text?.trim()
                                if (!p.isNullOrBlank()) {
                                    var v = p; val sc = v.indexOf(':')
                                    if (sc in 1..10 && v.substring(0, sc).lowercase() == "bitcoin") v = v.substring(sc + 1)
                                    extraTo[i] = v.substringBefore("?").trim()
                                }
                            }) { Text("PASTE", color = accent, style = MaterialTheme.typography.bodySmall) }
                            ContactsButton(accent, fits = { k ->
                                k == com.kilombino.pyblockwatch.data.Contacts.Kind.XBT || k == com.kilombino.pyblockwatch.data.Contacts.Kind.HANDLE
                            }) { extraTo[i] = it }
                            TextButton(onClick = { extraTo.removeAt(i); extraAmount.removeAt(i) }) {
                                Text("✕", color = Bad, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = extraTo[i], onValueChange = { extraTo[i] = it },
                                label = { Text("address · user@domain", style = MaterialTheme.typography.bodySmall) },
                                textStyle = MaterialTheme.typography.bodySmall, singleLine = true,
                                modifier = Modifier.weight(2f),
                            )
                            OutlinedTextField(
                                value = extraAmount[i], onValueChange = { extraAmount[i] = it.filter(Char::isDigit) },
                                label = { Text("sats", style = MaterialTheme.typography.bodySmall) },
                                textStyle = MaterialTheme.typography.bodySmall, singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        ContactName(extraTo[i].trim(), accent)
                    }
                    TextButton(onClick = { extraTo.add(""); extraAmount.add("") }) {
                        Text("＋ ADD RECIPIENT", color = accent, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                // Coin control: pick exactly which UTXOs to spend, or leave off for auto-select.
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Coin control", color = TextMain, style = MaterialTheme.typography.bodyMedium,
                         modifier = Modifier.weight(1f))
                    Switch(
                        checked = coinControl,
                        onCheckedChange = { coinControl = it; if (it) vm.loadUtxos() },
                        colors = switchColors(accent),
                    )
                }
                if (coinControl) {
                    if (state.utxosLoading) {
                        Text("loading coins…", color = TextFaint, style = MaterialTheme.typography.bodySmall)
                    } else {
                        val utxos = state.utxos ?: emptyList()
                        if (utxos.isEmpty()) {
                            Text("No spendable coins on this chain.", color = TextFaint,
                                 style = MaterialTheme.typography.bodySmall)
                        }
                        val seatedOutpoints = remember(utxos) { vm.seatedInWaitingPools() }
                        val perpetualCoins = remember(utxos) { vm.perpetualOutpoints() }
                        utxos.forEach { u ->
                            val key = "${u.txid}:${u.vout}"
                            val sel = key in selectedOutpoints
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { if (sel) selectedOutpoints.remove(key) else selectedOutpoints.add(key) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(if (sel) "☑" else "☐", color = if (sel) accent else TextFaint,
                                     modifier = Modifier.width(26.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(BalanceUnit.amount(u.value, state.selected),
                                         color = if (sel) accent else TextMain,
                                         style = MaterialTheme.typography.bodyMedium)
                                    CoinLabelLine(key)
                                    Text((vm.coinAddress(u)?.let { shortAddress(it) } ?: "${u.txid.take(8)}…:${u.vout}") +
                                        " · m/…/${u.chainIndex}/${u.index}" +
                                        (if (u.height <= 0) " · 0 conf" else ""),
                                         color = TextFaint, style = MaterialTheme.typography.bodySmall)
                                    // Mixed by a coinjoin, or seated in a pool still waiting: both spendable, said so.
                                    val mixed = state.selected == com.kilombino.pyblockwatch.chain.Chain.BLAKE2B && vm.isMixedCoin(u)
                                    val inPool = key in seatedOutpoints
                                    if (mixed || inPool) Text(listOfNotNull(if (mixed) "🌀 mixed" else null,
                                            if (inPool) "in a pool waiting for people: sending it leaves that pool" else null).joinToString(" · "),
                                        color = if (inPool) Warn else Good, style = MaterialTheme.typography.bodySmall)
                                    if (key in perpetualCoins) Text("♻ perpetual coinjoin: sending it stops it",
                                        color = Warn, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        // Coins a signed Kilojoin round still holds: never picked on their own, but there to take back.
                        HeldCoinsList(state.heldUtxos, state.selected) { askHeld = it }
                        if (selectedOutpoints.isNotEmpty()) {
                            val selSum = utxos.filter { "${it.txid}:${it.vout}" in selectedOutpoints }.sumOf { it.value }
                            Text("selected: ${BalanceUnit.amount(selSum, state.selected)}", color = accent,
                                 style = MaterialTheme.typography.bodySmall)
                            // Two outputs of one coinjoin round spent together: the spend shows they were one person's.
                            val sameRound = state.selected == com.kilombino.pyblockwatch.chain.Chain.BLAKE2B &&
                                utxos.filter { "${it.txid}:${it.vout}" in selectedOutpoints && vm.isMixedCoin(it) }
                                    .groupBy { it.txid }.values.any { it.size > 1 }
                            if (sameRound) Text("Two or more of these coins came out of the same coinjoin round: spending them together links them, " +
                                "and shows they were one person's.", color = Warn, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                // Paying through a new coinjoin pool (BTC hot wallet), recipients of one address type: equal
                // amounts make a pool of equal outputs (v4); different ones, or by choice, a payment pool (v5).
                // Said only once every recipient row is filled in: a row being typed is not a reason.
                if (multi && state.isHot && vm.coinjoinSupported() && to.isNotBlank() && (amount.toLongOrNull() ?: 0L) > 0 &&
                    extraTo.indices.all { extraTo[it].isNotBlank() && (extraAmount[it].toLongOrNull() ?: 0L) > 0 }) {
                    val recipients = listOf(to.trim() to (amount.toLongOrNull() ?: 0L)) +
                        extraTo.indices.map { extraTo[it].trim() to (extraAmount[it].toLongOrNull() ?: 0L) }
                    val check = remember(recipients) { com.kilombino.pyblockwatch.coinjoin.CoinjoinPayment.check(recipients, vm.taprootPools()) }
                    fun payThroughPool(v5: Boolean) {
                        val sel = if (coinControl) (state.utxos ?: emptyList()).filter { "${it.txid}:${it.vout}" in selectedOutpoints } else emptyList()
                        com.kilombino.pyblockwatch.coinjoin.CoinjoinPayment.pending.value = com.kilombino.pyblockwatch.coinjoin.CoinjoinPayment.Request(
                            if (v5) check.amounts.sum() else check.amount, check.type!!, check.scripts, recipients.map { it.first }, sel,
                            feeRate.toDoubleOrNull() ?: 1.0, if (v5) check.amounts else null,
                            com.kilombino.pyblockwatch.coinjoin.CoinjoinPayment.Draft(to, amount, feeRate, coinControl,
                                selectedOutpoints.toList(), extraTo.toList(), extraAmount.toList()))
                        vm.resetSend(); onClose()
                        com.kilombino.pyblockwatch.data.OpenTab.flow.value = com.kilombino.pyblockwatch.data.OpenTab.COINJOIN
                    }
                    Spacer(Modifier.height(8.dp))
                    if (check.any) {
                        androidx.compose.material3.OutlinedButton(onClick = { payThroughPool(!check.ok) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (check.ok) "🌀 PAY THROUGH A NEW COINJOIN POOL" else "🌀 PAY THROUGH A NEW PAYMENT POOL",
                                color = accent, style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(if (check.ok) "The payment goes out only when the pool closes, which can take hours. If it doesn't fill, " +
                            "nothing is paid and you can send normally."
                            else "Different amounts: the others in the pool each put in the same total and get it back in equal outputs. " +
                                "Your payments still show on the chain as odd amounts, and as one person's; which coins paid them stays " +
                                "hidden among the members (best when everyone uses perfect coins), and the others mix among themselves. " +
                                "It goes out only when the pool closes; if it doesn't fill, nothing is paid.",
                            color = TextFaint, style = MaterialTheme.typography.bodySmall)
                        // Equal amounts can still go as a payment pool, if the user prefers it.
                        if (check.ok && check.paymentOk) TextButton(onClick = { payThroughPool(true) },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                            Text("or as a payment pool (the others get the total back in equal outputs)", color = accent,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    } else Text("Pay through a coinjoin: not available. " + check.reason,
                        color = TextFaint, style = MaterialTheme.typography.bodySmall)
                }

                // JoinBlaket (JoinMarket on BTC): the market as start10's orderbook watcher sees it, so the user
                // knows before sending how many makers there are, what amounts they take and what it would cost;
                // then PAY THROUGH JOINBLAKET runs the CoinJoin as a JoinMarket taker (JoinBlaketPay).
                if (multi && state.isHot) {
                    var jbMarket by remember { mutableStateOf<com.kilombino.pyblockwatch.coinjoin.JoinBlaketMarket.Market?>(null) }
                    var jbFailed by remember { mutableStateOf(false) }
                    var jbError by remember { mutableStateOf<String?>(null) }
                    // The amount JoinBlaket's MAX filled in and the makers it was computed for: paying that
                    // amount asks for no more makers than that, so the round reserves what MAX left room for.
                    var jbMax by remember { mutableStateOf<Pair<String, Int>?>(null) }
                    var jbMaxBusy by remember { mutableStateOf(false) }
                    val jbScope = androidx.compose.runtime.rememberCoroutineScope()
                    // Read again every 30 s while the screen is open (the summary itself refreshes every 30 s):
                    // makers come and go, and one read at opening could keep showing a market that changed.
                    LaunchedEffect(Unit) {
                        while (true) {
                            runCatching {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    com.kilombino.pyblockwatch.coinjoin.JoinBlaketMarket.fetch()
                                }
                            }.onSuccess { jbMarket = it; jbFailed = false }.onFailure { if (jbMarket == null) jbFailed = true }
                            kotlinx.coroutines.delay(30_000)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("🔀 JoinBlaket", color = accent, style = MaterialTheme.typography.bodyMedium)
                    val m = jbMarket
                    // Some maker with a bond takes this amount (one recipient only).
                    val jbTakes = m != null && extraTo.isEmpty() && (amount.toLongOrNull() ?: 0L).let { a ->
                        a > 0 && com.kilombino.pyblockwatch.coinjoin.JoinBlaketMarket.estimate(m, a, 1.0) != null }
                    val small = MaterialTheme.typography.bodySmall
                    when {
                        m == null && !jbFailed -> Text("Reading the JoinBlaket market…", color = TextFaint, style = small)
                        m == null -> Text("The JoinBlaket market can't be read right now.", color = TextFaint, style = small)
                        m.makers == 0 || m.minAmount == null || m.maxAmount == null ->
                            Text("No makers with a fidelity bond right now.", color = TextFaint, style = small)
                        else -> {
                            Text("${m.makers} maker${if (m.makers == 1) "" else "s"} with a fidelity bond · " +
                                "minimum ${groupSats(m.minAmount)} sats · maximum ${groupSats(m.maxAmount)} sats",
                                color = TextFaint, style = small)
                            val amt = amount.toLongOrNull() ?: 0L
                            if (amt > 0 && extraTo.isEmpty()) {
                                val e = com.kilombino.pyblockwatch.coinjoin.JoinBlaketMarket.estimate(m, amt, feeRate.toDoubleOrNull() ?: 1.0)
                                if (e == null) Text("No maker takes ${groupSats(amt)} sats: it has to be between the minimum and the maximum.",
                                    color = Warn, style = small)
                                else Text("For ${groupSats(amt)} sats with ${e.makers} maker${if (e.makers == 1) "" else "s"}: " +
                                    "${groupSats(e.makerFees)} to the makers + about ${groupSats(e.miningFee)} mining fee " +
                                    "= about ${groupSats(e.total)} sats", color = TextFaint, style = small)
                            }
                            if (m.makers == 1) Text("With a single maker, that maker can link your coin to your payment.",
                                color = Warn, style = small)
                            // MAX for a CoinJoin: what's left after the makers' fees and the bigger mining fee
                            // the round reserves (SEND's MAX only takes off a plain transaction's fee).
                            if (extraTo.isEmpty() && state.isHot) Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("MAX here sends all of these coins, with no change: the exact amount is set during the round, once the makers' fees are known (at least what it shows).",
                                    color = TextFaint, style = small, modifier = Modifier.weight(1f))
                                // It reads the coins from the server first, which can take a moment: say so meanwhile.
                                TextButton(enabled = !jbMaxBusy, onClick = {
                                    val ticked = if (coinControl) (state.utxos ?: emptyList()).filter { "${it.txid}:${it.vout}" in selectedOutpoints } else emptyList()
                                    val makers = m.makers.coerceIn(1, com.kilombino.pyblockwatch.coinjoin.JoinBlaketPay.DEFAULT_MAKERS)
                                    val rate = feeRate.toDoubleOrNull() ?: 1.0
                                    jbMaxBusy = true
                                    jbScope.launch {
                                        try {
                                            val max = runCatching { vm.joinBlaketMax(ticked, rate, makers, to.trim()) }.getOrDefault(0L)
                                            if (max > 0) { amount = max.toString(); jbMax = amount to makers; jbError = null }
                                            else jbError = "Your coins don't cover a CoinJoin's fees."
                                        } finally { jbMaxBusy = false }
                                    }
                                }) { Text(if (jbMaxBusy) "calculating…" else "MAX", color = if (jbMaxBusy) TextFaint else accent,
                                        style = MaterialTheme.typography.bodyMedium) }
                            }
                        }
                    }
                    // One recipient, any plain address (a script or Taproot one stands out among the CoinJoin's
                    // single-key bc1q outputs: warned before paying), an amount the makers take, and no other
                    // JoinBlaket payment going.
                    val jbTo = to.trim()
                    val jbAmount = amount.toLongOrNull() ?: 0L
                    val jbKind = remember(jbTo) { com.kilombino.pyblockwatch.joinblaket.JbDestination.of(jbTo) }
                    val jbRecipientOk = jbKind != null
                    val jbStandsOut = jbKind?.standsOut == true
                    var jbAskStandsOut by remember { mutableStateOf(false) }
                    val jbBusy by com.kilombino.pyblockwatch.coinjoin.JoinBlaketPay.state.collectAsState()
                    val jbRunning = jbBusy?.finished == false
                    val jbReady = m != null && jbTakes && extraTo.isEmpty() && jbAmount > 0 && jbRecipientOk &&
                        vm.coinjoinSupported() && !jbRunning && (!coinControl || selectedOutpoints.isNotEmpty())
                    val startJb: () -> Unit = {
                        jbError = null
                        val ticked = if (coinControl) (state.utxos ?: emptyList()).filter { "${it.txid}:${it.vout}" in selectedOutpoints } else emptyList()
                        val rate = feeRate.toDoubleOrNull() ?: 1.0
                        jbScope.launch {
                            val coins = runCatching { vm.joinBlaketCoins(ticked) }.getOrDefault(emptyList())
                            // Before unlocking anything: makers only take a PoDLE from a coin with 5 confirmations
                            // and at least 20% of the amount. Say so here, and when one will be ready, instead of
                            // failing inside the round.
                            val need = jbAmount * 20 / 100
                            val pool = if (coinControl) ticked else (state.utxos ?: emptyList())
                            val pendingBig = pool.filter { it.height <= 0 && it.value >= need }
                            if (coins.isEmpty()) {
                                jbError = if (pendingBig.isNotEmpty())
                                    com.kilombino.pyblockwatch.joinblaket.TakerText.fill(JB_WAIT_UNCONFIRMED, 5, 50)
                                else "No confirmed bc1q coins to pay from."
                                return@launch
                            }
                            val tip = m?.height
                            if (tip != null) {
                                fun confs(c: com.kilombino.pyblockwatch.data.Scanner.SpendableUtxo) = if (c.height > 0) tip - c.height + 1 else 0
                                if (coins.none { confs(it) >= 5 && it.value >= need }) {
                                    val big = coins.filter { it.value >= need }
                                    jbError = if (big.isEmpty() && pendingBig.isEmpty())
                                        com.kilombino.pyblockwatch.joinblaket.TakerText.fill(JB_NO_BIG_COIN, groupSats(need))
                                    else {
                                        val wait = (big.map { 5 - confs(it) } + if (pendingBig.isNotEmpty()) listOf(5) else emptyList())
                                            .min().coerceAtLeast(1)
                                        com.kilombino.pyblockwatch.joinblaket.TakerText.fill(JB_WAIT_CONFIRMATIONS, wait, wait * 10)
                                    }
                                    return@launch
                                }
                            }
                            val cipher = vm.seedCipherOrToast() ?: return@launch
                            Biometric.authenticate(activity, com.kilombino.pyblockwatch.ui.i18n.I18n.tr("Pay through JoinBlaket"),
                                com.kilombino.pyblockwatch.ui.i18n.I18n.tr("Unlock to let the CoinJoin use your coins"), cipher,
                                onSuccess = { authed ->
                                    jbScope.launch {
                                        runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                            // The amount MAX filled in, untouched: a sweep of these coins, no change.
                                            val sweep = jbMax?.first == jbAmount.toString()
                                            vm.joinBlaketRequest(authed, coins, jbTo, jbAmount, rate,
                                                jbMax?.takeIf { it.first == jbAmount.toString() }?.second
                                                    ?: com.kilombino.pyblockwatch.coinjoin.JoinBlaketPay.DEFAULT_MAKERS, sweep)
                                        } }.onSuccess { req ->
                                            if (com.kilombino.pyblockwatch.coinjoin.JoinBlaketPay.start(context, req)) { vm.resetSend(); onClose() }
                                            else jbError = "Another JoinBlaket payment is going: wait for it to end."
                                        }.onFailure { jbError = it.message ?: "could not unlock" }
                                    }
                                },
                                onError = { jbError = it })
                        }
                    }
                    if (jbAskStandsOut) KwAlertDialog(
                        onDismissRequest = { jbAskStandsOut = false },
                        title = { Text("Less privacy with this address") },
                        text = { Text(JB_STANDS_OUT) },
                        confirmButton = { TextButton(onClick = { jbAskStandsOut = false; startJb() }) { Text("PAY ANYWAY", color = Warn) } },
                        dismissButton = { TextButton(onClick = { jbAskStandsOut = false }) { Text("CANCEL", color = TextSoft) } },
                        containerColor = PanelBg, titleContentColor = TextMain, textContentColor = TextSoft,
                    )
                    androidx.compose.material3.OutlinedButton(onClick = { if (jbStandsOut) jbAskStandsOut = true else startJb() },
                        enabled = jbReady, modifier = Modifier.fillMaxWidth()) {
                        Text("🔀 PAY THROUGH JOINBLAKET", color = if (jbReady) accent else TextFaint, style = MaterialTheme.typography.bodyMedium)
                    }
                    val jbWhy = when {
                        m == null || !jbTakes || jbAmount <= 0 -> null
                        extraTo.isNotEmpty() -> "One recipient only: JoinBlaket pays one address per CoinJoin."
                        !jbRecipientOk -> "JoinBlaket pays a plain address (bc1q, bc1p, 1… or 3…), not a silent payment (sp1…) or a user@domain name."
                        !vm.coinjoinSupported() -> "JoinBlaket needs a spending wallet with native SegWit (bc1q) addresses."
                        jbRunning -> "Another JoinBlaket payment is going: wait for it to end."
                        else -> "You confirm the makers' fees and the mining fee before anything is signed. It takes a few minutes, over Tor."
                    }
                    jbWhy?.let { Text(it, color = TextFaint, style = small) }
                    if (jbStandsOut && m != null && jbTakes && jbAmount > 0) Text(JB_STANDS_OUT, color = Warn, style = small)
                    jbError?.let { Text(it, color = Bad, style = small) }
                }

                // Coin control: every ticked coin must be in the list now. A ticked coin missing (the list
                // reloading, or the coin spent meanwhile) used to leave an empty selection, which the send
                // took as "pick coins for me" and spent others instead (RELEASE MY COIN included).
                val ticked = if (coinControl) (state.utxos ?: emptyList()).filter { "${it.txid}:${it.vout}" in selectedOutpoints } else emptyList()
                val tickedMissing = coinControl && ticked.size != selectedOutpoints.size
                if (tickedMissing && selectedOutpoints.isNotEmpty())
                    Text("A coin you ticked is not in the list (still loading, or spent): wait a moment, or untick it.", color = Warn, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        if (tickedMissing) return@Button
                        val sel = ticked
                        vm.prepareSend(
                            to.trim(),
                            amount.toLongOrNull() ?: 0L,
                            feeRate.toDoubleOrNull() ?: 1.0,
                            sel,
                            if (multi) extraTo.indices.map { extraTo[it].trim() to (extraAmount[it].toLongOrNull() ?: 0L) } else emptyList(),
                        )
                    },
                    enabled = to.isNotBlank() && (amount.toLongOrNull() ?: 0L) > 0 &&
                        (!multi || extraTo.indices.all { extraTo[it].isNotBlank() && (extraAmount[it].toLongOrNull() ?: 0L) > 0 }) &&
                        (!coinControl || (selectedOutpoints.isNotEmpty() && !tickedMissing)),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
                    shape = PillShape, modifier = Modifier.fillMaxWidth(),
                ) { Text("REVIEW", style = MaterialTheme.typography.titleMedium) }
            }
        }
    }
}

@Composable
private fun RowLine(label: String, value: String, accent: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, color = TextFaint, style = MaterialTheme.typography.bodySmall,
             modifier = Modifier.weight(1f))
        Text(value, color = accent, style = MaterialTheme.typography.bodyMedium,
             fontWeight = FontWeight.Bold)
    }
}

// ------------------------------------------------------------------- high fee

/**
 * A fee that looks like a slip (see WalletViewModel.feeConcern) needs a second, explicit yes:
 * the confirm button stays off until this box is ticked.
 */
@Composable
fun FeeGate(concern: String, checked: Boolean, onToggle: () -> Unit) {
    Text("⚠ $concern Check it before signing: a fee can't be taken back.", color = Bad,
         style = MaterialTheme.typography.bodySmall)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onToggle() }.padding(vertical = 4.dp)) {
        Text(if (checked) "☑" else "☐", color = Bad, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(8.dp))
        Text("Yes, I want to pay this fee", color = TextMain, style = MaterialTheme.typography.bodySmall)
    }
}

// ------------------------------------------------------------------- PSBT (watch-only)

/** Give the PSBT to the signer (QR, copy, file) and take the signed one back (paste, QR, file). */
@Composable
private fun PsbtExchange(vm: WalletViewModel, phase: SendPhase.AwaitingSignature, accent: Color) {
    val ctx = LocalContext.current
    val state by vm.state.collectAsState()
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var scanning by remember { mutableStateOf(false) }
    val b64 = phase.base64
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(phase.psbt) } }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
            .onSuccess { vm.clearPsbtError(); vm.importSignedPsbtFile(it) }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) scanning = true }
    // The signed PSBT back: SeedSigner's animated QR, or a single QR of base64 or hex.
    if (scanning) SignedPsbtScanner(
        onPsbt = { scanning = false; vm.clearPsbtError(); vm.importSignedPsbtFile(it) },
        onText = { scanning = false; vm.clearPsbtError(); vm.importSignedPsbt(it) },
        onError = { scanning = false; vm.clearPsbtError(); vm.toast(it) },
        onDismiss = { scanning = false })

    phase.signed?.let { signed ->
        // Signed and checked: nothing is sent until the user says so.
        Text("3. Signed and checked", color = accent, style = MaterialTheme.typography.titleSmall)
        Text("Every signature is valid. Broadcast it from here, or copy the raw transaction to broadcast it from your own node.",
            color = TextSoft, style = MaterialTheme.typography.bodySmall)
        Text("txid ${signed.txid}", color = TextFaint, style = MaterialTheme.typography.bodySmall)
        state.psbtError?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { vm.clearPsbtError(); vm.broadcastSignedPsbt() },
            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
            shape = PillShape, modifier = Modifier.fillMaxWidth(),
        ) { Text("BROADCAST", style = MaterialTheme.typography.titleMedium) }
        TextButton(onClick = {
            clipboard.setText(androidx.compose.ui.text.AnnotatedString(signed.rawHex))
            vm.toast("Raw transaction copied")
        }, modifier = Modifier.fillMaxWidth()) { Text("COPY RAW", color = accent) }
        TextButton(onClick = { vm.clearPsbtError(); vm.resetSend() }, modifier = Modifier.fillMaxWidth()) {
            Text("cancel", color = TextFaint, style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    Text("1. Sign it elsewhere", color = accent, style = MaterialTheme.typography.titleSmall)
    // What the signer picked below does: the unified signature, or COLDCARD's ordinary one (accepted only for its own PSBT).
    var coldcardQr by remember { mutableStateOf(false) }
    Text(psbtSignHint(coldcardQr), color = TextSoft, style = MaterialTheme.typography.bodySmall)
    Spacer(Modifier.height(8.dp))
    // As SeedSigner reads it (ur:crypto-psbt, animated): one huge still QR was too dense for its camera.
    AnimatedPsbtQr(phase.psbt, 300, paused = scanning, accent = accent,
        coldcard = phase.legacy, onColdcard = { vm.prepareLegacyPsbt(vm.keyOrigin) }, onFormat = { coldcardQr = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(b64)) }) { Text("COPY", color = accent) }
        TextButton(onClick = { save.launch("kilowallet-${phase.draft.amount}.psbt") }) { Text("SAVE FILE", color = accent) }
    }
    Spacer(Modifier.height(10.dp))
    Text("2. Bring the signed PSBT back", color = accent, style = MaterialTheme.typography.titleSmall)
    Text("Only this same transaction is accepted, and every signature is checked here. Nothing is sent until you choose.",
        color = TextSoft, style = MaterialTheme.typography.bodySmall)
    state.psbtError?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { clipboard.getText()?.text?.let { vm.clearPsbtError(); vm.importSignedPsbt(it) } }) { Text("PASTE", color = accent) }
        TextButton(onClick = {
            if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) scanning = true
            else camera.launch(android.Manifest.permission.CAMERA)
        }) { Text("SCAN QR", color = accent) }
        TextButton(onClick = { open.launch(arrayOf("*/*")) }) { Text("OPEN FILE", color = accent) }
    }
    TextButton(onClick = { vm.clearPsbtError(); vm.resetSend() }, modifier = Modifier.fillMaxWidth()) {
        Text("cancel", color = TextFaint, style = MaterialTheme.typography.bodySmall)
    }
}

// ------------------------------------------------------------------- receive + QR

/** A QR of [text], rendered from ZXing (already in the app for scanning) — no new dependency. */
@androidx.compose.runtime.Composable
fun QrImage(text: String, sizeDp: Int) {
    val bmp = androidx.compose.runtime.remember(text) {
        val size = 512
        val matrix = com.google.zxing.qrcode.QRCodeWriter()
            .encode(text, com.google.zxing.BarcodeFormat.QR_CODE, size, size)
        // All the pixels in one call: one setPixel each (262 144 calls into the bitmap) took the
        // main thread tens of milliseconds per QR, every frame of an animated one.
        val px = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) {
            px[y * size + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            .apply { setPixels(px, 0, size, 0, 0, size, size) }
    }
    androidx.compose.foundation.Image(
        bitmap = bmp.asImageBitmap(),
        contentDescription = "Address QR",
        modifier = Modifier.size(sizeDp.dp),
    )
}

/**
 * Show a fresh, unused receive address and the exact derivation it came from. Works for any
 * wallet (watch-only or hot) — the address is derived publicly from the xpub. "Next" walks
 * forward so a user who wants a new address per payment can get one.
 */
@androidx.compose.runtime.Composable
fun ReceiveSheet(vm: WalletViewModel, accent: Color, onPick: ((address: String, path: String) -> Unit)? = null, onClose: () -> Unit) {
    val copier = rememberCopier()
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    // The wallet the addresses come from: switching HOT/WATCH (or the receive account) with the
    // sheet open, or its look finding newly used addresses, works the address out again instead of
    // leaving the other wallet's on screen.
    val st by vm.state.collectAsState()
    val walletKey = listOf(st.xpub, st.taprootXpub, st.isHot, st.receiveTaproot,
        st.chains.values.sumOf { c -> c.rows.count { it.chainIndex == 0 && it.isUsed } })
    // Every unused address, the ones skipped below the last used one included: ◀ ▶ move among them.
    val unused = remember(walletKey) { vm.unusedReceiveIndexes() }
    var index by remember(walletKey) { mutableStateOf(vm.nextReceiveIndex()) }
    val pair = remember(walletKey, index) { vm.receiveAddress(index) }
    var sweeping by remember { mutableStateOf(false) }
    // An optional amount to ask for: the QR and COPY then carry a BIP-21 request (bitcoin:…?amount=…).
    var askSats by remember { mutableStateOf("") }
    if (sweeping) {
        SweepSheet(vm, accent) { sweeping = false; vm.resetSweep() }
        return
    }

    Panel(accent = accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("receive", accent)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClose) {
                Text("✕", color = TextSoft, style = MaterialTheme.typography.titleLarge)
            }
        }
        Spacer(Modifier.height(8.dp))
        if (pair == null) {
            Text("No wallet.", color = Bad, style = MaterialTheme.typography.bodySmall)
        } else {
            val (address, path) = pair
            val asked = askSats.toLongOrNull()?.takeIf { it > 0 }
            // BIP-21: the amount in BTC, as wallets read it.
            val request = asked?.let { "bitcoin:$address?amount=" + java.math.BigDecimal(it).movePointLeft(8).stripTrailingZeros().toPlainString() } ?: address
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // A tap on the QR or the address copies it, and says so.
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp))
                        .background(Color.White).clickable { copier.copy(request) }.padding(10.dp),
                ) { QrImage(request, 200) }
                Spacer(Modifier.height(10.dp))
                Text(address, style = MaterialTheme.typography.bodyMedium,
                     fontFamily = FontFamily.Monospace, color = TextMain, modifier = Modifier.clickable { copier.copy(address) })
                Spacer(Modifier.height(4.dp))
                val pos = unused.indexOf(index)
                Text("unused · $path" + (if (pos >= 0) " · ${pos + 1} of ${unused.size}" else ""),
                    style = MaterialTheme.typography.bodySmall, color = TextFaint)
            }
            // Which chain this address takes (Kilombino TG 19397): coins from the other chain stay on that chain.
            if (st.selected == com.kilombino.pyblockwatch.chain.Chain.BLAKE2B) { Spacer(Modifier.height(8.dp)); WarnBox(RECEIVE_ONLY_BTC) }
            Spacer(Modifier.height(8.dp))
            // How much to ask for, in sats or in the chosen currency (optional).
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = askSats, onValueChange = { askSats = it.filter(Char::isDigit) },
                    label = { Text("amount to ask (sats, optional)", style = MaterialTheme.typography.bodySmall) },
                    textStyle = MaterialTheme.typography.bodySmall, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                FiatAmountField(askSats, { askSats = it }, Modifier.weight(1f),
                    chain = st.selected, market = st.market, fiat = st.fiat)
            }
            // Asked by Roblosats (ROBLO tab): this address goes to the order, after accepting it.
            if (onPick != null) {
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { onPick(address, path) },
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
                    shape = PillShape, modifier = Modifier.fillMaxWidth(),
                ) { Text("USE THIS ADDRESS FOR ROBLOSATS", style = MaterialTheme.typography.titleMedium) }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { copier.copy(request) },
                    colors = ButtonDefaults.buttonColors(containerColor = if (copier.copied) Good else accent, contentColor = Ink),
                    shape = PillShape, modifier = Modifier.weight(1f),
                ) { Text(if (copier.copied) "COPIED ✓" else "COPY", style = MaterialTheme.typography.titleMedium) }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val prev = unused.lastOrNull { it < index }
                val next = unused.firstOrNull { it > index } ?: (index + 1)
                Button(
                    onClick = { prev?.let { index = it } }, enabled = prev != null,
                    colors = ButtonDefaults.buttonColors(containerColor = PanelSoft, contentColor = accent),
                    shape = PillShape, modifier = Modifier.weight(1f),
                ) { Text("◀ PREVIOUS", style = MaterialTheme.typography.titleMedium) }
                Button(
                    onClick = { index = next },
                    colors = ButtonDefaults.buttonColors(containerColor = PanelSoft, contentColor = accent),
                    shape = PillShape, modifier = Modifier.weight(1f),
                ) { Text("NEXT ▶", style = MaterialTheme.typography.titleMedium) }
            }
            if (index != vm.nextReceiveIndex()) {
                TextButton(onClick = { index = vm.nextReceiveIndex() }, modifier = Modifier.fillMaxWidth()) {
                    Text("back to the next unused", color = TextFaint, style = MaterialTheme.typography.bodySmall)
                }
            }
            TextButton(onClick = { sweeping = true }, modifier = Modifier.fillMaxWidth()) {
                Text("🔑  sweep a private key into this wallet", color = accent,
                     style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

// ------------------------------------------------------------------- sweep a private key

/**
 * Sweep a private key (WIF: a paper wallet, an exported key) into this wallet: find its coins
 * on the current chain, show what arrives and the fee, then move them all in one transaction
 * to this wallet's next receive address. The key is used for this transaction only and is
 * not stored.
 */
@Composable
fun SweepSheet(vm: WalletViewModel, accent: Color, onClose: () -> Unit) {
    SecureWhileShown() // a private key (WIF) is typed or pasted here
    val state by vm.state.collectAsState()
    val phase by vm.sweep.collectAsState()
    var wif by remember { mutableStateOf("") }
    var feeRate by remember { mutableStateOf("2") }
    var showKey by remember { mutableStateOf(false) }
    var showScanner by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val context = LocalContext.current
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) showScanner = true }
    if (showScanner) {
        QrScannerDialog(
            onResult = { raw -> wif = raw.trim(); showScanner = false; vm.resetSweep() },
            onDismiss = { showScanner = false },
        )
    }

    Panel(accent = accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("sweep a private key", accent)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClose) {
                Text("✕", color = TextSoft, style = MaterialTheme.typography.titleLarge)
            }
        }
        Spacer(Modifier.height(6.dp))
        when (val p = phase) {
            is SweepPhase.Sent -> {
                // Swept: the key has no use here any more, the field forgets it.
                LaunchedEffect(p.txid) { wif = "" }
                Text("Swept ✓", color = Good, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                SelectionContainer { Text(p.txid, color = TextSoft,
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                Spacer(Modifier.height(6.dp))
                Explain("The coins arrive in this wallet when the transaction confirms. The old key " +
                    "is empty now: do not use it again.")
                Spacer(Modifier.height(8.dp))
                Button(onClick = onClose,
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
                    shape = PillShape, modifier = Modifier.fillMaxWidth(),
                ) { Text("DONE", style = MaterialTheme.typography.titleMedium) }
            }
            is SweepPhase.Review -> {
                val d = p.draft
                Text("Found on the ${d.chain.display} chain:", color = TextSoft, style = MaterialTheme.typography.bodySmall)
                d.coins.forEach { c ->
                    RowLine("${c.type.label} · ${shortAddress(c.address)}" +
                        (if (c.height <= 0) " · 0 conf" else ""), "${groupSats(c.value)} sats", accent)
                }
                Spacer(Modifier.height(6.dp))
                RowLine("Total", "${groupSats(d.total)} sats", accent)
                RowLine("Network fee", "${groupSats(d.fee)} sats", accent)
                RowLine("You receive", "${groupSats(d.received)} sats", Good)
                RowLine("To", shortAddress(d.toAddress), accent)
                if ((d.otherChainSats ?: 0) > 0) Text(
                    "This key also has ${groupSats(d.otherChainSats!!)} sats on Spamcoin: switch chain " +
                        "and sweep again to move those.", color = Warn, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                Button(onClick = { vm.confirmSweep(wif) },
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
                    shape = PillShape, modifier = Modifier.fillMaxWidth(),
                ) { Text("SWEEP INTO THIS WALLET", style = MaterialTheme.typography.titleMedium) }
                TextButton(onClick = { vm.resetSweep() }, modifier = Modifier.fillMaxWidth()) {
                    Text("edit", color = TextFaint, style = MaterialTheme.typography.bodySmall)
                }
            }
            SweepPhase.Scanning, SweepPhase.Broadcasting -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PulseDot(accent); Spacer(Modifier.width(10.dp))
                    Text(if (p is SweepPhase.Broadcasting) "signing & broadcasting…" else "looking for the key's coins…",
                         color = accent, style = MaterialTheme.typography.bodyMedium)
                }
            }
            else -> { // Idle or Failed
                Explain("Paste or scan a private key (WIF: starts with 5, K or L), from a paper wallet " +
                    "or another wallet's export. Its coins on the ${state.selected.display} chain move to " +
                    "this wallet in one transaction, after you see the fee. The key is not stored.")
                Spacer(Modifier.height(8.dp))
                if (p is SweepPhase.Failed) {
                    Text(p.message, color = Bad, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = wif, onValueChange = { wif = it.trim(); vm.resetSweep() },
                        label = { Text("private key (WIF)", style = MaterialTheme.typography.bodySmall) },
                        textStyle = MaterialTheme.typography.bodySmall, singleLine = true,
                        visualTransformation = if (showKey) androidx.compose.ui.text.input.VisualTransformation.None
                            else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        clipboard.getText()?.text?.trim()?.let { if (it.isNotBlank()) { wif = it; vm.resetSweep() } }
                        // A private key must not linger on the clipboard, where other apps can read it.
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(""))
                    }) { Text("PASTE", color = accent, style = MaterialTheme.typography.bodySmall) }
                    TextButton(onClick = {
                        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) showScanner = true else cameraPermission.launch(android.Manifest.permission.CAMERA)
                    }) { Text("📷", color = accent, style = MaterialTheme.typography.titleMedium) }
                }
                if (wif.isNotEmpty()) TextButton(onClick = { showKey = !showKey }) {
                    Text(if (showKey) "hide key" else "show key", color = TextFaint, style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(
                    value = feeRate, onValueChange = { feeRate = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("fee, sat/vB", style = MaterialTheme.typography.bodySmall) },
                    textStyle = MaterialTheme.typography.bodySmall, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = { vm.prepareSweep(wif, feeRate.toDoubleOrNull() ?: 2.0) },
                    enabled = wif.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
                    shape = PillShape, modifier = Modifier.fillMaxWidth(),
                ) { Text("FIND COINS", style = MaterialTheme.typography.titleMedium) }
            }
        }
    }
}

/** The scroll of the screen a sheet is in (advanced and simple mode), to bring a sheet's top into view. */
val LocalScreenScroll = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.foundation.ScrollState?> { null }

/** JoinBlaket's PoDLE needs a coin with 5 confirmations and 20% of the amount: said before unlocking. */
private const val JB_WAIT_CONFIRMATIONS =
    "None of these coins has 5 confirmations yet: makers only accept one that has. The first will in about {0} blocks (~{1} min)."
private const val JB_WAIT_UNCONFIRMED =
    "Your coin is still unconfirmed: it needs {0} confirmations before it can open a CoinJoin (~{1} min)."
private const val JB_NO_BIG_COIN =
    "None of these coins can open this CoinJoin: one needs at least {0} sats (20% of the amount)."

/** JoinBlaket to a script or Taproot address: allowed, but its output stands out among the CoinJoin's bc1q ones. */
internal const val JB_STANDS_OUT =
    "This is a script or Taproot address, not a single-key bc1q. The CoinJoin outputs are all single-key bc1q, so this payment output will stand out: much less privacy than a normal JoinBlaket payment."

/**
 * Step 1 of signing elsewhere, for the QR picked: the unified signature (0x21), the only one a
 * SeedSigner-style PSBT accepts, or a COLDCARD's ordinary one, accepted for its own PSBT once
 * none of the coins was found on the spamchain. (Reported by Russo, iOS publisher, for iOS's copy.)
 */
internal fun psbtSignHint(coldcard: Boolean): String = if (coldcard)
    "Take this PSBT to your COLDCARD: scan the BBQr code once Kilowallet has checked the coins. A COLDCARD signs the ordinary way, " +
        "which is valid on the spamchain too, so Kilowallet first checks that none of these coins exists there: then that signature can't be replayed."
else "Take this PSBT to your signer: SeedSigner (BLAKE2b, scan the animated QR) or Bitcoin Knots (walletprocesspsbt). It must sign with the " +
    "BLAKE2b unified sighash (0x21): an old-style signature would also be valid on the spamchain, so it is refused."
