package app.vpn8

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch

// P9: a custom domain for the Worker, for networks where *.workers.dev is blocked.
// CfDomain = plain Kotlin checks (JVM-tested); CfDomainSection = the screen part; the API calls are CfDeploy.attachDomain / detachDomain.

object CfDomain {
    /** Cloudflare's domain id (hex or UUID): letters, digits and dashes only, so it is safe inside a URL path. */
    val idRe = Regex("^[0-9A-Za-z-]{8,64}$")

    /** Trimmed, lower case, no trailing dot. */
    fun normalize(s: String): String = s.trim().trimEnd('.').lowercase()

    /** A full host name with at least one dot; not an IP address and not a workers.dev name (that one already exists). */
    fun valid(host: String): Boolean =
        host.length <= 253 && '.' in host && CfWorkerOptions.hostRe.matches(host) && !CfWorkerOptions.isIpLiteral(host) &&
            host != "workers.dev" && !host.endsWith(".workers.dev") && host.substringAfterLast('.').any { it.isLetter() }

    /**
     * Zone names worth asking Cloudflare about, longest first: "a.b.example.com" -> a.b.example.com, b.example.com, example.com.
     * (A zone can be a subdomain, so the longest match wins; the last label alone is never a zone.)
     */
    fun zoneCandidates(host: String): List<String> {
        val labels = host.split('.')
        return (0..labels.size - 2).map { labels.drop(it).joinToString(".") }
    }

    /** Permissions for the token that can attach a domain: the usual ones plus Zone > Zone > Read and Zone > DNS > Edit. */
    val tokenPerms = listOf("workers_scripts" to "edit", "account_analytics" to "read", "zone" to "read", "dns" to "edit")
}

/** Attach / detach a custom domain for the active account's Worker. Shown under the Worker update button. */
@Composable
fun CfDomainSection(a: CfAccount, busy: Boolean) {
    key(a.name) {
        val scope = rememberCoroutineScope()
        val uri = LocalUriHandler.current
        var working by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var input by remember { mutableStateOf("") }
        val off = busy || working

        if (a.domainId.isNotEmpty()) {
            Hint(stringResource(R.string.cf_domain_active, a.host))
            ActionRow(Ico.TRASH, stringResource(if (working) R.string.cf_updating else R.string.cf_domain_detach), enabled = !off) {
                working = true; error = null
                scope.launch {
                    CfDeploy.detachDomain(a, a.domainId)
                        // Back to the workers.dev name saved when the domain was attached.
                        .onSuccess { CfStore.update(a.name) { it.copy(host = it.devHost.ifEmpty { it.host }, domainId = "", devHost = "") } }
                        .onFailure { error = it.message ?: it.javaClass.simpleName }
                    working = false
                }
            }
        } else {
            val host = CfDomain.normalize(input)
            val ok = input.isBlank() || CfDomain.valid(host)
            TextRow(stringResource(R.string.cf_domain), input, "vpn.example.com", isError = !ok) { input = it }
            if (!ok) Hint(stringResource(R.string.cf_domain_invalid), error = true)
            ActionRow(Ico.GLOBE, stringResource(if (working) R.string.cf_updating else R.string.cf_domain_attach), enabled = !off && input.isNotBlank() && ok) {
                working = true; error = null
                scope.launch {
                    CfDeploy.attachDomain(a, host)
                        // The old workers.dev host is kept in devHost so Detach can restore it; clean IPs and the Worker stay the same.
                        .onSuccess { r -> CfStore.update(a.name) { it.copy(devHost = it.host, host = r.hostname, domainId = r.domainId) }; input = "" }
                        .onFailure { error = it.message ?: it.javaClass.simpleName }
                    working = false
                }
            }
            ActionRow(Ico.LOCK, stringResource(R.string.cf_domain_token), enabled = true) {
                uri.openUri(cfTokenCreationUrl("8vpn Clubflare domain", CfDomain.tokenPerms))
            }
        }
        error?.let { Hint(stringResource(R.string.cf_op_failed, it), error = true) }
        Hint(stringResource(R.string.cf_domain_note))
    }
}
