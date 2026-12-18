package app.vpn8

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

// Clubflare integration: accounts + settings UI (this file), the core process (CfCore.kt), the Worker upload (CfDeploy.kt),
// the TunnelService route, and, new in 9.8 part 3, the clean IP test (CfIpTest.kt) and encrypted secrets (CfVault.kt).

const val CF_SIGNUP_URL = "https://dash.cloudflare.com/sign-up"
const val CF_TOKENS_URL = "https://dash.cloudflare.com/profile/api-tokens"

/**
 * Token-creation page with the least permissions this app needs already ticked: Account > Workers Scripts > Edit
 * (upload / update / delete the Worker and register the workers.dev subdomain) and, since P8, Account Analytics > Read. No DNS, Zone or Pages.
 * Cloudflare reads `permissionGroupKeys` (JSON array) and `name` from the query string; if a key is ever not
 * recognised the dashboard just opens the normal form, so the manual steps in [R.string.cf_steps] still apply.
 * P8 adds Account > Account Analytics > Read (key `account_analytics`, per Cloudflare's token template docs) for the usage counter; it is optional:
 * a token without it still deploys and connects, only "Check today's usage" says what is missing. P9 (custom domain = Zone/DNS) must extend [perms] again.
 * P23 adds Account > Account Settings > Read (key `account_settings`, not verified against the dashboard) so the app can find the Account ID
 * from the token alone (GET /accounts); optional too: without it the person pastes the Account ID as before.
 */
fun cfTokenCreationUrl(
    name: String = "8vpn Clubflare",
    perms: List<Pair<String, String>> = listOf("workers_scripts" to "edit", "account_analytics" to "read", "account_settings" to "read"),
): String {
    val keys = JSONArray().apply {
        perms.forEach { (key, type) -> put(JSONObject().put("key", key).put("type", type)) }
    }.toString()
    fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")
    return "$CF_TOKENS_URL?permissionGroupKeys=${enc(keys)}&name=${enc(name)}"
}
const val CF_DASH_URL = "https://dash.cloudflare.com/"

/** One Cloudflare account. [host] and [uuid] stay empty until the Worker has been deployed (part 3). */
data class CfAccount(
    val name: String,
    val accountId: String,
    val apiToken: String,
    val host: String = "",
    val uuid: String = "",
    /** Cloudflare entry IPs, comma separated in the UI. Needed on Android: the core's Go resolver cannot look up the Worker host. */
    val cleanIps: List<String> = emptyList(),
    /** Splits the TLS ClientHello into small pieces so simple DPI cannot read the Worker's name. On by default. */
    val fragment: Boolean = true,
    /** Fallback exit for sites hosted on Cloudflare (the Worker cannot dial those itself). Empty = none. A hostname or an IP, without a port. */
    val proxyIp: String = "",
    /** Name of the Worker script on Cloudflare (cf-xxxxxxxx). Empty for accounts saved before 9.9: see [script]. */
    val scriptName: String = "",
    /** WORKER_VERSION of the deployed Worker; 0 = unknown (an older Worker). Compared with CfDeploy.bundledVersion to offer an update. */
    val workerVersion: Int = 0,
    /** Worker ENV settings (P3b): ProxyIPs picked at random per connection, and a cover site for non-WebSocket requests. They reach the Worker only on deploy/update. */
    val pips: List<String> = emptyList(),
    val fb: String = "",
    /** Core fragment tuning (P13): [min,max] bytes, [min,max] ms, and "first" | "sni". Empty = the core's defaults. */
    val fragLen: List<Int> = emptyList(),
    val fragInterval: List<Int> = emptyList(),
    val fragMode: String = "",
    /** Core TLS overrides (P15): SNI other than the Worker host, and ALPN list. Empty = the core's defaults (SNI = host, http/1.1). */
    val sni: String = "",
    val alpn: List<String> = emptyList(),
    /** Custom domain (P9): id of the Worker domain on Cloudflare, and the workers.dev host to go back to on detach. Empty = no custom domain ([host] is the workers.dev name). */
    val domainId: String = "",
    val devHost: String = "",
    /** Core performance options (P16): seconds between idle pings (5..120, 0 = off) and ready connections kept (0..2, 0 = off). Both off = the old behavior. */
    val keepalive: Int = 0,
    val warm: Int = 0,
) {
    /** What every deploy and update writes to the Worker's ENV binding. Uploading replaces all bindings, so these must go with every upload or an update would wipe them. */
    val workerOptions: CfWorkerOptions get() = CfWorkerOptions(pips, fb)

    /** The Worker's script name: the saved one, or for an older account the first label of [host] (cf-xxxxxxxx.sub.workers.dev) if it is one of ours. */
    val script: String
        get() = scriptName.ifEmpty { host.substringBefore('.').takeIf { CfDeploy.isOurScript(it) }.orEmpty() }
}

/** True when listing "old" Workers cannot mistake a Worker that is still in use for an old one (every deployed account on that Cloudflare account has a known script name). */
private fun cfScanSafe(a: CfAccount) =
    CfStore.accounts.value.filter { it.accountId.equals(a.accountId, ignoreCase = true) }.none { it.host.isNotEmpty() && it.script.isEmpty() }

object CfStore {
    private lateinit var prefs: SharedPreferences
    private val _accounts = MutableStateFlow<List<CfAccount>>(emptyList())
    val accounts: StateFlow<List<CfAccount>> = _accounts
    private val _active = MutableStateFlow("")
    val active: StateFlow<String> = _active

    /** Clubflare uses the name in a URL path (/profiles/{name}), so keep it simple. */
    private val nameRe = Regex("^[A-Za-z0-9_-]{1,32}$")
    private val idRe = Regex("^[0-9a-fA-F]{32}$")
    fun validName(n: String) = nameRe.matches(n)
    fun validAccountId(id: String) = idRe.matches(id)

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("clubflare", Context.MODE_PRIVATE)
        migrate = false
        _accounts.value = runCatching { parse(prefs.getString("accounts", "[]") ?: "[]") }.getOrDefault(emptyList())
        _active.value = prefs.getString("active", "") ?: ""
        if (_accounts.value.none { it.name == _active.value }) setActive(_accounts.value.firstOrNull()?.name ?: "")
        // Values saved by an older build are plain text: write them back encrypted now.
        if (migrate) save()
    }

    /** Set by [parse] when it meets a token or UUID that is not encrypted yet. */
    private var migrate = false

    /** Adds the account, or replaces the one with the same name. The first account becomes the active one. */
    fun put(a: CfAccount) {
        _accounts.value = _accounts.value.filter { it.name != a.name } + a
        if (_active.value.isEmpty()) _active.value = a.name
        save()
    }

    /** Backup restore: adds the accounts, replacing any with the same name; [active] (when it exists) becomes the active one. */
    fun restore(list: List<CfAccount>, active: String) {
        val names = list.map { it.name }.toSet()
        _accounts.value = _accounts.value.filter { it.name !in names } + list
        if (active.isNotEmpty() && _accounts.value.any { it.name == active }) _active.value = active
        else if (_active.value.isEmpty() || _accounts.value.none { it.name == _active.value }) _active.value = _accounts.value.firstOrNull()?.name ?: ""
        save()
    }

    fun update(name: String, change: (CfAccount) -> CfAccount) {
        _accounts.value = _accounts.value.map { if (it.name == name) change(it) else it }
        save()
    }

    fun setActive(name: String) {
        _active.value = name
        save()
    }

    fun remove(name: String) {
        _accounts.value = _accounts.value.filter { it.name != name }
        if (_active.value == name) _active.value = _accounts.value.firstOrNull()?.name ?: ""
        save()
    }

    private fun save() {
        if (!::prefs.isInitialized) return
        val arr = JSONArray()
        _accounts.value.forEach {
            // The API token and the Worker UUID are secrets: they go to disk encrypted (CfVault); everything else is not secret.
            arr.put(JSONObject().put("name", it.name).put("accountId", it.accountId).put("apiToken", CfVault.seal(it.apiToken)).put("host", it.host).put("uuid", CfVault.seal(it.uuid)).put("cleanIps", JSONArray(it.cleanIps)).put("fragment", it.fragment).put("proxyIp", it.proxyIp).put("scriptName", it.scriptName).put("workerVersion", it.workerVersion)
                .put("pips", JSONArray(it.pips)).put("fb", it.fb).put("fragLen", JSONArray(it.fragLen)).put("fragInterval", JSONArray(it.fragInterval))
                .put("fragMode", it.fragMode).put("sni", it.sni).put("alpn", JSONArray(it.alpn)).put("domainId", it.domainId).put("devHost", it.devHost).put("keepalive", it.keepalive).put("warm", it.warm))
        }
        prefs.edit().putString("accounts", arr.toString()).putString("active", _active.value).apply()
    }

    private fun strings(o: JSONObject, k: String): List<String> =
        o.optJSONArray(k)?.let { a -> (0 until a.length()).map { i -> a.optString(i) } } ?: emptyList()

    private fun ints(o: JSONObject, k: String): List<Int> =
        o.optJSONArray(k)?.let { a -> (0 until a.length()).map { i -> a.optInt(i) } } ?: emptyList()

    private fun parse(json: String): List<CfAccount> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val rawToken = o.getString("apiToken")
            val rawUuid = o.optString("uuid")
            if (!CfVault.isSealed(rawToken) || !CfVault.isSealed(rawUuid)) migrate = true
            val uuid = CfVault.open(rawUuid)
            // A UUID that cannot be decrypted (the Keystore key is gone) is useless: forget the host too, so the Deploy button comes back.
            val lost = rawUuid.isNotEmpty() && uuid.isEmpty()
            val host = if (lost) "" else o.optString("host")
            CfAccount(o.getString("name"), o.getString("accountId"), CfVault.open(rawToken), host, uuid,
                o.optJSONArray("cleanIps")?.let { a -> (0 until a.length()).map { i -> a.getString(i) } } ?: emptyList(),
                fragment = o.optBoolean("fragment", true), proxyIp = o.optString("proxyIp"),
                // Accounts saved before 9.9 have neither field: they read as "" and 0. With the UUID lost the old Worker is forgotten (the orphan search can find it).
                scriptName = if (lost) "" else o.optString("scriptName"), workerVersion = if (lost) 0 else o.optInt("workerVersion", 0),
                // Settings added in 9.9 part 20: accounts saved earlier have none of them and read as empty = the old defaults.
                pips = strings(o, "pips"), fb = o.optString("fb"), fragLen = ints(o, "fragLen"), fragInterval = ints(o, "fragInterval"),
                fragMode = o.optString("fragMode"), sni = o.optString("sni"), alpn = strings(o, "alpn"),
                // Custom domain (P9): absent in older saves; forgotten together with the Worker when the UUID is lost.
                domainId = if (lost) "" else o.optString("domainId"), devHost = if (lost) "" else o.optString("devHost"),
                // Performance options (P16b): absent in older saves = off.
                keepalive = o.optInt("keepalive", 0), warm = o.optInt("warm", 0))
        }
    }
}

/** Clean IP list parsing. Accepts IPv4, IPv6 and [IPv6], each with an optional :port. Names are refused: the core's Go resolver cannot look them up on Android. */
object CfIps {
    private val v4 = Regex("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)$")

    fun split(text: String): List<String> =
        text.split(',', ' ', '\n', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun portOk(p: String?) = p == null || p.toIntOrNull()?.let { it in 1..65535 } == true

    // Only hex digits and colons reach InetAddress, so this never does a DNS lookup.
    private fun v6(h: String) = h.count { it == ':' } >= 2 && h.all { it == ':' || it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } &&
        runCatching { java.net.InetAddress.getByName(h) }.isSuccess

    fun valid(s: String): Boolean {
        if (s.startsWith("[")) {
            val e = s.indexOf(']')
            if (e < 0) return false
            val rest = s.substring(e + 1)
            if (rest.isNotEmpty() && !rest.startsWith(":")) return false
            return v6(s.substring(1, e)) && portOk(rest.removePrefix(":").ifEmpty { null })
        }
        return when (s.count { it == ':' }) {
            0 -> v4.matches(s)
            1 -> v4.matches(s.substringBefore(':')) && portOk(s.substringAfter(':'))
            else -> v6(s)
        }
    }

    private val host = Regex("^([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z]{2,63}$")

    /** The ProxyIP exit: empty, an IP (no port: the Worker keeps the site's own port) or a hostname. */
    fun validExit(s: String): Boolean =
        s.isEmpty() || (s.length <= 253 && (v4.matches(s) || (!s.contains('[') && v6(s)) || host.matches(s)))

    fun good(text: String) = split(text).filter { valid(it) }
    fun bad(text: String) = split(text).filterNot { valid(it) }
}

// ───────────────────────── Settings section ─────────────────────────

/** The inside of the "Clubflare" group in Settings: the accounts, a way to add one, and the Cloudflare links. */
@Composable
fun CfSettings() {
    val accounts by CfStore.accounts.collectAsStateWithLifecycle()
    val active by CfStore.active.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<CfAccount?>(null) }
    var deploying by remember { mutableStateOf<String?>(null) }
    var deployError by remember { mutableStateOf<String?>(null) }
    // Update / delete / old-Worker search: the account name while one of them runs, plus what to show afterwards.
    var op by remember { mutableStateOf<String?>(null) }
    var opError by remember { mutableStateOf<String?>(null) }
    var updatedTo by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var confirmWorkerDelete by remember { mutableStateOf<CfAccount?>(null) }
    var oldScan by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest = remember { CfDeploy.bundledVersion(ctx) }
    val busy = deploying != null || op != null
    fun failText(e: Throwable) = e.message ?: e.javaClass.simpleName
    val deploy: (CfAccount) -> Unit = { a ->
        deploying = a.name; deployError = null; opError = null; updatedTo = null
        scope.launch {
            CfDeploy.deployWorker(ctx, a, null, null, a.workerOptions)
                .onSuccess { r -> CfStore.update(a.name) { it.copy(host = r.host, uuid = r.uuid, scriptName = r.script, workerVersion = r.workerVersion, domainId = "", devHost = "") } }
                .onFailure { deployError = failText(it) }
            deploying = null
        }
    }
    // Overwrites the same script with the same UUID: the saved host (and the person's config) stay valid, no new Worker is made.
    val update: (CfAccount) -> Unit = { a ->
        op = a.name; deployError = null; opError = null; updatedTo = null
        scope.launch {
            CfDeploy.deployWorker(ctx, a, a.script, a.uuid, a.workerOptions)
                .onSuccess { r ->
                    // host is kept as saved (a later custom domain must not be overwritten).
                    CfStore.update(a.name) { it.copy(scriptName = r.script, workerVersion = r.workerVersion) }
                    updatedTo = a.name to r.workerVersion
                }
                .onFailure { opError = failText(it) }
            op = null
        }
    }
    val removeWorker: (CfAccount) -> Unit = { a ->
        op = a.name; deployError = null; opError = null; updatedTo = null
        scope.launch {
            // A custom domain is detached first (best effort), so the script is not held by it.
            if (a.domainId.isNotEmpty()) CfDeploy.detachDomain(a, a.domainId)
            CfDeploy.deleteWorker(a, a.script)
                // The account stays; with no host the Deploy button comes back.
                .onSuccess { CfStore.update(a.name) { it.copy(host = "", uuid = "", scriptName = "", workerVersion = 0, domainId = "", devHost = "") } }
                .onFailure { opError = failText(it) }
            op = null
        }
    }
    val scan: (CfAccount) -> Unit = { a ->
        op = a.name; deployError = null; opError = null; updatedTo = null; oldScan = null
        // Never list a Worker that any account here still uses (same Cloudflare account, possibly saved under another name).
        val keep = CfStore.accounts.value.filter { it.accountId.equals(a.accountId, ignoreCase = true) }.map { it.script }.filter { it.isNotEmpty() }.toSet()
        scope.launch {
            CfDeploy.listOrphans(a, keep)
                .onSuccess { oldScan = a.name to it }
                .onFailure { opError = failText(it) }
            op = null
        }
    }
    val deleteOld: (CfAccount, List<String>) -> Unit = { a, names ->
        op = a.name; opError = null
        scope.launch {
            var failed: Throwable? = null
            for (n in names) {
                val r = CfDeploy.deleteWorker(a, n)
                if (r.isFailure) { failed = r.exceptionOrNull(); break }
            }
            failed?.let { opError = failText(it) }
            oldScan = null
            op = null
        }
    }

    // The add-account button is the first thing on this page.
    ActionRow(Ico.LOCK, stringResource(R.string.cf_add_account)) { adding = true }

    // P11: reach Cloudflare's API through the ECH gateway; suggested when an error looks like "cannot connect".
    CfEchRow(listOfNotNull(deployError, opError))

    if (accounts.isEmpty()) {
        Hint(stringResource(R.string.cf_intro))
        CfLinks()
    } else {
        accounts.forEach { a ->
            CfAccountItem(a, a.name == active, deploying == a.name, { CfStore.setActive(a.name) }, { deploy(a) }, { confirmRemove = a })
        }
        deployError?.let { Hint(stringResource(R.string.cf_deploy_failed, it), error = true) }
        accounts.firstOrNull { it.name == active }?.let { a ->
            // key(name): the text box restarts when another account becomes the active one.
            key(a.name) {
                var ips by remember { mutableStateOf(a.cleanIps.joinToString(", ")) }
                var results by remember { mutableStateOf<List<CfIpResult>?>(null) }
                var testing by remember { mutableStateOf(false) }
                val bad = CfIps.bad(ips)
                val good = CfIps.good(ips)
                TextRow(stringResource(R.string.cf_clean_ips), ips, "104.16.0.1, 104.17.0.1", isError = bad.isNotEmpty()) {
                    ips = it
                    results = null
                    // Only valid entries are saved: a typo never reaches the core.
                    CfStore.update(a.name) { acc -> acc.copy(cleanIps = CfIps.good(it)) }
                }
                if (bad.isNotEmpty()) Hint(stringResource(R.string.cf_ips_invalid, bad.joinToString(", ")), error = true)

                // Test button: a real TLS + WebSocket handshake with the Worker through each IP (CfIpTest).
                ActionRow(
                    Ico.BOLT, stringResource(if (testing) R.string.cf_testing else R.string.cf_test_ips),
                    enabled = !testing && a.host.isNotEmpty() && good.isNotEmpty()
                ) {
                    testing = true; results = null
                    scope.launch {
                        results = CfIpTest.run(a.host, good)
                        testing = false
                    }
                }
                if (a.host.isEmpty()) Hint(stringResource(R.string.cf_test_need_deploy))
                else if (good.isEmpty()) Hint(stringResource(R.string.cf_test_no_ips))
                else if (results == null) Hint(stringResource(R.string.cf_test_note))
                results?.let { rs ->
                    rs.forEach { r -> Hint(cfResultText(r), error = !r.ok) }
                    val working = rs.filter { it.ok }.sortedBy { it.ms }
                    Hint(stringResource(R.string.cf_test_summary, working.size, rs.size), error = working.isEmpty())
                    // P23: one line on the likely cause (and what to try) when nothing works.
                    cfDiagnosisText(CfDiagnose.of(rs), a.domainId.isNotEmpty())?.let { Hint(it, error = true) }
                    // Offered only when it would change something: drop the dead IPs and/or put the fastest first.
                    if (working.isNotEmpty() && working.map { it.entry } != good) {
                        ActionRow(Ico.CHECK, stringResource(R.string.cf_test_keep)) {
                            val keep = working.map { it.entry }
                            ips = keep.joinToString(", ")
                            CfStore.update(a.name) { acc -> acc.copy(cleanIps = keep) }
                            results = null
                        }
                    }
                }

                // P19: scan Cloudflare's official ranges and add the fastest IPs to the list above.
                CfScanSection(a.host) { found ->
                    val merged = cfMergeIps(found, good)
                    ips = merged.joinToString(", ")
                    results = null
                    CfStore.update(a.name) { acc -> acc.copy(cleanIps = merged) }
                }
            }
            Hint(stringResource(R.string.cf_clean_ips_note))
            SwitchRow(stringResource(R.string.cf_fragment), a.fragment) { v -> CfStore.update(a.name) { acc -> acc.copy(fragment = v) } }
            Hint(stringResource(R.string.cf_fragment_note))
            key(a.name) {
                var exit by remember { mutableStateOf(a.proxyIp) }
                val ok = CfIps.validExit(exit.trim())
                TextRow(stringResource(R.string.cf_exit), exit, "proxy.example.com", isError = !ok) {
                    exit = it
                    // An invalid value is not saved: the last good one stays.
                    if (CfIps.validExit(it.trim())) CfStore.update(a.name) { acc -> acc.copy(proxyIp = it.trim()) }
                }
                if (!ok) Hint(stringResource(R.string.cf_exit_invalid), error = true)
            }
            Hint(stringResource(R.string.cf_exit_note))
            // P20b: fragment tuning, Worker ProxyIPs / cover site, advanced TLS (CfTuneUi.kt).
            CfTuneSection(a)

            // Worker management: update in place, delete, and find Workers left over by older deploys.
            if (a.host.isNotEmpty()) {
                if (a.script.isEmpty()) {
                    Hint(stringResource(R.string.cf_worker_unknown))
                } else {
                    val outdated = a.workerVersion < latest
                    val ver = if (a.workerVersion == 0) "?" else a.workerVersion.toString()
                    if (outdated) Hint(stringResource(R.string.cf_worker_outdated, ver, latest.toString()))
                    else Hint(stringResource(R.string.cf_worker_current, ver))
                    ActionRow(
                        Ico.REFRESH, stringResource(if (op == a.name) R.string.cf_updating else R.string.cf_update_worker),
                        enabled = !busy && a.uuid.isNotEmpty()
                    ) { update(a) }
                    updatedTo?.takeIf { it.first == a.name }?.let { Hint(stringResource(R.string.cf_updated, it.second)) }
                    // P9: custom domain for when workers.dev is blocked.
                    CfDomainSection(a, busy)
                    ActionRow(Ico.TRASH, stringResource(R.string.cf_delete_worker), enabled = !busy, danger = true) { confirmWorkerDelete = a }
                }
            }
            // P8: today's request count against the free plan's daily limit (needs Account Analytics: Read on the token).
            if (a.host.isNotEmpty()) CfUsageSection(a)
            if (cfScanSafe(a)) {
                ActionRow(Ico.LOGS, stringResource(R.string.cf_find_old), enabled = !busy) { scan(a) }
                Hint(stringResource(R.string.cf_old_note))
                oldScan?.takeIf { it.first == a.name && it.second.isEmpty() }?.let { Hint(stringResource(R.string.cf_old_none)) }
            }
            opError?.let { Hint(stringResource(R.string.cf_op_failed, it), error = true) }
            Hint(stringResource(R.string.cf_apply_note))
        }
    }
    Hint(stringResource(R.string.cf_engine_note))
    CfBackupSection()

    if (adding) CfAddDialog { adding = false }
    confirmWorkerDelete?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmWorkerDelete = null },
            title = { Text(stringResource(R.string.cf_delete_worker_title, a.name)) },
            text = { Text(stringResource(R.string.cf_delete_worker_text, a.script)) },
            confirmButton = { TextButton({ confirmWorkerDelete = null; removeWorker(a) }) { Text(stringResource(R.string.cf_delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmWorkerDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    oldScan?.let { (accName, names) ->
        val a = accounts.firstOrNull { it.name == accName }
        if (a != null && names.isNotEmpty()) {
            AlertDialog(
                onDismissRequest = { oldScan = null },
                title = { Text(stringResource(R.string.cf_old_title, names.size)) },
                text = { Text(stringResource(R.string.cf_old_text, names.joinToString("\n"))) },
                confirmButton = { TextButton({ deleteOld(a, names) }) { Text(stringResource(R.string.cf_delete), color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton({ oldScan = null }) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
    confirmRemove?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text(stringResource(R.string.cf_remove_title, a.name)) },
            text = { Text(stringResource(R.string.cf_remove_text)) },
            confirmButton = { TextButton({ CfStore.remove(a.name); confirmRemove = null }) { Text(stringResource(R.string.cf_remove), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmRemove = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** One line of the test result, in the person's language. */
@Composable
private fun cfResultText(r: CfIpResult): String = when (r.kind) {
    CfTestKind.OK -> stringResource(R.string.cf_test_ok, r.entry, r.ms)
    CfTestKind.TIMEOUT -> stringResource(R.string.cf_t_timeout, r.entry)
    CfTestKind.UNREACHABLE -> stringResource(R.string.cf_t_unreachable, r.entry)
    CfTestKind.TLS -> stringResource(R.string.cf_t_tls, r.entry)
    CfTestKind.NOT_WORKER -> stringResource(R.string.cf_t_notworker, r.entry, r.status)
    CfTestKind.OTHER -> stringResource(R.string.cf_t_other, r.entry)
}

/** The advice for a failed run (null when nothing is wrong). [customDomain]: the Worker is reached through the person's own domain, not workers.dev. */
@Composable
private fun cfDiagnosisText(d: CfDiagnosis, customDomain: Boolean): String? = when (d) {
    CfDiagnosis.NONE, CfDiagnosis.OK, CfDiagnosis.SOME_OK -> null
    CfDiagnosis.NOT_DEPLOYED -> stringResource(R.string.cf_diag_notdeployed)
    CfDiagnosis.FILTERED -> stringResource(if (customDomain) R.string.cf_diag_filtered_domain else R.string.cf_diag_filtered)
    CfDiagnosis.UNREACHABLE -> stringResource(R.string.cf_diag_unreachable)
    CfDiagnosis.MIXED -> stringResource(R.string.cf_diag_mixed)
}

@Composable
private fun CfAccountItem(a: CfAccount, selected: Boolean, busy: Boolean, onSelect: () -> Unit, onDeploy: () -> Unit, onDelete: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (selected) c.primary.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onSelect).padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(a.name, fontWeight = FontWeight.SemiBold, color = if (selected) c.primary else c.onSurface)
            Text(
                a.host.ifEmpty { stringResource(R.string.cf_not_deployed) },
                fontSize = 12.sp, color = c.onSurfaceVariant, fontFamily = FontFamily.Monospace
            )
        }
        if (a.host.isEmpty()) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp).padding(end = 2.dp), strokeWidth = 2.dp)
            else TextButton(onDeploy) { Text(stringResource(R.string.cf_deploy)) }
        }
        if (selected) Icon8(Ico.CHECK, c.primary, 18.dp, strokeW = 2.6f)
        IconBtn(Ico.TRASH, onDelete)
    }
}

// ───────────────────────── Add account ─────────────────────────

@Composable
internal fun CfAddDialog(onClose: () -> Unit) {
    var name by rememberSaveable {
        mutableStateOf(generateSequence(1) { it + 1 }.map { if (it == 1) "home" else "home$it" }.first { n -> CfStore.accounts.value.none { it.name == n } })
    }
    var accountId by rememberSaveable { mutableStateOf("") }
    var token by remember { mutableStateOf("") }  // not saveable: keep the secret out of saved instance state
    // P23: the Account ID is optional. Empty, it is found from the token (GET /accounts): the only account is used,
    // several are offered to pick from, none or a refusal shows the reason and the person pastes the ID as before.
    var looking by remember { mutableStateOf(false) }
    var lookupError by remember { mutableStateOf<String?>(null) }
    var choices by remember { mutableStateOf<List<CfAccountInfo>>(emptyList()) }
    var foundName by remember { mutableStateOf<String?>(null) }  // name of the account the ID was found for
    var autoId by remember { mutableStateOf(false) }  // the ID was filled in by the lookup, not typed
    val scope = rememberCoroutineScope()
    val noAccount = stringResource(R.string.cf_acc_none)
    val taken = CfStore.accounts.value.any { it.name == name }
    val nameOk = name.isEmpty() || (CfStore.validName(name) && !taken)
    val idOk = accountId.isEmpty() || CfStore.validAccountId(accountId.trim())
    val tokenOk = token.trim().length >= 20
    // A typed (valid) Account ID needs no lookup, so Save never waits for one; only an empty ID needs the lookup to finish.
    val canSave = name.isNotEmpty() && nameOk && idOk && tokenOk && (accountId.trim().isNotEmpty() || !looking)
    var lookupJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    /** Looks the account up from the token; with [save] a single hit is saved at once. */
    fun lookup(save: Boolean) {
        looking = true; lookupError = null; choices = emptyList(); foundName = null
        lookupJob?.cancel()
        lookupJob = scope.launch {
            CfDeploy.listAccounts(token.trim())
                .onSuccess { list ->
                    // The person typed an ID meanwhile: keep theirs.
                    if (!save && accountId.isNotEmpty() && !autoId) return@onSuccess
                    when (list.size) {
                        0 -> lookupError = noAccount
                        1 -> {
                            accountId = list[0].id; autoId = true; foundName = list[0].name
                            if (save) { CfStore.put(CfAccount(name, list[0].id, token.trim())); onClose() }
                        }
                        else -> choices = list
                    }
                }
                .onFailure { if (accountId.isEmpty() || save) lookupError = it.message.orEmpty().ifEmpty { noAccount } }
            looking = false
        }
    }

    // Once the token looks complete, the account is looked up without a button press.
    LaunchedEffect(token) {
        if (tokenOk && accountId.isEmpty()) {
            kotlinx.coroutines.delay(700)
            lookup(false)
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.cf_add_account)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.cf_steps), style = MaterialTheme.typography.bodySmall)
                CfLinks()
                TextRow(stringResource(R.string.cf_acc_name), name, "home", isError = !nameOk) { name = it.trim() }
                if (!nameOk) Hint(stringResource(if (taken) R.string.cf_name_taken else R.string.cf_name_invalid), error = true)
                TextRow(stringResource(R.string.cf_acc_token), token, "", password = true) {
                    token = it.trim(); lookupError = null
                    if (autoId) { accountId = ""; autoId = false; foundName = null }
                }
                Hint(stringResource(R.string.cf_token_note))
                // The ID is found from the token by itself (a moment after the token is pasted). It can also be typed or pasted here.
                TextRow(stringResource(R.string.cf_acc_id), accountId, stringResource(R.string.cf_acc_id_auto), isError = !idOk) {
                    accountId = it.trim(); autoId = false; foundName = null; choices = emptyList(); lookupError = null
                    lookupJob?.cancel(); looking = false  // a typed ID replaces the automatic lookup
                }
                if (!idOk) Hint(stringResource(R.string.cf_id_invalid), error = true)
                when {
                    looking -> Hint(stringResource(R.string.cf_acc_finding))
                    lookupError != null -> Hint(stringResource(R.string.cf_acc_manual, lookupError.orEmpty()), error = true)
                    foundName != null -> Hint(stringResource(R.string.cf_acc_found, foundName.orEmpty()))
                    accountId.isEmpty() -> Hint(stringResource(R.string.cf_id_optional))
                }
                ActionRow(Ico.GLOBE, stringResource(R.string.cf_acc_find), enabled = tokenOk && !looking) { accountId = ""; autoId = false; lookup(false) }
                if (choices.isNotEmpty()) {
                    Hint(stringResource(R.string.cf_acc_pick))
                    choices.forEach { c ->
                        ActionRow(Ico.CHECK, "${c.name} · ${c.id.take(6)}…") { accountId = c.id; choices = emptyList() }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = canSave, onClick = {
                if (accountId.trim().isEmpty()) lookup(true)
                else { CfStore.put(CfAccount(name, accountId.trim(), token.trim())); onClose() }
            }) { Text(stringResource(R.string.cf_save)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Cloudflare pages the person needs: sign up, the account ID, and the API token (link pre-selects only "Workers Scripts: Edit"). */
@Composable
fun CfLinks() {
    val uri = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CfUrlButton(stringResource(R.string.cf_link_signup), "dash.cloudflare.com/sign-up") { uri.openUri(CF_SIGNUP_URL) }
        CfUrlButton(stringResource(R.string.cf_link_dash), "dash.cloudflare.com") { uri.openUri(CF_DASH_URL) }
        CfUrlButton(stringResource(R.string.cf_link_token), "dash.cloudflare.com/profile/api-tokens") { uri.openUri(cfTokenCreationUrl()) }
    }
}

@Composable
private fun CfUrlButton(title: String, host: String, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceContainerHigh)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(c.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon8(Ico.GLOBE, c.primary, 20.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(host, fontSize = 11.sp, color = c.onSurfaceVariant, fontFamily = FontFamily.Monospace)
        }
        Icon8(Ico.CHEVRON, c.onSurfaceVariant, 20.dp, Modifier.rotate(-90f))
    }
}
