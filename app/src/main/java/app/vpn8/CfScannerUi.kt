package app.vpn8

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Plan part P19: the "Scan clean IPs" UI. It only wires CfCidr (P17) and CfScanner (P18) to the Clubflare settings.

/** How many of the fastest IPs the button adds to the clean-IP list. */
const val CF_SCAN_ADD = 10

/** The clean-IP list never grows past this: the core tries the IPs in order, so a long list only slows down a bad network. */
const val CF_MAX_CLEAN_IPS = 20

/** Random addresses taken from every official range, and the cap on the whole scan (keeps a scan to a few minutes). */
private const val SCAN_PER_RANGE = 20
private const val SCAN_LIMIT = 400

/** New clean-IP list: [found] (best first) in front of [current], without duplicates, at most [max] entries. */
internal fun cfMergeIps(found: List<String>, current: List<String>, max: Int = CF_MAX_CLEAN_IPS): List<String> =
    (found + current).distinct().take(max)

/**
 * Scan section of the Clubflare settings. [host] is the active account's Worker address (the scan needs a deployed
 * Worker). [onAdd] receives the fastest IPs (best first); the caller merges them into the saved list.
 * The scan stops when this section leaves the screen.
 */
@Composable
fun CfScanSection(host: String, onAdd: (List<String>) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val scanner = remember { CfScanner() }
    val st by scanner.state.collectAsStateWithLifecycle()
    var v6 by rememberSaveable { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(scanner) { onDispose { scanner.stop() } }
    val running = st.phase == CfScanPhase.RUNNING
    val paused = st.phase == CfScanPhase.PAUSED

    Hint(stringResource(R.string.cf_scan_note, CF_SCAN_ADD, CF_MAX_CLEAN_IPS))
    SwitchRow(stringResource(R.string.cf_scan_v6), v6) { v6 = it }
    ActionRow(
        Ico.BOLT, stringResource(if (loading) R.string.cf_scan_loading else R.string.cf_scan_start),
        enabled = host.isNotEmpty() && !running && !paused && !loading
    ) {
        loading = true; loadError = null
        scope.launch {
            val entries = runCatching {
                withContext(Dispatchers.IO) {
                    val ranges = CfCidr.parseAll(ctx.assets.open("cf-ranges.txt"))
                    check(ranges.isNotEmpty()) { "cf-ranges.txt is empty" }
                    // The Worker's own addresses go first: they are what the phone's DNS gives for the Worker name,
                    // i.e. what an app such as BPB connects to without any clean-IP setting.
                    val own = runCatching {
                        java.net.InetAddress.getAllByName(host).filter { v6 || it is java.net.Inet4Address }.mapNotNull { it.hostAddress }
                    }.getOrDefault(emptyList())
                    own + CfCidr.sampleAll(ranges, SCAN_PER_RANGE, includeV6 = v6, limit = SCAN_LIMIT)
                }
            }
            entries.onSuccess { scanner.start(scope, host, it) }
                .onFailure { loadError = it.message ?: it.javaClass.simpleName }
            loading = false
        }
    }
    if (host.isEmpty()) Hint(stringResource(R.string.cf_test_need_deploy))
    loadError?.let { Hint(stringResource(R.string.cf_scan_load_failed, it), error = true) }

    if (running) ActionRow(Ico.PAUSE, stringResource(R.string.cf_scan_pause)) { scanner.pause() }
    if (paused) ActionRow(Ico.PLAY, stringResource(R.string.cf_scan_resume)) { scanner.resume() }
    if (running || paused) ActionRow(Ico.POWER, stringResource(R.string.cf_scan_stop), danger = true) { scanner.stop() }

    if (st.total > 0) {
        LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth())
        Hint(stringResource(R.string.cf_scan_progress, st.done, st.total, st.found))
    }
    if (st.phase == CfScanPhase.DONE && st.found == 0) Hint(stringResource(R.string.cf_scan_none), error = true)
    val top = st.top(CF_SCAN_ADD)
    top.forEach { Hint(stringResource(R.string.cf_test_ok, it.entry, it.ms)) }
    if (top.isNotEmpty()) {
        ActionRow(Ico.CHECK, stringResource(R.string.cf_scan_add, top.size)) { onAdd(top.map { it.entry }) }
    }
}
