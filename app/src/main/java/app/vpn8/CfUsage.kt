package app.vpn8

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The token has no "Account Analytics: Read" (or the account is not reachable with it). The UI shows a how-to instead of the raw message. */
class CfUsageDenied(message: String) : Exception(message)

/**
 * P8: how many Worker requests the Cloudflare account has used today (UTC day, which is when the free plan's daily counter resets).
 * One GraphQL call to the Analytics API; needs the token permission Account > Account Analytics > Read.
 * The count is for the whole account (all Workers), because that is what the free plan's limit is measured on.
 */
object CfUsage {
    /** Requests per day on the Workers Free plan. A paid plan has no daily cap; the number is then only informational. */
    const val FREE_DAILY_LIMIT = 100_000
    const val WARN_AT = 0.8

    private const val ENDPOINT = "https://api.cloudflare.com/client/v4/graphql"
    private val accountIdRe = Regex("^[0-9a-f]{32}$")

    enum class Level { OK, NEAR, OVER }

    data class Usage(val requests: Long, val errors: Long)

    fun level(requests: Long, limit: Int = FREE_DAILY_LIMIT): Level = when {
        requests >= limit -> Level.OVER
        requests >= limit * WARN_AT -> Level.NEAR
        else -> Level.OK
    }

    /** Whole percent of [limit], capped at 999 so the text never explodes. */
    fun percent(requests: Long, limit: Int = FREE_DAILY_LIMIT): Int = (requests * 100 / limit).coerceIn(0, 999).toInt()

    /** Start of the current UTC day, as Cloudflare's Time scalar wants it: 2026-12-17T00:00:00Z. */
    fun dayStart(now: Instant): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'00:00:00'Z'").withZone(ZoneOffset.UTC).format(now)

    /** Thousands separators in the person's own locale. */
    fun fmt(n: Long, locale: Locale = Locale.getDefault()): String = NumberFormat.getIntegerInstance(locale).format(n)

    internal const val QUERY =
        "query(\$acc: string!, \$from: Time!, \$to: Time!) { viewer { accounts(filter: {accountTag: \$acc}) { " +
            "workersInvocationsAdaptive(limit: 10000, filter: {datetime_geq: \$from, datetime_leq: \$to}) { sum { requests errors } } } } }"

    internal fun requestBody(account: String, now: Instant): ByteArray =
        JSONObject().put("query", QUERY).put(
            "variables",
            JSONObject().put("acc", account).put("from", dayStart(now)).put("to", DateTimeFormatter.ISO_INSTANT.format(now.truncatedTo(ChronoUnit.SECONDS)))
        ).toString().toByteArray()

    /**
     * Reads the GraphQL answer. Throws [CfUsageDenied] when the account list is empty or the error says the token may not read analytics
     * (Cloudflare answers those with HTTP 200 and an "errors" array), and a plain exception for any other error.
     */
    internal fun parse(text: String): Usage {
        val j = runCatching { JSONObject(text) }.getOrElse { throw Exception("Unexpected answer from Cloudflare.") }
        val errs = j.optJSONArray("errors")
        if (errs != null && errs.length() > 0) {
            val m = errs.optJSONObject(0)?.optString("message").orEmpty()
            val low = m.lowercase()
            if ("authoriz" in low || "access" in low || "permission" in low || "forbidden" in low) throw CfUsageDenied(m)
            throw Exception(m.ifEmpty { "Cloudflare returned an error." })
        }
        val accounts = j.optJSONObject("data")?.optJSONObject("viewer")?.optJSONArray("accounts")
        if (accounts == null || accounts.length() == 0) throw CfUsageDenied("No analytics for this account.")
        val rows = accounts.optJSONObject(0)?.optJSONArray("workersInvocationsAdaptive")
        var req = 0L
        var err = 0L
        if (rows != null) for (i in 0 until rows.length()) {
            val s = rows.optJSONObject(i)?.optJSONObject("sum") ?: continue
            req += s.optLong("requests")
            err += s.optLong("errors")
        }
        return Usage(req, err)
    }

    suspend fun today(a: CfAccount, now: Instant = Instant.now()): Result<Usage> = withContext(Dispatchers.IO) {
        runCatching {
            val account = a.accountId.trim()
            require(accountIdRe.matches(account)) { "The Account ID must be 32 hex characters." }
            val token = CfDeploy.normalizeToken(a.apiToken)
            require(token.isNotEmpty()) { "The API token is required." }
            // Same two routes as CfDeploy.call: the second only when the first could not reach Cloudflare (blocked, timed out,
            // reset, 502-504). With the ECH switch on the gateway goes first. The query only reads, so a second try is safe.
            val routes = if (CfEch.enabled.value) listOf(true, false) else listOf(false, true)
            val body = requestBody(account, now)
            var firstError: Exception? = null
            for (viaGateway in routes) {
                try {
                    return@runCatching once(token, body, viaGateway)
                } catch (e: CfUsageDenied) {
                    throw e
                } catch (e: Final) {
                    throw e
                } catch (e: Exception) {
                    if (firstError == null) firstError = e
                }
            }
            throw firstError!!
        }
    }

    private class Unreachable(msg: String) : java.io.IOException(msg)
    /** A real answer from Cloudflare that is not worth a second route. */
    private class Final(msg: String) : Exception(msg)

    private fun once(token: String, body: ByteArray, viaGateway: Boolean): Usage {
        val c = URL(if (viaGateway) CfEch.route(ENDPOINT, force = true) else ENDPOINT).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = if (viaGateway) 10_000 else 8_000
            c.readTimeout = 40_000
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", "application/json")
            c.doOutput = true
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            if (code == 401 || code == 403) throw CfUsageDenied("HTTP $code")
            if (code in 502..504) throw Unreachable("Cloudflare answered HTTP $code.")
            if (code !in 200..299) throw Final("Cloudflare answered HTTP $code.")
            return parse(text)
        } finally {
            c.disconnect()
        }
    }
}

/** "Check today's usage" button + result for the active account; shown once the Worker is deployed. */
@Composable
fun CfUsageSection(a: CfAccount) {
    key(a.name) {
        val scope = rememberCoroutineScope()
        var loading by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<Result<CfUsage.Usage>?>(null) }
        ActionRow(Ico.REFRESH, stringResource(if (loading) R.string.cf_usage_loading else R.string.cf_usage_check), enabled = !loading) {
            loading = true
            scope.launch {
                result = CfUsage.today(a)
                loading = false
            }
        }
        result?.let { r ->
            r.onSuccess { u ->
                val lvl = CfUsage.level(u.requests)
                Hint(
                    stringResource(
                        R.string.cf_usage_today, CfUsage.fmt(u.requests), CfUsage.fmt(CfUsage.FREE_DAILY_LIMIT.toLong()),
                        CfUsage.percent(u.requests), CfUsage.fmt(u.errors)
                    ),
                    error = lvl != CfUsage.Level.OK
                )
                when (lvl) {
                    CfUsage.Level.NEAR -> Hint(stringResource(R.string.cf_usage_near), error = true)
                    CfUsage.Level.OVER -> Hint(stringResource(R.string.cf_usage_over), error = true)
                    CfUsage.Level.OK -> {}
                }
            }
            r.onFailure { e ->
                if (e is CfUsageDenied) Hint(stringResource(R.string.cf_usage_denied), error = true)
                else Hint(stringResource(R.string.cf_op_failed, e.message ?: e.javaClass.simpleName), error = true)
            }
        }
        Hint(stringResource(R.string.cf_usage_note))
    }
}
