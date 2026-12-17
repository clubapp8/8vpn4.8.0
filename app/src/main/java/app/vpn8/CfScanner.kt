package app.vpn8

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Blocking test of one IP entry; [CfIpTest.probe] in the app, a fake in unit tests. */
typealias CfProbe = (entry: String) -> CfIpResult

/**
 * @param concurrency probes in flight at once (1..64).
 * @param samples probes per IP (1..5). The first failure ends that IP; the median of the successful ones is its latency.
 * @param stopAfter stop the whole scan once this many IPs worked (0 = scan everything).
 * @param keep how many of the best hits stay in memory.
 */
data class CfScanOptions(val concurrency: Int = 16, val samples: Int = 1, val stopAfter: Int = 0, val keep: Int = 100) {
    val workers get() = concurrency.coerceIn(1, 64)
    val rounds get() = samples.coerceIn(1, 5)
}

/** A working IP. [ms] is the median of [okCount] successful probes out of [samples]. */
data class CfScanHit(val entry: String, val ms: Long, val okCount: Int, val samples: Int)

enum class CfScanPhase { IDLE, RUNNING, PAUSED, DONE, STOPPED }

/** [done] counts finished IPs (working or not), [found] every working IP, [hits] the best [CfScanOptions.keep] of them, fastest first. */
data class CfScanState(
    val phase: CfScanPhase = CfScanPhase.IDLE,
    val total: Int = 0,
    val done: Int = 0,
    val found: Int = 0,
    val hits: List<CfScanHit> = emptyList(),
) {
    val progress get() = if (total == 0) 0f else done.toFloat() / total
    fun top(n: Int) = hits.take(n)
}

/**
 * Clean-IP scan engine (plan part P18): feed it addresses (from [CfCidr.sampleAll]), watch [state], and use pause/resume/stop.
 * The UI is P19. One instance runs one scan at a time; [start] again after DONE/STOPPED begins a new scan.
 * Stopping is prompt for the queue, but a probe already on the wire finishes first (at most ~13 s, see CfIpTest timeouts);
 * its result is dropped.
 */
class CfScanner {
    private val _state = MutableStateFlow(CfScanState())
    val state: StateFlow<CfScanState> = _state.asStateFlow()

    private val paused = MutableStateFlow(false)
    private var job: Job? = null

    /** Production entry: probes [entries] against the Worker host through [CfIpTest]. */
    fun start(scope: CoroutineScope, workerHost: String, entries: List<String>, opts: CfScanOptions = CfScanOptions()) =
        start(scope, entries, opts) { e -> CfIpTest.probe(workerHost, e) }

    fun start(scope: CoroutineScope, entries: List<String>, opts: CfScanOptions = CfScanOptions(), probe: CfProbe) {
        if (job?.isActive == true) return
        val list = entries.distinct()
        paused.value = false
        _state.value = CfScanState(if (list.isEmpty()) CfScanPhase.DONE else CfScanPhase.RUNNING, total = list.size)
        if (list.isEmpty()) return
        val queue = Channel<String>(Channel.UNLIMITED).also { q -> list.forEach { q.trySend(it) }; q.close() }
        val me = scope.launch(Dispatchers.Default) {
            val workers = List(opts.workers) {
                launch {
                    for (e in queue) {
                        paused.first { !it } // parked here while paused
                        val hit = withContext(Dispatchers.IO) { measure(e, opts.rounds, probe) }
                        if (!isActive) return@launch
                        record(hit, opts)
                        if (opts.stopAfter > 0 && _state.value.found >= opts.stopAfter) { queue.cancel(); return@launch }
                    }
                }
            }
            workers.forEach { it.join() }
            if (isActive) _state.update { it.copy(phase = CfScanPhase.DONE) }
        }
        job = me
    }

    fun pause() { if (_state.value.phase == CfScanPhase.RUNNING) { paused.value = true; _state.update { it.copy(phase = CfScanPhase.PAUSED) } } }

    fun resume() { if (_state.value.phase == CfScanPhase.PAUSED) { paused.value = false; _state.update { it.copy(phase = CfScanPhase.RUNNING) } } }

    /** Ends the scan; results found so far stay in [state]. */
    fun stop() {
        val p = _state.value.phase
        if (p != CfScanPhase.RUNNING && p != CfScanPhase.PAUSED) return
        job?.cancel()
        paused.value = false
        _state.update { it.copy(phase = CfScanPhase.STOPPED) }
    }

    private fun record(hit: CfScanHit?, opts: CfScanOptions) = _state.update { s ->
        val hits = if (hit == null) s.hits else (s.hits + hit).sortedWith(HIT_ORDER).take(opts.keep.coerceAtLeast(1))
        s.copy(done = s.done + 1, found = s.found + if (hit != null) 1 else 0, hits = hits)
    }

    companion object {
        /** Stable IPs first (all samples worked), then by latency. */
        val HIT_ORDER: Comparator<CfScanHit> = compareBy<CfScanHit>({ it.samples - it.okCount }, { it.ms }, { it.entry })

        /** Probes [entry] up to [rounds] times; null when the first probe fails. */
        fun measure(entry: String, rounds: Int, probe: CfProbe): CfScanHit? {
            val times = ArrayList<Long>(rounds)
            for (i in 0 until rounds) {
                val r = probe(entry)
                if (r.ok) times.add(r.ms) else if (i == 0) return null
            }
            if (times.isEmpty()) return null
            times.sort()
            return CfScanHit(entry, times[times.size / 2], times.size, rounds)
        }
    }
}
