package app.vpn8

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Needs a real org.json on the JVM test classpath (Android's is a stub): in app/build.gradle.kts add
 * testImplementation("org.json:json:20240303")
 */
class CfUsageParseTest {
    @Test
    fun sumsAllRows() {
        val u = CfUsage.parse("""{"data":{"viewer":{"accounts":[{"workersInvocationsAdaptive":[{"sum":{"requests":10,"errors":1}},{"sum":{"requests":5,"errors":0}}]}]}},"errors":null}""")
        assertEquals(CfUsage.Usage(15, 1), u)
    }

    @Test
    fun noRowsMeansZero() {
        assertEquals(CfUsage.Usage(0, 0), CfUsage.parse("""{"data":{"viewer":{"accounts":[{"workersInvocationsAdaptive":[]}]}},"errors":null}"""))
    }

    @Test
    fun emptyAccountListIsDenied() {
        assertThrows(CfUsageDenied::class.java) { CfUsage.parse("""{"data":{"viewer":{"accounts":[]}},"errors":null}""") }
    }

    @Test
    fun authErrorsAreDeniedOthersAreNot() {
        assertThrows(CfUsageDenied::class.java) { CfUsage.parse("""{"data":null,"errors":[{"message":"does not have access to the path"}]}""") }
        val e = assertThrows(Exception::class.java) { CfUsage.parse("""{"data":null,"errors":[{"message":"query too complex"}]}""") }
        assertTrue(e !is CfUsageDenied)
    }

    @Test
    fun requestBodyHasTheDayAndTheAccount() {
        val s = CfUsage.requestBody("a".repeat(32), Instant.parse("2026-12-17T10:20:30.123Z")).decodeToString()
        assertTrue("2026-12-17T00:00:00Z" in s)
        assertTrue("2026-12-17T10:20:30Z" in s)
        assertTrue("a".repeat(32) in s)
    }
}
