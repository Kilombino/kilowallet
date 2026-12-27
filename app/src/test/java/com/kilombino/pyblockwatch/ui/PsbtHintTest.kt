package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.ui.i18n.I18n
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.8.2 (reported by Russo, iOS publisher, for iOS's copy): signing elsewhere says what the signer picked does. */
class PsbtHintTest {
    @Test fun stepOneFollowsTheSignerPicked() {
        val unified = psbtSignHint(false)
        assertTrue("0x21" in unified && "refused" in unified)
        assertFalse("COLDCARD" in unified)
        val coldcard = psbtSignHint(true)
        assertTrue("COLDCARD" in coldcard && "BBQr" in coldcard && "checks" in coldcard)
        // Its ordinary signature is what is expected there: never "refused", never 0x21.
        assertFalse("0x21" in coldcard || "refused" in coldcard || "unified" in coldcard)
    }

    @Test fun theColdcardStepIsTranslated() {
        val dir = listOf(File("src/main/assets/i18n"), File("app/src/main/assets/i18n"), File("../app/src/main/assets/i18n")).first { it.isDirectory }
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            assertTrue("$l lacks the COLDCARD step", o.has(psbtSignHint(true)))
        }
    }
}
