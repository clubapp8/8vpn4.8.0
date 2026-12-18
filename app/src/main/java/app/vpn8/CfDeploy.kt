package app.vpn8

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** A failed Cloudflare API call: keeps the step, HTTP status and Cloudflare's own error code so the person can see what went wrong. */
class CfApiException(val step: String, val status: Int, val code: Int, val msg: String) :
    Exception(buildString {
        append("$step: Cloudflare $status")
        if (code != 0) append(" (code $code)")
        if (msg.isNotEmpty()) append(": $msg")
    }) {
    val isAuth get() = status == 401 || status == 403
}

/**
 * Optional Worker settings, written to the Worker's ENV text binding (read by settings() in clubflare-worker.js,
 * WORKER_VERSION >= 4). Both empty = no ENV binding at all, exactly like Workers deployed before ENV existed.
 * Same rules as workerOptions in deploy.go.
 *
 * [pips]: fallback exits (host name or IP, no port or scheme); one is chosen at random per connection.
 * [fb]: cover site; non-WebSocket requests are proxied to this http(s) URL.
 */
data class CfWorkerOptions(val pips: List<String> = emptyList(), val fb: String = "") {
    /** Trims, drops blanks and duplicates, and rejects anything the Worker would silently ignore. */
    fun clean(): CfWorkerOptions {
        val out = LinkedHashMap<String, String>()
        for (raw in pips) {
            val p = raw.trim()
            if (p.isEmpty() || p.lowercase() in out) continue
            require(p.length <= 253 && (isIpLiteral(p) || hostRe.matches(p))) {
                "Invalid ProxyIP \"$p\": use a host name or an IP address without port or scheme."
            }
            out[p.lowercase()] = p
        }
        require(out.size <= MAX_PIPS) { "At most $MAX_PIPS ProxyIPs are allowed." }
        val f = fb.trim()
        if (f.isNotEmpty()) {
            require(f.length <= MAX_FB) { "The cover site URL is too long." }
            val u = runCatching { URI(f) }.getOrNull()
            require(u != null && (u.scheme == "http" || u.scheme == "https") && !u.host.isNullOrEmpty()) {
                "The cover site must be a full http:// or https:// URL."
            }
            require(u.userInfo == null) { "The cover site URL must not contain a user name or password." }
        }
        return CfWorkerOptions(out.values.toList(), f)
    }

    /** Value of the ENV binding, or null when there is nothing to set. The UUID is not repeated: it stays in its own secret binding. */
    fun envJson(): String? {
        if (pips.isEmpty() && fb.isEmpty()) return null
        val o = JSONObject().put("v", 1).put("pips", JSONArray(pips))
        if (fb.isNotEmpty()) o.put("fb", fb)
        return o.toString()
    }

    companion object {
        private const val MAX_PIPS = 16
        private const val MAX_FB = 512
        val hostRe = Regex("^[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$")
        val v4Re = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
        val v6Re = Regex("^[0-9A-Fa-f:.]+$")

        // Only literals are parsed (never a DNS lookup): IPv4 by regex, IPv6 only when it has ':' and hex/./: characters.
        fun isIpLiteral(s: String): Boolean {
            v4Re.matchEntire(s)?.let { m -> return m.groupValues.drop(1).all { it.toInt() <= 255 } }
            return ':' in s && v6Re.matches(s) && runCatching { InetAddress.getByName(s) }.isSuccess
        }
    }
}

/** One Cloudflare account an API token can use (see [CfDeploy.listAccounts]). */
data class CfAccountInfo(val id: String, val name: String)

/**
 * Part 3 of the Clubflare integration: uploads (and since P6b updates/deletes) the Worker on the person's own Cloudflare account.
 * Same steps and same checks as deploy.go in the core (kept in the app so no core process is needed for it).
 * The Worker source is assets/clubflare-worker.js, a copy of worker.js from the Clubflare repo: keep them in sync.
 */
object CfDeploy {
    private const val API = "https://api.cloudflare.com/client/v4"
    private val tokenChars = Regex("[^A-Za-z0-9_-]")
    private val globalKey = Regex("^[0-9a-f]{37}$")
    private val accountIdRe = Regex("^[0-9a-f]{32}$")

    /**
     * Cleans a pasted API token. Cloudflare only accepts [A-Za-z0-9_-] in a Bearer token, so hidden characters,
     * quotes, spaces and line breaks (a long token copied over two lines) are dropped. For a pasted
     * `curl ... "Authorization: Bearer <token>"` command only the part after "Bearer" is used.
     * Throws for an empty value, for a Global API Key (it cannot be used as a Bearer token) and for text that is too short.
     */
    fun normalizeToken(input: String): String {
        var t = input
        val i = t.lowercase().lastIndexOf("bearer")
        if (i >= 0) {
            t = t.substring(i + 6).trimStart()
            val q = t.indexOfFirst { it == '"' || it == '\'' }
            if (q > 0) t = t.substring(0, q)
        }
        t = tokenChars.replace(t, "")
        require(t.isNotEmpty()) { "The API token is empty." }
        require(!globalKey.matches(t)) { "This looks like the Global API Key. Create an API token instead (use the Create API token button; it needs Workers Scripts: Edit)." }
        require(t.length >= 30) { "That does not look like a Cloudflare API token. Copy the token itself." }
        return t
    }

    /** What a deploy produced. [updated] is true when an existing script was overwritten in place. */
    data class Deployed(val host: String, val uuid: String, val script: String, val workerVersion: Int, val updated: Boolean)

    // Only Workers made by this app (cf- + 8 hex) may be updated or deleted by name (same rule as deploy.go).
    private val scriptNameRe = Regex("^cf-[0-9a-f]{8}$")
    private val uuidRe = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)
    private val versionRe = Regex("WORKER_VERSION\\s*=\\s*(\\d+)")

    fun isOurScript(name: String) = scriptNameRe.matches(name)

    private fun workerBytes(ctx: Context) = ctx.assets.open("clubflare-worker.js").use { it.readBytes() }

    /** WORKER_VERSION inside the bundled Worker (0 if missing). Compare it with the version saved after a deploy to offer an update. */
    fun bundledVersion(ctx: Context): Int = runCatching { versionOf(workerBytes(ctx)) }.getOrDefault(0)

    private fun versionOf(js: ByteArray) = versionRe.find(js.decodeToString())?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /**
     * Cleans the token and returns (account, token). An empty Account ID is looked up from the token (its only account,
     * see [chooseAccount]); this blocks, so it runs inside the callers' IO context like every other call here.
     */
    private fun creds(accountId: String, apiToken: String): Pair<String, String> {
        require(apiToken.isNotEmpty()) { "The API token is required." }
        val token = normalizeToken(apiToken)
        val account = accountId.trim().ifEmpty { chooseAccount(accountsOf(token)) }
        require(accountIdRe.matches(account)) {
            "The Account ID must be 32 hex characters (Cloudflare dashboard > Workers & Pages > right side, Account ID)."
        }
        return account to token
    }

    /**
     * The accounts the token can use (GET /accounts), so the Account ID need not be copied by hand (same as listAccounts in
     * deploy.go). Entries without a valid 32-hex ID are dropped. A token without account-read access gets a pointer to what to add.
     */
    suspend fun listAccounts(apiToken: String): Result<List<CfAccountInfo>> = withContext(Dispatchers.IO) {
        runCatching { accountsOf(normalizeToken(apiToken)) }
    }

    private fun accountsOf(token: String): List<CfAccountInfo> {
        val arr = try {
            JSONArray(call("list accounts", "GET", "$API/accounts?per_page=50", token, null, null))
        } catch (e: CfApiException) {
            throw if (e.isAuth) {
                Exception("${e.message}. This token may not be allowed to list accounts: add Account > Account Settings > Read to it, or paste the Account ID (Cloudflare dashboard > Workers & Pages > right side).", e)
            } else e
        }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .map { CfAccountInfo(it.optString("id"), it.optString("name")) }
            .filter { accountIdRe.matches(it.id) }
    }

    /** The Account ID for a token given without one: its single account. None, or several (the message names them), means the person must give it. */
    fun chooseAccount(list: List<CfAccountInfo>): String = when (list.size) {
        0 -> throw IllegalArgumentException("This token can see no Cloudflare account: check its Account Resources, or paste the Account ID.")
        1 -> list[0].id
        else -> throw IllegalArgumentException(
            "This token can use several accounts, so the Account ID is required: " + list.joinToString("; ") { "${it.name} (${it.id})" }
        )
    }

    /** Adds the "what to do" explanation to a bare 401/403. */
    private inline fun <T> guarded(token: String, account: String, block: () -> T): T = try {
        block()
    } catch (e: CfApiException) {
        throw if (e.isAuth) Exception("${e.message}. ${explainAuth(token, account)}", e) else e
    }

    /** Returns the account with host and uuid filled in (always a brand-new Worker), or a failure with a readable message. */
    suspend fun run(ctx: Context, a: CfAccount): Result<CfAccount> =
        deployWorker(ctx, a, null, null, a.workerOptions).map { a.copy(host = it.host, uuid = it.uuid) }

    /**
     * Uploads the Worker. With [scriptName] == null a new Worker and a new UUID are made. With a [scriptName] (cf-xxxxxxxx)
     * and its existing [uuid] the same script is overwritten, so the saved host and UUID stay valid and no orphan is left.
     *
     * [opts] go into the optional ENV binding. Uploading replaces ALL bindings of the script, so an update must pass the
     * options again; with the default (empty) options no ENV binding is written and the Worker behaves like one made before ENV existed.
     */
    suspend fun deployWorker(
        ctx: Context, a: CfAccount, scriptName: String?, uuid: String?, opts: CfWorkerOptions = CfWorkerOptions(),
    ): Result<Deployed> = withContext(Dispatchers.IO) {
        runCatching {
            val (account, token) = creds(a.accountId, a.apiToken)
            val env = opts.clean().envJson()
            if (scriptName != null) {
                require(scriptNameRe.matches(scriptName)) { "The script name must look like cf-xxxxxxxx (a Worker made by this app)." }
                require(uuid != null && uuidRe.matches(uuid)) { "Updating a Worker needs its existing UUID." }
            }
            val updating = scriptName != null
            val script = scriptName ?: ("cf-" + hex(4))
            val id = if (updating) uuid!! else UUID.randomUUID().toString()
            val worker = workerBytes(ctx)
            val base = "$API/accounts/$account/workers"

            guarded(token, account) {
                // 1. The workers.dev subdomain. A new account has none (code 10007): register one like the dashboard does.
                var sub = try {
                    JSONObject(call("workers.dev subdomain", "GET", "$base/subdomain", token, null, null)).optString("subdomain")
                } catch (e: CfApiException) {
                    if (e.code != 10007) throw e
                    ""
                }
                if (sub.isEmpty()) {
                    val body = JSONObject().put("subdomain", "cf" + hex(5)).toString().toByteArray()
                    sub = JSONObject(call("register workers.dev subdomain", "PUT", "$base/subdomain", token, "application/json", body))
                        .optString("subdomain")
                    if (sub.isEmpty()) error("This account has no workers.dev subdomain yet. Open Workers once in the Cloudflare dashboard.")
                }

                // 2. Upload the script (PUT is an upsert, so the same call updates). The metadata part is JSON, with its own content type.
                val boundary = "----cf" + System.nanoTime()
                val meta = JSONObject()
                    .put("main_module", "worker.js")
                    .put("compatibility_date", LocalDate.now(ZoneOffset.UTC).toString())
                    .put("bindings", JSONArray().put(JSONObject().put("type", "secret_text").put("name", "UUID").put("text", id)).also { b ->
                        if (env != null) b.put(JSONObject().put("type", "plain_text").put("name", "ENV").put("text", env))
                    })
                val head = "--$boundary\r\nContent-Disposition: form-data; name=\"metadata\"\r\nContent-Type: application/json\r\n\r\n$meta\r\n" +
                    "--$boundary\r\nContent-Disposition: form-data; name=\"worker.js\"; filename=\"worker.js\"\r\n" +
                    "Content-Type: application/javascript+module\r\n\r\n"
                val body = head.toByteArray() + worker + "\r\n--$boundary--\r\n".toByteArray()
                call("upload Worker", "PUT", "$base/scripts/$script", token, "multipart/form-data; boundary=$boundary", body)

                // 3. Turn on the workers.dev address (idempotent).
                call("enable workers.dev", "POST", "$base/scripts/$script/subdomain", token, "application/json", """{"enabled":true}""".toByteArray())

                Deployed("$script.$sub.workers.dev", id, script, versionOf(worker), updating)
            }
        }
    }

    /** Deletes one Worker made by this app. A script that is already gone (404) counts as success. */
    suspend fun deleteWorker(a: CfAccount, name: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val (account, token) = creds(a.accountId, a.apiToken)
            require(scriptNameRe.matches(name)) { "Only Workers named cf-xxxxxxxx (made by this app) can be deleted." }
            guarded(token, account) {
                try {
                    call("delete Worker", "DELETE", "$API/accounts/$account/workers/scripts/$name", token, null, null)
                } catch (e: CfApiException) {
                    if (e.status != 404) throw e
                }
            }
            Unit
        }
    }

    data class DomainAttached(val hostname: String, val domainId: String)

    /** Message for a 401/403 while working with a zone: it is the token's Zone/DNS permission, not the Worker one. */
    private fun zoneAuth(e: CfApiException): Exception =
        Exception("${e.message}. The token needs Zone > Zone > Read and Zone > DNS > Edit for the domain's zone (and Account > Workers Scripts > Edit). Create a new token with the link below.", e)

    /**
     * P9: points a custom domain (a host name in a zone on this Cloudflare account) at the Worker, for when workers.dev is blocked.
     * Cloudflare creates the DNS record and the certificate itself. Needs the Worker's name (Deploy or Update first).
     */
    suspend fun attachDomain(a: CfAccount, hostname: String): Result<DomainAttached> = withContext(Dispatchers.IO) {
        runCatching {
            val (account, token) = creds(a.accountId, a.apiToken)
            val host = CfDomain.normalize(hostname)
            require(CfDomain.valid(host)) { "Enter a full host name such as vpn.example.com (not an IP address, not a workers.dev name)." }
            require(scriptNameRe.matches(a.script)) { "Deploy or update the Worker first: its name is not known." }
            try {
                var zoneId = ""
                var zoneName = ""
                for (cand in CfDomain.zoneCandidates(host)) {
                    val q = "name=${URLEncoder.encode(cand, "UTF-8")}&status=active&account.id=${URLEncoder.encode(account, "UTF-8")}"
                    val z = JSONArray(call("find zone", "GET", "$API/zones?$q", token, null, null)).optJSONObject(0) ?: continue
                    zoneId = z.optString("id"); zoneName = z.optString("name")
                    break
                }
                require(zoneId.isNotEmpty()) { "No active zone for $host on this Cloudflare account. Add the domain to Cloudflare first." }
                val body = JSONObject().put("hostname", host).put("service", a.script).put("environment", "production")
                    .put("zone_id", zoneId).put("zone_name", zoneName).toString().toByteArray()
                val r = JSONObject(call("attach domain", "PUT", "$API/accounts/$account/workers/domains", token, "application/json", body))
                DomainAttached(host, r.optString("id"))
            } catch (e: CfApiException) {
                throw if (e.isAuth) zoneAuth(e) else e
            }
        }
    }

    /** Detaches a custom domain. Already gone (404) counts as success. */
    suspend fun detachDomain(a: CfAccount, domainId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val (account, token) = creds(a.accountId, a.apiToken)
            require(CfDomain.idRe.matches(domainId)) { "Unknown domain id." }
            try {
                call("detach domain", "DELETE", "$API/accounts/$account/workers/domains/$domainId", token, null, null)
            } catch (e: CfApiException) {
                if (e.status != 404) throw if (e.isAuth) zoneAuth(e) else e
            }
            Unit
        }
    }

    /**
     * Lists this app's Workers (cf-xxxxxxxx) on the account except those in [keep]. Deletes nothing:
     * the UI shows the list and calls [deleteWorker] only for what the person confirms.
     */
    suspend fun listOrphans(a: CfAccount, keep: Set<String>): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val (account, token) = creds(a.accountId, a.apiToken)
            guarded(token, account) {
                val arr = JSONArray(call("list Workers", "GET", "$API/accounts/$account/workers/scripts", token, null, null))
                (0 until arr.length()).map { arr.optJSONObject(it)?.optString("id").orEmpty() }
                    .filter { scriptNameRe.matches(it) && it !in keep }
                    .sorted()
            }
        }
    }

    private fun hex(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /**
     * Turns a bare 401/403 into something the person can act on: asks Cloudflare whether the token itself is valid
     * (user tokens and account-owned tokens use different endpoints).
     */
    private fun explainAuth(token: String, account: String): String {
        fun status(path: String): String? = try {
            JSONObject(call("verify", "GET", "$API$path", token, null, null)).optString("status")
        } catch (_: Exception) {
            null
        }
        val st = status("/user/tokens/verify") ?: status("/accounts/" + URLEncoder.encode(account, "UTF-8") + "/tokens/verify")
        return when {
            st == null -> "Cloudflare does not accept this token for this account. Check that the token is complete and not deleted, and that the Account ID is the one the token was created for."
            st != "active" -> "The token is $st; create a new one."
            else -> "The token is valid but is not allowed to create Workers on this account. Edit it: Account > Workers Scripts > Edit, and Account Resources must include this exact account (the Account ID must be the 32-character ID of that account, not a Zone ID)."
        }
    }

    /** One Cloudflare API call; returns the "result" (object or array) as text, "{}" when there is none. Throws [CfApiException] with Cloudflare's own message on failure. */
    private fun call(step: String, method: String, url: String, token: String, type: String?, body: ByteArray?): String {
        // Like BPB VPN's CloudflareClient: two routes, the second only after the first could not REACH Cloudflare (blocked, timed out,
        // reset, 502-504). Any other answer, even an error such as 401, ends it. Direct has a short connect timeout (8 s) so a blocked
        // api.cloudflare.com costs seconds, not minutes; the ECH gateway (no DNS, fixed edge IP) then does the work.
        // With the ECH switch on the gateway goes first. Uploads and the other calls are idempotent, so a second try is safe.
        val routes = if (CfEch.enabled.value) listOf(true, false) else listOf(false, true)
        var first: Exception? = null
        for (viaGateway in routes) {
            try {
                return callOnce(step, method, url, token, type, body, viaGateway)
            } catch (e: Exception) {
                // A real answer from Cloudflare (401, 10007 ...) ends it. Everything else (blocked, timed out, reset, 502-504, or the
                // gateway not starting) tries the other route, and the first error is the one shown if both fail.
                if (e is CfApiException && e.status !in 502..504) throw e
                if (first == null) first = e
            }
        }
        throw first!!
    }

    private fun callOnce(step: String, method: String, url: String, token: String, type: String?, body: ByteArray?, viaGateway: Boolean): String {
        // P11: the local gateway's address (started on demand) or the URL unchanged.
        val c = URL(if (viaGateway) CfEch.route(url, force = true) else url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            // Direct: fail fast when blocked. Gateway: the local hop is instant, the TLS to Cloudflare inside it may take a few seconds.
            c.connectTimeout = if (viaGateway) 10_000 else 8_000
            c.readTimeout = 40_000
            c.setRequestProperty("Authorization", "Bearer $token")
            if (type != null) c.setRequestProperty("Content-Type", type)
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body) } }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } ?: ""
            val j = runCatching { JSONObject(text) }.getOrNull()
            if (j != null && j.optBoolean("success")) return j.opt("result").let { if (it is JSONObject || it is JSONArray) it.toString() else "{}" }
            if (j == null && code in 200..299 && text.isBlank()) return "{}"  // some endpoints answer 2xx with an empty body
            val first = j?.optJSONArray("errors")?.optJSONObject(0)
            throw CfApiException(step, code, first?.optInt("code") ?: 0, first?.optString("message").orEmpty())
        } finally {
            c.disconnect()
        }
    }
}
