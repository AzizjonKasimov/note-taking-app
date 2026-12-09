package com.azizjon.notes.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidePageTest {
    @Test
    fun theBridgeScriptGoesAtTheEndOfTheHeadBeforeThePagesOwnScript() {
        val html = "<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"utf-8\">\n<title>T</title>\n</HEAD>\n<body><script>tmr()</script></body></html>"
        val out = GuidePage.prepare(html)
        val bridge = out.indexOf("window.${GuidePage.BRIDGE}")
        assertTrue(out.startsWith("<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"utf-8\">\n<title>T</title>\n<script>"))
        assertTrue(bridge in 0 until out.indexOf("</HEAD>"))
        assertTrue(out.indexOf("</HEAD>") < out.indexOf("tmr()"))
        assertEquals(html, out.replace("<script>\n${GuidePage.SCRIPT}\n</script>\n", ""))
    }

    @Test
    fun aPageWithoutAHeadGetsTheScriptBeforeItsBodyOrAtTheStart() {
        assertTrue(GuidePage.prepare("<html><body>x</body></html>").let { it.indexOf("<script>") < it.indexOf("<body>") })
        assertTrue(GuidePage.prepare("<p>x</p>").startsWith("<script>"))
    }

    @Test
    fun aWebVibrationPatternBecomesAndroidTimingsStartingWithAPause() {
        assertArrayEquals(longArrayOf(0, 400, 200, 400, 200, 400), GuidePage.vibrationTimings("400,200,400,200,400"))
        assertArrayEquals(longArrayOf(0, 300), GuidePage.vibrationTimings("300"))
        assertArrayEquals(longArrayOf(0, 20_000, 1_000, 9_000), GuidePage.vibrationTimings("20000,1000,20000,500"))
        assertArrayEquals(longArrayOf(0, 100, 50, 100), GuidePage.vibrationTimings(" 100, x, 50 ,100,0"))
        assertNull(GuidePage.vibrationTimings("0"))
        assertNull(GuidePage.vibrationTimings(""))
    }
}
