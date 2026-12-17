package app.vpn8

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CfDomainTest {
    @Test
    fun normalizeTrimsLowersAndDropsTrailingDot() {
        assertEquals("vpn.example.com", CfDomain.normalize("  VPN.Example.com. "))
    }

    @Test
    fun validHostNames() {
        assertTrue(CfDomain.valid("vpn.example.com"))
        assertTrue(CfDomain.valid("example.com"))
        assertTrue(CfDomain.valid("a-b.c.example.co.uk"))
    }

    @Test
    fun invalidHostNames() {
        assertFalse(CfDomain.valid("localhost"))
        assertFalse(CfDomain.valid("1.2.3.4"))
        assertFalse(CfDomain.valid("cf-1234abcd.sub.workers.dev"))
        assertFalse(CfDomain.valid("workers.dev"))
        assertFalse(CfDomain.valid("https://example.com"))
        assertFalse(CfDomain.valid("exa mple.com"))
        assertFalse(CfDomain.valid("example.com/path"))
        assertFalse(CfDomain.valid(""))
        assertFalse(CfDomain.valid("a".repeat(250) + ".com"))
    }

    @Test
    fun zoneCandidatesGoLongestFirstAndStopAtTwoLabels() {
        assertEquals(listOf("a.b.example.com", "b.example.com", "example.com"), CfDomain.zoneCandidates("a.b.example.com"))
        assertEquals(listOf("vpn.example.com", "example.com"), CfDomain.zoneCandidates("vpn.example.com"))
        assertEquals(listOf("example.com"), CfDomain.zoneCandidates("example.com"))
    }

    @Test
    fun domainIdFormat() {
        assertTrue(CfDomain.idRe.matches("9fdf92c864c24a3db1afe15304961145"))
        assertTrue(CfDomain.idRe.matches("9fdf92c8-64c2-4a3d-b1af-e15304961145"))
        assertFalse(CfDomain.idRe.matches("../x"))
        assertFalse(CfDomain.idRe.matches("abc/../defgh"))
        assertFalse(CfDomain.idRe.matches(""))
    }

    @Test
    fun tokenPermsKeepTheWorkerOnes() {
        assertTrue(("workers_scripts" to "edit") in CfDomain.tokenPerms)
        assertTrue(("zone" to "read") in CfDomain.tokenPerms)
        assertTrue(("dns" to "edit") in CfDomain.tokenPerms)
    }
}
