package com.kilombino.pyblockwatch.roblo

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.8.11 (Kilombino TG 20308): no black screen on a cold start from a Roblosats notification. */
class RobloLoadingTest {
    private fun res(path: String) = listOf("src/main/res/$path", "app/src/main/res/$path", "../app/src/main/res/$path")
        .map(::File).first { it.exists() }.readText()

    @Test fun theWindowBehindTheFirstFrameIsTheSplashNotBlack() {
        for (t in listOf("values/themes.xml", "values-v31/themes.xml")) {
            val s = res(t)
            assertTrue(t, s.contains("<item name=\"android:windowBackground\">@drawable/splash_background</item>"))
            assertTrue(t, !Regex("windowBackground\">#000000").containsMatchIn(s))
        }
        assertTrue(res("values-v31/themes.xml").contains("windowSplashScreenBackground"))
        val splash = res("drawable/splash_background.xml")
        assertTrue(splash.contains("@mipmap/ic_launcher_full") && splash.contains("#111A2B"))
    }

    @Test fun thePageIsReadyWhenTheClientsRootHasDrawn() {
        // The client (Roblosats' index.html) renders into <div id="app">.
        assertTrue(RobloWeb.READY_JS.contains("getElementById('app')"))
        assertTrue(RobloWeb.READY_JS.contains("childElementCount>0"))
    }
}
