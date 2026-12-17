package app.vpn8

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CfScannerTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private fun ok(e: String, ms: Long) = CfIpResult(e, CfTestKind.OK, ms, 101)
    private fun bad(e: String) = CfIpResult(e, CfTestKind.TIMEOUT)

    private suspend fun CfScanner.finished() = withTimeout(5_000) {
        state.first { it.phase == CfScanPhase.DONE || it.phase == CfScanPhase.STOPPED }
    }

    @Test fun sortsByLatencyAndCountsFailures() = runBlocking {
        val ms = mapOf("1.1.1.1" to 90L, "2.2.2.2" to 30L, "3.3.3.3" to 60L)
        val s = CfScanner()
        s.start(scope, listOf("1.1.1.1", "2.2.2.2", "3.3.3.3", "9.9.9.9", "8.8.8.8")) { e -> ms[e]?.let { ok(e, it) } ?: bad(e) }
        val st = s.finished()
        assertEquals(CfScanPhase.DONE, st.phase)
        assertEquals(5, st.total); assertEquals(5, st.done); assertEquals(3, st.found)
        assertEquals(listOf("2.2.2.2", "3.3.3.3", "1.1.1.1"), st.hits.map { it.entry })
    }

    @Test fun duplicatesAndEmptyInput() = runBlocking {
        val s = CfScanner()
        s.start(scope, listOf("1.1.1.1", "1.1.1.1")) { e -> ok(e, 5) }
        assertEquals(1, s.finished().total)
        val e = CfScanner(); e.start(scope, emptyList()) { bad(it) }
        assertEquals(CfScanPhase.DONE, e.state.value.phase)
    }

    @Test fun measureTakesMedianAndStopsOnFirstFailure() {
        val seq = listOf(50L, 10L, 30L).iterator()
        val hit = CfScanner.measure("1.1.1.1", 3) { e -> ok(e, seq.next()) }!!
        assertEquals(30L, hit.ms); assertEquals(3, hit.okCount)
        var calls = 0
        assertNull(CfScanner.measure("1.1.1.1", 3) { e -> calls++; bad(e) })
        assertEquals(1, calls)
        // later failures keep the IP but rank it below fully stable ones
        val flaky = listOf(ok("a", 10), bad("a"), ok("a", 12)).iterator()
        val f = CfScanner.measure("a", 3) { flaky.next() }!!
        assertEquals(2, f.okCount)
        val stable = CfScanHit("b", 500, 3, 3)
        assertTrue(CfScanner.HIT_ORDER.compare(stable, f) < 0)
    }

    @Test fun stopAfterEndsEarly() = runBlocking {
        val s = CfScanner()
        s.start(scope, (1..200).map { "10.0.0.$it" }, CfScanOptions(concurrency = 1, stopAfter = 3)) { e -> ok(e, 1) }
        val st = s.finished()
        assertEquals(CfScanPhase.DONE, st.phase)
        assertEquals(3, st.found)
        assertTrue(st.done < 200)
    }

    @Test fun keepCapsHits() = runBlocking {
        val s = CfScanner()
        s.start(scope, (1..30).map { "10.0.0.$it" }, CfScanOptions(keep = 5)) { e -> ok(e, e.substringAfterLast('.').toLong()) }
        val st = s.finished()
        assertEquals(30, st.found)
        assertEquals(listOf("10.0.0.1", "10.0.0.2", "10.0.0.3", "10.0.0.4", "10.0.0.5"), st.hits.map { it.entry })
    }

    @Test fun pauseResumeAndStop() = runBlocking {
        val s = CfScanner()
        s.start(scope, (1..20).map { "10.0.1.$it" }, CfScanOptions(concurrency = 2)) { e -> Thread.sleep(25); ok(e, 1) }
        Thread.sleep(60)
        s.pause()
        Thread.sleep(80) // lets probes already running finish
        val frozen = s.state.value.done
        assertEquals(CfScanPhase.PAUSED, s.state.value.phase)
        Thread.sleep(150)
        assertEquals(frozen, s.state.value.done)
        s.resume()
        assertEquals(20, s.finished().done)

        val t = CfScanner()
        t.start(scope, (1..50).map { "10.0.2.$it" }, CfScanOptions(concurrency = 1)) { e -> Thread.sleep(20); ok(e, 1) }
        Thread.sleep(50)
        t.stop()
        val st = t.state.value
        assertEquals(CfScanPhase.STOPPED, st.phase)
        Thread.sleep(150)
        assertEquals(st.done, t.state.value.done) // nothing recorded after stop
    }
}
