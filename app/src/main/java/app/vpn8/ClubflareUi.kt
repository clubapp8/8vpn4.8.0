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
)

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
            arr.put(JSONObject().put("name", it.name).put("accountId", it.accountId).put("apiToken", CfVault.seal(it.apiToken)).put("host", it.host).put("uuid", CfVault.seal(it.uuid)).put("cleanIps", JSONArray(it.cleanIps)).put("fragment", it.fragment).put("proxyIp", it.proxyIp))
        }
        prefs.edit().putString("accounts", arr.toString()).putString("active", _active.value).apply()
    }

    private fun parse(json: String): List<CfAccount> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            val rawToken = o.getString("apiToken")
            val rawUuid = o.optString("uuid")
            if (!CfVault.isSealed(rawToken) || !CfVault.isSealed(rawUuid)) migrate = true
            val uuid = CfVault.open(rawUuid)
            // A UUID that cannot be decrypted (the Keystore key is gone) is useless: forget the host too, so the Deploy button comes back.
            val host = if (rawUuid.isNotEmpty() && uuid.isEmpty()) "" else o.optString("host")
            CfAccount(o.getString("name"), o.getString("accountId"), CfVault.open(rawToken), host, uuid,
                o.optJSONArray("cleanIps")?.let { a -> (0 until a.length()).map { i -> a.getString(i) } } ?: emptyList(),
                fragment = o.optBoolean("fragment", true), proxyIp = o.optString("proxyIp"))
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
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val deploy: (CfAccount) -> Unit = { a ->
        deploying = a.name; deployError = null
        scope.launch {
            CfDeploy.run(ctx, a)
                .onSuccess { r -> CfStore.update(a.name) { it.copy(host = r.host, uuid = r.uuid) } }
                .onFailure { deployError = it.message ?: it.javaClass.simpleName }
            deploying = null
        }
    }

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
            Hint(stringResource(R.string.cf_apply_note))
        }
    }
    ActionRow(Ico.LOCK, stringResource(R.string.cf_add_account)) { adding = true }
    Hint(stringResource(R.string.cf_engine_note))

    if (adding) CfAddDialog { adding = false }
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
private fun CfAddDialog(onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var accountId by rememberSaveable { mutableStateOf("") }
    var token by remember { mutableStateOf("") }  // not saveable: keep the secret out of saved instance state
    val taken = CfStore.accounts.value.any { it.name == name }
    val nameOk = name.isEmpty() || (CfStore.validName(name) && !taken)
    val idOk = accountId.isEmpty() || CfStore.validAccountId(accountId.trim())
    val canSave = name.isNotEmpty() && nameOk && CfStore.validAccountId(accountId.trim()) && token.trim().length >= 20

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.cf_add_account)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.cf_steps), style = MaterialTheme.typography.bodySmall)
                CfLinks()
                TextRow(stringResource(R.string.cf_acc_name), name, "home", isError = !nameOk) { name = it.trim() }
                if (!nameOk) Hint(stringResource(if (taken) R.string.cf_name_taken else R.string.cf_name_invalid), error = true)
                TextRow(stringResource(R.string.cf_acc_id), accountId, "32 hex", isError = !idOk) { accountId = it.trim() }
                if (!idOk) Hint(stringResource(R.string.cf_id_invalid), error = true)
                TextRow(stringResource(R.string.cf_acc_token), token, "", password = true) { token = it.trim() }
                Hint(stringResource(R.string.cf_token_note))
            }
        },
        confirmButton = {
            TextButton(enabled = canSave, onClick = {
                CfStore.put(CfAccount(name, accountId.trim(), token.trim()))
                onClose()
            }) { Text(stringResource(R.string.cf_save)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Cloudflare pages the person needs: sign up, the account ID, and the API token (template "Edit Cloudflare Workers"). */
@Composable
fun CfLinks() {
    val uri = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CfUrlButton(stringResource(R.string.cf_link_signup), "dash.cloudflare.com/sign-up") { uri.openUri(CF_SIGNUP_URL) }
        CfUrlButton(stringResource(R.string.cf_link_dash), "dash.cloudflare.com") { uri.openUri(CF_DASH_URL) }
        CfUrlButton(stringResource(R.string.cf_link_token), "dash.cloudflare.com/profile/api-tokens") { uri.openUri(CF_TOKENS_URL) }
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
