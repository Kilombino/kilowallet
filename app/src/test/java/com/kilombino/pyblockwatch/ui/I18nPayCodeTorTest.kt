package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.ln.PayCode
import com.kilombino.pyblockwatch.ui.i18n.I18n
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** The texts of #7 (damaged invoices and offers) and #14 (Tor in "One person, one node"), in every language. */
class I18nPayCodeTorTest {
    private val dir = listOf(File("src/main/assets/i18n"), File("app/src/main/assets/i18n")).first { it.isDirectory }

    @Before fun tables() {
        I18n.loader = { l -> File(dir, "$l.json").takeIf { it.exists() }?.readText() }
    }

    @Test fun everyLanguageHasThem() {
        val keys = listOf(
            "Connect to the server through Tor",
            "On by default with Kilombino's server: it never sees this phone's address, and neither do Lightning's lookups at mempool.kilombino.com. Slower; if Tor doesn't start, nothing is sent without it. The same switch as in settings.",
            "Lightning's lookups at mempool.kilombino.com follow this switch too: on, they start Tor and go through it.",
            "This offer is damaged ({0}): nobody could pay it, so it was not copied or shown. Create it again.",
            "This invoice is damaged ({0}): nobody could pay it, so it was not copied or shown. Create a new one.",
            "This offer is damaged ({0}): it can't be paid. Ask for it again, copied straight from the wallet that made it.",
            "This invoice is damaged ({0}): it can't be paid. Ask for it again, copied straight from the wallet that made it.",
            "a character that doesn't belong", "its checksum doesn't match", "its fields don't add up",
            "its characters don't turn back into bytes",
        )
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
    }

    @Test fun builtAsTheCodeBuildsThem() {
        I18n.lang.value = I18n.ES
        assertEquals("Esta factura está dañada (su suma de control no cuadra): nadie podría pagarla, así que no se ha copiado ni mostrado. Crea una nueva.",
            I18n.tr(PayCode.copyMessage(PayCode.Problem.CHECKSUM, PayCode.Kind.BOLT11)))
        assertEquals("Esta oferta está dañada (sus caracteres no vuelven a dar bytes enteros): no se puede pagar. Pídela otra vez, copiada directamente del monedero que la creó.",
            I18n.tr(PayCode.payMessage(PayCode.Problem.BITS, PayCode.Kind.BOLT12)))
        I18n.lang.value = I18n.EN
    }
}
