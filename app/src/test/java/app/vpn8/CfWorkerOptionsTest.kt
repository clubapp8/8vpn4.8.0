package app.vpn8

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Pure-JVM checks for [CfWorkerOptions.clean] (the ENV JSON itself uses org.json, which is not available in JVM tests). */
class CfWorkerOptionsTest {
    @Test
    fun cleanTrimsDedupesAndKeepsOrder() {
        val c = CfWorkerOptions(listOf(" a.example.com ", "A.example.com", "", "1.2.3.4", "2606:4700::1"), " https://site.example/ ").clean()
        assertEquals(listOf("a.example.com", "1.2.3.4", "2606:4700::1"), c.pips)
        assertEquals("https://site.example/", c.fb)
    }

    @Test
    fun emptyOptionsStayEmpty() {
        val c = CfWorkerOptions().clean()
        assertEquals(emptyList<String>(), c.pips)
        assertEquals("", c.fb)
    }

    @Test
    fun badProxyIpsAreRejected() {
        for (p in listOf("https://x.example.com", "x.example.com:443", "bad host", "-x.example.com", "a..b", "1:2:3:zz")) {
            assertThrows(p, IllegalArgumentException::class.java) { CfWorkerOptions(listOf(p)).clean() }
        }
    }

    @Test
    fun tooManyProxyIpsAreRejected() {
        val many = (1..17).map { "1.1.1.$it" }
        assertThrows(IllegalArgumentException::class.java) { CfWorkerOptions(many).clean() }
    }

    @Test
    fun badCoverSitesAreRejected() {
        for (f in listOf("ftp://x.example.com", "example.com", "https://user:pw@x.example.com", "https://" + "a".repeat(600) + ".com", "https://")) {
            assertThrows(f, IllegalArgumentException::class.java) { CfWorkerOptions(fb = f).clean() }
        }
    }
}
