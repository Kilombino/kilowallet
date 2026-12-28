package com.kilombino.kilowallet.desktop

import com.kilombino.kilowallet.desktop.i18n.I18n
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.kilombino.pyblockwatch.ui.i18n.I18n as AppI18n

/** The update dialog as the desktop shows it: its own sentences, translated paragraph by paragraph. */
class DesktopI18nTest {
    private val update = "Update now: it downloads here, is checked against the published hash and this app's certificate, " +
        "and installs over this one keeping everything."
    private val unsigned = "\n\nThis release can't be installed from here (no APK, or no published hash to check it against): open its page instead."

    @After fun english() { AppI18n.lang.value = AppI18n.EN }

    @Test fun signedReleaseSaysTheSignatureWasChecked() {
        AppI18n.lang.value = AppI18n.EN
        val en = I18n.tr(update)
        assertTrue(en, en.startsWith("✅ Signature checked"))
        AppI18n.lang.value = AppI18n.ES
        val es = I18n.tr(update)
        assertTrue(es, es.startsWith("✅ Firma comprobada"))
        assertFalse(es, "Update now" in es)
    }

    @Test fun unsignedReleaseDoesNotClaimASignature() {
        for (l in listOf(AppI18n.EN, AppI18n.ES, "fr", "de", "zh")) {
            AppI18n.lang.value = l
            val s = I18n.tr(update + unsigned)
            assertTrue("$l: $s", s.startsWith("⚠️"))
            assertFalse("$l: $s", "✅" in s)
        }
    }

    @Test fun everyLanguageHasTheDesktopSentences() {
        for (l in listOf("es", "zh", "fr", "it", "de", "ca", "pt")) {
            AppI18n.lang.value = l
            for (s in listOf(update, "Checking the hash and the certificate…", "Desktop beta for Windows", "Desktop beta for macOS")) {
                val t = I18n.tr(s)
                assertFalse("$l: $t", t.contains("Update now") || t.contains("Checking the") || t.startsWith("Desktop beta"))
            }
        }
        AppI18n.lang.value = "es"
        assertEquals("Beta de escritorio para macOS", I18n.tr("Desktop beta for macOS"))
    }

    /** 1.8.4: the node guide and the .local hint, said for a computer (no "Android can't resolve", no "arm64 phones"). */
    @Test fun homeNodeSentencesForAComputer() {
        val local = "Android often can't resolve .local names: use the node's IP address (e.g. 192.168.1.20) instead. The phone must be on the same Wi-Fi as the node."
        val umbrel = "For the host, use your Umbrel's IP address (e.g. 192.168.1.20: your router's list of devices shows it); umbrel.local is the alternative, but Android often can't resolve it. " +
            "For the port, open your Electrum server's app on the Umbrel and tap Connect: use the port your Electrum app on the Umbrel shows " +
            "(50001 for Fulcrum and the official Electrs, 50201 for Paul's Electrs Pruned, 50601 for Kilombino's Electrs Pruned)."
        AppI18n.lang.value = AppI18n.EN
        assertEquals("If a .local name doesn't resolve, use the node's IP address (e.g. 192.168.1.20) instead. The computer must be on the same network as the node.", I18n.tr(local))
        assertTrue(I18n.tr(umbrel).contains("if it resolves on your network"))
        for (l in listOf("es", "zh", "fr", "it", "de", "ca", "pt")) {
            AppI18n.lang.value = l
            for (s in listOf(local, umbrel)) {
                val t = I18n.tr(s)
                assertFalse("$l: $t", t.contains("Android") || t.contains("For the host") || t.contains("If a .local"))
            }
        }
    }
}
