package app.vpn8

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.UUID

/**
 * Part 3 of the Clubflare integration: uploads the Worker to the person's own Cloudflare account.
 * Same steps as deploy.go in the core (kept in the app so no core process is needed for it).
 * The Worker source is assets/clubflare-worker.js, a copy of worker.js from the Clubflare repo: keep them in sync.
 */
object CfDeploy {
    private const val API = "https://api.cloudflare.com/client/v4/accounts/"

    /** Returns the account with host and uuid filled in, or a failure with a readable message. */
    suspend fun run(ctx: Context, a: CfAccount): Result<CfAccount> = withContext(Dispatchers.IO) {
        runCatching {
            val worker = ctx.assets.open("clubflare-worker.js").use { it.readBytes() }
            val script = "cf-" + ByteArray(4).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val uuid = UUID.randomUUID().toString()
            val base = API + a.accountId

            val sub = JSONObject(call("GET", "$base/workers/subdomain", a.apiToken, null, null)).optString("subdomain")
            if (sub.isEmpty()) error("This account has no workers.dev subdomain yet. Open Workers in the Cloudflare dashboard once.")

            val boundary = "----cf" + System.nanoTime()
            val meta = JSONObject()
                .put("main_module", "worker.js").put("compatibility_date", "2026-01-01")
                .put("bindings", JSONArray().put(JSONObject().put("type", "secret_text").put("name", "UUID").put("text", uuid)))
            val head = "--$boundary\r\nContent-Disposition: form-data; name=\"metadata\"\r\n\r\n$meta\r\n" +
                "--$boundary\r\nContent-Disposition: form-data; name=\"worker.js\"; filename=\"worker.js\"\r\n" +
                "Content-Type: application/javascript+module\r\n\r\n"
            val body = head.toByteArray() + worker + "\r\n--$boundary--\r\n".toByteArray()
            call("PUT", "$base/workers/scripts/$script", a.apiToken, "multipart/form-data; boundary=$boundary", body)
            call("POST", "$base/workers/scripts/$script/subdomain", a.apiToken, "application/json", """{"enabled":true}""".toByteArray())

            a.copy(host = "$script.$sub.workers.dev", uuid = uuid)
        }
    }

    /** One Cloudflare API call; returns the "result" object as text. Throws with Cloudflare's own message on failure. */
    private fun call(method: String, url: String, token: String, type: String?, body: ByteArray?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 30_000; c.readTimeout = 30_000
            c.setRequestProperty("Authorization", "Bearer $token")
            if (type != null) c.setRequestProperty("Content-Type", type)
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body) } }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } ?: ""
            val j = runCatching { JSONObject(text) }.getOrNull()
            if (j == null || !j.optBoolean("success")) {
                val msg = j?.optJSONArray("errors")?.optJSONObject(0)?.optString("message").orEmpty()
                error("Cloudflare $code" + if (msg.isNotEmpty()) ": $msg" else "")
            }
            return j.optJSONObject("result")?.toString() ?: "{}"
        } finally {
            c.disconnect()
        }
    }
}
