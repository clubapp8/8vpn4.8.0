package app.vpn8

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

// P20b: the controls for the settings stored by P20a (fragment tuning, Worker ENV, SNI/ALPN).
// CfTune holds the parsing and the checks (plain Kotlin, unit-tested on the JVM); CfTuneSection is the screen part.
// The rules match the core (main.go / tunnel.go) and CfWorkerOptions.clean(): nothing invalid is ever saved,
// the last valid value stays, exactly like the ProxyIP box above.

/** First Worker version that reads the ENV binding (pips / fb). Older Workers ignore it. */
const val CF_ENV_MIN_WORKER = 4

object CfTune {
    const val LEN_MIN = 1
    const val LEN_MAX = 1000
    const val IV_MIN = 0
    const val IV_MAX = 1000
    const val MAX_ALPN = 4

    /**
     * "10-40" (also "10–40" and "10,40") or a single "20" (= 20-20). Empty text is valid and means "core default" (empty list).
     * Returns null when the text is not a range inside [lo]..[hi] or min is above max.
     */
    fun parseRange(text: String, lo: Int, hi: Int): List<Int>? {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        val parts = t.split('-', '–', '—', ',').map { it.trim() }
        if (parts.size > 2 || parts.any { it.isEmpty() || !it.all { c -> c in '0'..'9' } || it.length > 5 }) return null
        val a = parts[0].toInt()
        val b = if (parts.size == 2) parts[1].toInt() else a
        if (a > b || a < lo || b > hi) return null
        return listOf(a, b)
    }

    /** The text shown in the box for a saved range: "10-40", "20" when both ends are equal, "" for none. */
    fun formatRange(v: List<Int>): String = when {
        v.size != 2 -> ""
        v[0] == v[1] -> v[0].toString()
        else -> "${v[0]}-${v[1]}"
    }

    /** Lines, commas, semicolons and spaces all separate entries; blanks and repeats (any case) are dropped. */
    fun splitList(text: String): List<String> {
        val seen = HashSet<String>()
        return text.split('\n', '\r', ',', ';', ' ', '\t').map { it.trim() }.filter { it.isNotEmpty() && seen.add(it.lowercase()) }
    }

    /** The SNI box: empty (= the Worker's own name) or a host name. An IP address or a URL is refused, as in the core. */
    fun validSni(s: String): Boolean {
        val t = s.trim()
        return t.isEmpty() || (t.length <= 253 && !CfWorkerOptions.isIpLiteral(t) && CfWorkerOptions.hostRe.matches(t))
    }

    /** ALPN protocol names such as "http/1.1" or "h2": at most [MAX_ALPN], 1..255 visible characters each. */
    fun validAlpn(list: List<String>): Boolean =
        list.size <= MAX_ALPN && list.all { it.length in 1..255 && it.none { c -> c.isWhitespace() || c.isISOControl() } }

    const val KA_MIN = 5
    const val KA_MAX = 120

    /** The keepalive box: empty or "0" = off, otherwise whole seconds KA_MIN..KA_MAX. Returns null for anything else (the last valid value is kept). */
    fun parseKeepalive(text: String): Int? {
        val t = text.trim()
        if (t.isEmpty()) return 0
        if (t.length > 4 || !t.all { it in '0'..'9' }) return null
        val n = t.toInt()
        return if (n == 0 || n in KA_MIN..KA_MAX) n else null
    }

    /** Why the Worker options (ProxyIPs + cover site) would be refused, or null when they are fine. Same checks as the deploy. */
    fun workerOptionsError(pips: List<String>, fb: String): String? =
        runCatching { CfWorkerOptions(pips, fb).clean() }.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
}

/** Fragment, Worker and TLS tuning for the active account. Shown under the ProxyIP box in [CfSettings]. */
@Composable
fun CfTuneSection(a: CfAccount) {
    key(a.name) {
        var showAdv by rememberSaveable { mutableStateOf(false) }

        // Fragment tuning only matters while fragmenting is on.
        if (a.fragment) {
            var len by remember { mutableStateOf(CfTune.formatRange(a.fragLen)) }
            var iv by remember { mutableStateOf(CfTune.formatRange(a.fragInterval)) }
            val lenOk = CfTune.parseRange(len, CfTune.LEN_MIN, CfTune.LEN_MAX) != null
            val ivOk = CfTune.parseRange(iv, CfTune.IV_MIN, CfTune.IV_MAX) != null
            TextRow(stringResource(R.string.cf_frag_len), len, "10-40", isError = !lenOk) {
                len = it
                CfTune.parseRange(it, CfTune.LEN_MIN, CfTune.LEN_MAX)?.let { r -> CfStore.update(a.name) { acc -> acc.copy(fragLen = r) } }
            }
            if (!lenOk) Hint(stringResource(R.string.cf_range_invalid), error = true)
            TextRow(stringResource(R.string.cf_frag_interval), iv, "2-8", isError = !ivOk) {
                iv = it
                CfTune.parseRange(it, CfTune.IV_MIN, CfTune.IV_MAX)?.let { r -> CfStore.update(a.name) { acc -> acc.copy(fragInterval = r) } }
            }
            if (!ivOk) Hint(stringResource(R.string.cf_range_invalid), error = true)
            SwitchRow(stringResource(R.string.cf_frag_sni), a.fragMode == "sni") { v ->
                CfStore.update(a.name) { acc -> acc.copy(fragMode = if (v) "sni" else "") }
            }
            Hint(stringResource(R.string.cf_frag_note))
        }

        // Worker ENV: lives in the Worker, so it reaches it only with "Update Worker".
        var pips by remember { mutableStateOf(a.pips.joinToString("\n")) }
        var fb by remember { mutableStateOf(a.fb) }
        val pipErr = CfTune.workerOptionsError(CfTune.splitList(pips), "")
        val fbErr = CfTune.workerOptionsError(emptyList(), fb)
        TextRow(
            stringResource(R.string.cf_pips), pips, "proxy1.example.com\nproxy2.example.com",
            singleLine = false, isError = pipErr != null, minHeight = 56.dp, maxHeight = 140.dp
        ) {
            pips = it
            val list = CfTune.splitList(it)
            if (CfTune.workerOptionsError(list, "") == null) CfStore.update(a.name) { acc -> acc.copy(pips = list) }
        }
        pipErr?.let { Hint(stringResource(R.string.cf_env_invalid, it), error = true) }
        TextRow(stringResource(R.string.cf_fb), fb, "https://example.com", isError = fbErr != null) {
            fb = it
            if (CfTune.workerOptionsError(emptyList(), it.trim()) == null) CfStore.update(a.name) { acc -> acc.copy(fb = it.trim()) }
        }
        fbErr?.let { Hint(stringResource(R.string.cf_env_invalid, it), error = true) }
        Hint(stringResource(R.string.cf_env_note))
        if (a.host.isNotEmpty() && a.workerVersion < CF_ENV_MIN_WORKER && (a.pips.isNotEmpty() || a.fb.isNotEmpty()))
            Hint(stringResource(R.string.cf_env_old_worker, CF_ENV_MIN_WORKER), error = true)

        // Performance (P16): idle pings and a ready connection. Both are off by default and only change how the core behaves.
        var ka by remember { mutableStateOf(if (a.keepalive > 0) a.keepalive.toString() else "") }
        val kaOk = CfTune.parseKeepalive(ka) != null
        TextRow(stringResource(R.string.cf_keepalive), ka, "30", isError = !kaOk) {
            ka = it
            CfTune.parseKeepalive(it)?.let { n -> CfStore.update(a.name) { acc -> acc.copy(keepalive = n) } }
        }
        if (!kaOk) Hint(stringResource(R.string.cf_keepalive_invalid), error = true)
        SwitchRow(stringResource(R.string.cf_warm), a.warm > 0) { v ->
            CfStore.update(a.name) { acc -> acc.copy(warm = if (v) 1 else 0) }
        }
        Hint(stringResource(R.string.cf_perf_note))

        // Advanced TLS: hidden by default.
        SwitchRow(stringResource(R.string.cf_adv_show), showAdv) { showAdv = it }
        if (showAdv) {
            var sni by remember { mutableStateOf(a.sni) }
            var alpn by remember { mutableStateOf(a.alpn.joinToString(", ")) }
            val sniOk = CfTune.validSni(sni)
            val alpnList = CfTune.splitList(alpn)
            val alpnOk = CfTune.validAlpn(alpnList)
            TextRow(stringResource(R.string.cf_sni), sni, a.host.ifEmpty { "worker.example.workers.dev" }, isError = !sniOk) {
                sni = it
                if (CfTune.validSni(it)) CfStore.update(a.name) { acc -> acc.copy(sni = it.trim()) }
            }
            if (!sniOk) Hint(stringResource(R.string.cf_sni_invalid), error = true)
            TextRow(stringResource(R.string.cf_alpn), alpn, "http/1.1", isError = !alpnOk) {
                alpn = it
                val list = CfTune.splitList(it)
                if (CfTune.validAlpn(list)) CfStore.update(a.name) { acc -> acc.copy(alpn = list) }
            }
            if (!alpnOk) Hint(stringResource(R.string.cf_alpn_invalid), error = true)
            Hint(stringResource(R.string.cf_adv_note))
        }
    }
}
