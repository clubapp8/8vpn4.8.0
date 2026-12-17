package app.vpn8

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import kotlin.random.Random

class CfCidrTest {
    @Test fun parseV4() {
        val r = CfCidr.parse("173.245.48.0/20")!!
        assertFalse(r.v6)
        assertEquals(20, r.prefix)
        assertEquals(BigInteger.valueOf(4096), r.size)
        assertEquals("173.245.48.0/20", r.toString())
    }

    @Test fun hostBitsAreCleared() {
        assertEquals("10.1.0.0/16", CfCidr.parse("10.1.2.3/16").toString())
        assertEquals("1.2.3.4/32", CfCidr.parse("1.2.3.4").toString())
    }

    @Test fun parseV6() {
        val r = CfCidr.parse("2606:4700::/32")!!
        assertTrue(r.v6)
        assertEquals(32, r.prefix)
        assertEquals(BigInteger.ONE.shiftLeft(96), r.size)
        assertEquals("2a06:98c0:0:0:0:0:0:0/29", CfCidr.parse("2a06:98c0::/29").toString())
    }

    @Test fun invalidLines() {
        for (s in listOf("", "# c", "1.2.3/24", "1.2.3.256/24", "1.2.3.4/33", "1.2.3.4/x", "a.b.c.d/8", "2606::/129",
            "::ffff:1.2.3.4/96", "example.com", "1.2.3.4.5", "01234.1.1.1")) assertNull(s, CfCidr.parse(s))
        assertNotNull(CfCidr.parse("1.2.3.4/32 # trailing comment"))
    }

    @Test fun parseAllSkipsCommentsAndDuplicates() {
        val l = CfCidr.parseAll("# x\n1.1.1.0/24\n\nbad\n1.1.1.0/24\n2606:4700::/32\n")
        assertEquals(2, l.size)
    }

    @Test fun formatRoundTrip() {
        assertEquals("104.16.0.1", CfCidr.format(CfCidr.parse("104.16.0.1")!!.base, false))
        assertEquals("0.0.0.0", CfCidr.format(BigInteger.ZERO, false))
        assertEquals("255.255.255.255", CfCidr.format(BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE), false))
        assertEquals("2606:4700:0:0:0:0:0:1", CfCidr.format(CfCidr.parse("2606:4700::1")!!.base, true))
    }

    @Test fun sampleStaysInsideAndIsDistinct() {
        val r = CfCidr.parse("104.16.0.0/13")!!
        val s = CfCidr.sample(r, 50, Random(1))
        assertEquals(50, s.size)
        assertEquals(50, s.toSet().size)
        for (a in s) {
            val v = BigInteger(1, a.split('.').map { it.toInt().toByte() }.toByteArray())
            assertTrue(a, v >= r.base && v < r.base.add(r.size))
        }
    }

    @Test fun sampleV6StaysInside() {
        val r = CfCidr.parse("2606:4700::/32")!!
        val s = CfCidr.sample(r, 20, Random(2))
        assertEquals(20, s.size)
        assertTrue(s.all { it.startsWith("2606:4700:") })
    }

    @Test fun smallRangesAreCapped() {
        assertEquals(setOf("1.1.1.1", "1.1.1.2"), CfCidr.sample(CfCidr.parse("1.1.1.0/30")!!, 10).toSet()) // no .0 / .3
        assertEquals(listOf("5.5.5.5"), CfCidr.sample(CfCidr.parse("5.5.5.5/32")!!, 3))
        assertEquals(2, CfCidr.sample(CfCidr.parse("5.5.5.4/31")!!, 5).size)
        assertTrue(CfCidr.sample(CfCidr.parse("1.1.1.0/24")!!, 0).isEmpty())
    }

    @Test fun sampleAllHonoursV6FlagAndLimit() {
        val ranges = CfCidr.parseAll("1.1.1.0/24\n2.2.2.0/24\n2606:4700::/32")
        val v4only = CfCidr.sampleAll(ranges, 5, includeV6 = false, rnd = Random(3))
        assertEquals(10, v4only.size)
        assertTrue(v4only.none { it.contains(':') })
        assertEquals(15, CfCidr.sampleAll(ranges, 5, rnd = Random(3)).size)
        assertEquals(4, CfCidr.sampleAll(ranges, 5, limit = 4, rnd = Random(3)).size)
    }

    @Test fun sampledV6PassesAppValidation() {
        // CfIps.valid() is what the clean-IP field uses; it must accept what we generate.
        val a = CfCidr.sample(CfCidr.parse("2606:4700::/32")!!, 1, Random(4)).single()
        assertTrue(CfIps.valid(a))
    }

    @Test fun bundledRangesFileParses() {
        val f = java.io.File("src/main/assets/cf-ranges.txt")
        val l = CfCidr.parseAll(f.readText())
        assertEquals(22, l.size)
        assertEquals(15, l.count { !it.v6 })
    }
}
