package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.ln.PayReview
import com.kilombino.pyblockwatch.ui.i18n.I18n
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.8.2: the PAY refusals and the converter's Fiat group, in every language. */
class I18nPayReviewTest {
    private val dir = listOf(File("src/main/assets/i18n"), File("app/src/main/assets/i18n"), File("../app/src/main/assets/i18n")).first { it.isDirectory }

    @Test fun everyRefusalIsTranslated() {
        val keys = PayReview.MESSAGES + "Fiat"
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k)) }
            PayReview.MESSAGES.forEach { k -> assertTrue("$l leaves \"$k\" in English", o.getString(k) != k) }
            assertTrue("$l still has the old Money group", !o.has("Money"))
        }
    }

    @Test fun spanish() {
        I18n.loader = { l -> File(dir, "$l.json").takeIf { it.exists() }?.readText() }
        I18n.lang.value = I18n.ES
        assertEquals("No pagado: la factura ha caducado. Pide una nueva.", I18n.tr(PayReview.EXPIRED))
        I18n.lang.value = I18n.EN
    }
}
