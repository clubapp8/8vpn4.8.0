package app.vpn8

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.util.Locale

/** Pure parts of CfUsage (no org.json needed). The answer parsing is in CfUsageParseTest. */
class CfUsageTest {
    @Test
    fun levels() {
        assertEquals(CfUsage.Level.OK, CfUsage.level(0))
        assertEquals(CfUsage.Level.OK, CfUsage.level(79_999))
        assertEquals(CfUsage.Level.NEAR, CfUsage.level(80_000))
        assertEquals(CfUsage.Level.NEAR, CfUsage.level(99_999))
        assertEquals(CfUsage.Level.OVER, CfUsage.level(100_000))
        assertEquals(CfUsage.Level.OVER, CfUsage.level(5_000_000))
    }

    @Test
    fun percentIsWholeAndCapped() {
        assertEquals(0, CfUsage.percent(0))
        assertEquals(1, CfUsage.percent(1_234))
        assertEquals(50, CfUsage.percent(50_000))
        assertEquals(100, CfUsage.percent(100_000))
        assertEquals(999, CfUsage.percent(900_000_000))
    }

    @Test
    fun dayStartIsUtcMidnight() {
        assertEquals("2026-12-17T00:00:00Z", CfUsage.dayStart(Instant.parse("2026-12-17T23:59:59Z")))
        assertEquals("2026-12-18T00:00:00Z", CfUsage.dayStart(Instant.parse("2026-12-18T00:00:00Z")))
        assertEquals("2026-12-17T00:00:00Z", CfUsage.dayStart(Instant.parse("2026-12-17T20:30:00Z")))
    }

    @Test
    fun numbersUseTheLocaleSeparators() {
        assertEquals("100,000", CfUsage.fmt(100_000, Locale.US))
        assertEquals("999", CfUsage.fmt(999, Locale.US))
    }
}
