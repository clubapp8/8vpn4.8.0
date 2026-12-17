package app.vpn8

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CfTuneTest {
    private fun len(t: String) = CfTune.parseRange(t, CfTune.LEN_MIN, CfTune.LEN_MAX)
    private fun iv(t: String) = CfTune.parseRange(t, CfTune.IV_MIN, CfTune.IV_MAX)

    @Test
    fun emptyMeansDefault() {
        assertEquals(emptyList<Int>(), len(""))
        assertEquals(emptyList<Int>(), len("   "))
    }

    @Test
    fun rangesAndSingleNumbers() {
        assertEquals(listOf(10, 40), len("10-40"))
        assertEquals(listOf(10, 40), len(" 10 - 40 "))
        assertEquals(listOf(10, 40), len("10–40"))
        assertEquals(listOf(10, 40), len("10,40"))
        assertEquals(listOf(20, 20), len("20"))
        assertEquals(listOf(0, 0), iv("0"))
        assertEquals(listOf(1, 1000), len("1-1000"))
    }

    @Test
    fun badRangesAreRefused() {
        assertNull(len("0"))            // size 0 is below the core's minimum
        assertNull(len("1001"))
        assertNull(len("40-10"))        // min above max
        assertNull(len("10-"))
        assertNull(len("-10"))
        assertNull(len("a-b"))
        assertNull(len("10-20-30"))
        assertNull(len("1.5"))
        assertNull(len("99999999"))
        assertNull(iv("1001"))
        assertNull(iv("-1"))
    }

    @Test
    fun formatRoundTrips() {
        assertEquals("10-40", CfTune.formatRange(listOf(10, 40)))
        assertEquals("20", CfTune.formatRange(listOf(20, 20)))
        assertEquals("", CfTune.formatRange(emptyList()))
        assertEquals("", CfTune.formatRange(listOf(5)))
        for (t in listOf("10-40", "20", "")) assertEquals(t, CfTune.formatRange(len(t)!!))
    }

    @Test
    fun splitListAcceptsAllSeparatorsAndDropsRepeats() {
        assertEquals(listOf("a.com", "b.com", "c.com"), CfTune.splitList("a.com\nb.com, c.com;A.COM  "))
        assertEquals(emptyList<String>(), CfTune.splitList(" \n , "))
    }

    @Test
    fun sniMustBeAHostName() {
        assertTrue(CfTune.validSni(""))
        assertTrue(CfTune.validSni("  "))
        assertTrue(CfTune.validSni("www.example.com"))
        assertFalse(CfTune.validSni("1.2.3.4"))
        assertFalse(CfTune.validSni("2606:4700::1111"))
        assertFalse(CfTune.validSni("https://example.com"))
        assertFalse(CfTune.validSni("exa mple.com"))
        assertFalse(CfTune.validSni("a".repeat(254)))
    }

    @Test
    fun alpnLimits() {
        assertTrue(CfTune.validAlpn(emptyList()))
        assertTrue(CfTune.validAlpn(listOf("http/1.1", "h2")))
        assertFalse(CfTune.validAlpn(listOf("a", "b", "c", "d", "e")))
        assertFalse(CfTune.validAlpn(listOf("")))
        assertFalse(CfTune.validAlpn(listOf("a".repeat(256))))
    }

    @Test
    fun keepaliveBox() {
        assertEquals(0, CfTune.parseKeepalive(""))
        assertEquals(0, CfTune.parseKeepalive(" 0 "))
        assertEquals(5, CfTune.parseKeepalive("5"))
        assertEquals(30, CfTune.parseKeepalive(" 30 "))
        assertEquals(120, CfTune.parseKeepalive("120"))
        assertNull(CfTune.parseKeepalive("4"))
        assertNull(CfTune.parseKeepalive("121"))
        assertNull(CfTune.parseKeepalive("-5"))
        assertNull(CfTune.parseKeepalive("3.5"))
        assertNull(CfTune.parseKeepalive("abc"))
        assertNull(CfTune.parseKeepalive("99999"))
    }

    @Test
    fun workerOptionsUseTheDeployRules() {
        assertNull(CfTune.workerOptionsError(listOf("proxy.example.com", "1.2.3.4"), "https://example.com/x"))
        assertNull(CfTune.workerOptionsError(emptyList(), ""))
        assertNotNull(CfTune.workerOptionsError(listOf("proxy.example.com:8443"), ""))
        assertNotNull(CfTune.workerOptionsError(listOf("https://proxy.example.com"), ""))
        assertNotNull(CfTune.workerOptionsError(emptyList(), "example.com"))
        assertNotNull(CfTune.workerOptionsError(emptyList(), "ftp://example.com"))
        assertNotNull(CfTune.workerOptionsError(emptyList(), "https://user:pw@example.com"))
        assertNotNull(CfTune.workerOptionsError((1..17).map { "p$it.example.com" }, ""))
    }
}
