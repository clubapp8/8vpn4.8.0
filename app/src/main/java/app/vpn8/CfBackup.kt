package app.vpn8

import org.json.JSONArray
import org.json.JSONObject

/**
 * Backup and restore of the Clubflare accounts (like the Firefox VPN backup).
 *
 * The saved accounts are bound to this phone's Keystore (CfVault), so a file made from the stored form would be useless
 * on another device. The backup therefore holds the API token and the Worker UUID in clear text inside a JSON document,
 * and the file is meant to be protected with a password ([FxBackupCrypto], AES-256-GCM, same container as the Firefox backup).
 * Everything read back is validated and cleaned: a backup file is untrusted input.
 */
object CfBackup {
    const val FORMAT = "8vpn-clubflare"
    private const val VERSION = 1

    private val uuidRe = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val hostRe = Regex("^[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?$")
    private val tokenRe = Regex("^[A-Za-z0-9_-]{20,200}$")

    /** What a backup file holds, before anything is taken in. */
    class Peek(val accounts: List<CfAccount>, val active: String)

    /** A plain (unprotected) backup is a JSON document. Whatever else it is, it is not ours. */
    fun looksLikeBackup(b: ByteArray): Boolean = b.isNotEmpty() && b[0] == '{'.code.toByte()

    fun export(accounts: List<CfAccount>, active: String): ByteArray {
        val arr = JSONArray()
        accounts.forEach { a ->
            arr.put(
                JSONObject().put("name", a.name).put("accountId", a.accountId).put("apiToken", a.apiToken)
                    .put("host", a.host).put("uuid", a.uuid).put("cleanIps", JSONArray(a.cleanIps)).put("fragment", a.fragment)
                    .put("proxyIp", a.proxyIp).put("scriptName", a.scriptName).put("workerVersion", a.workerVersion)
                    .put("pips", JSONArray(a.pips)).put("fb", a.fb).put("fragLen", JSONArray(a.fragLen))
                    .put("fragInterval", JSONArray(a.fragInterval)).put("fragMode", a.fragMode).put("sni", a.sni)
                    .put("alpn", JSONArray(a.alpn)).put("domainId", a.domainId).put("devHost", a.devHost)
                    .put("keepalive", a.keepalive).put("warm", a.warm)
            )
        }
        return JSONObject().put("format", FORMAT).put("version", VERSION).put("active", active).put("accounts", arr)
            .toString().toByteArray(Charsets.UTF_8)
    }

    /** The accounts in the file (cleaned), or null when it is not a Clubflare backup or holds no usable account. */
    fun parse(bytes: ByteArray): Peek? {
        val j = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull() ?: return null
        if (j.optString("format") != FORMAT || j.optInt("version", 0) !in 1..VERSION) return null
        val arr = j.optJSONArray("accounts") ?: return null
        val seen = HashSet<String>()
        val list = (0 until minOf(arr.length(), 100)).mapNotNull { i ->
            arr.optJSONObject(i)?.let { clean(it) }
        }.filter { seen.add(it.name) }
        if (list.isEmpty()) return null
        return Peek(list, j.optString("active"))
    }

    private fun strings(o: JSONObject, k: String): List<String> =
        o.optJSONArray(k)?.let { a -> (0 until minOf(a.length(), 64)).map { i -> a.optString(i).trim() } } ?: emptyList()

    private fun pair(o: JSONObject, k: String, lo: Int, hi: Int): List<Int> {
        val a = o.optJSONArray(k) ?: return emptyList()
        if (a.length() != 2) return emptyList()
        val x = a.optInt(0, -1)
        val y = a.optInt(1, -1)
        return if (x in lo..hi && y in lo..hi) listOf(x, y) else emptyList()
    }

    /** One account from the file, with every field checked; null when the name, Account ID or token is unusable. */
    internal fun clean(o: JSONObject): CfAccount? {
        val name = o.optString("name")
        val id = o.optString("accountId").trim()
        val token = o.optString("apiToken").trim()
        if (!CfStore.validName(name) || !CfStore.validAccountId(id) || !tokenRe.matches(token)) return null

        // A Worker is only kept when the UUID is a real one: without it the host is useless (the Deploy button comes back).
        val uuid = o.optString("uuid").trim().takeIf { uuidRe.matches(it) }.orEmpty()
        val host = if (uuid.isEmpty()) "" else o.optString("host").trim().takeIf { hostRe.matches(it) }.orEmpty()
        val worker = uuid.isNotEmpty() && host.isNotEmpty()
        val script = if (worker) o.optString("scriptName").takeIf { it.isEmpty() || CfDeploy.isOurScript(it) }.orEmpty() else ""

        val ips = strings(o, "cleanIps").filter { CfIps.valid(it) }.distinct().take(CF_MAX_CLEAN_IPS)
        val opts = runCatching { CfWorkerOptions(strings(o, "pips"), o.optString("fb")).clean() }.getOrDefault(CfWorkerOptions())
        val mode = o.optString("fragMode").takeIf { it == "first" || it == "sni" }.orEmpty()
        val sni = o.optString("sni").trim().takeIf { CfTune.validSni(it) }.orEmpty()
        val alpn = strings(o, "alpn").filter { it.isNotEmpty() }.take(4).takeIf { it.isEmpty() || CfTune.validAlpn(it) }.orEmpty()
        val dev = o.optString("devHost").trim().takeIf { worker && hostRe.matches(it) }.orEmpty()
        return CfAccount(
            name = name, accountId = id, apiToken = token, host = host, uuid = uuid, cleanIps = ips,
            fragment = o.optBoolean("fragment", true),
            proxyIp = o.optString("proxyIp").trim().takeIf { CfIps.validExit(it) }.orEmpty(),
            scriptName = script, workerVersion = if (worker) o.optInt("workerVersion", 0).coerceAtLeast(0) else 0,
            pips = opts.pips, fb = opts.fb,
            fragLen = pair(o, "fragLen", 1, 1000), fragInterval = pair(o, "fragInterval", 0, 1000), fragMode = mode,
            sni = sni, alpn = alpn,
            domainId = if (worker) o.optString("domainId").take(64) else "", devHost = dev,
            keepalive = o.optInt("keepalive", 0).let { if (it == 0) 0 else it.coerceIn(5, 120) },
            warm = o.optInt("warm", 0).coerceIn(0, 2),
        )
    }
}
