package app.vpn8

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

// Clubflare on the Home screen: the same "add an account" path Firefox VPN has, without a trip to Settings.

/** Shown on Home when the Clubflare route is picked and no Cloudflare account exists yet (like the Firefox "you need an account" card). */
@Composable
fun CfNoAccountCard(onAdd: () -> Unit) {
    val c = MaterialTheme.colorScheme
    AppCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.cf_noacc_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = c.primary)
            Text(stringResource(R.string.cf_noacc_text), style = MaterialTheme.typography.bodyMedium)
            CfLinks()
            TonalPill(Ico.LOCK, stringResource(R.string.cf_add_account), onClick = onAdd)
        }
    }
}

/** Deploy button for the active account when its Worker does not exist yet (same call as Settings → Clubflare). */
@Composable
fun CfHomeDeploy(a: CfAccount) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    TonalPill(Ico.REFRESH, stringResource(if (busy) R.string.cf_updating else R.string.cf_deploy), enabled = !busy) {
        busy = true; error = null
        scope.launch {
            CfDeploy.deployWorker(ctx, a, null, null, a.workerOptions)
                .onSuccess { r ->
                    CfStore.update(a.name) {
                        it.copy(host = r.host, uuid = r.uuid, scriptName = r.script, workerVersion = r.workerVersion, domainId = "", devHost = "")
                    }
                }
                .onFailure { error = it.message ?: it.javaClass.simpleName }
            busy = false
        }
    }
    error?.let { Hint(it, error = true) }
}

/**
 * Home screen: the clean-IP scan first, and under it the manual clean-IP box. Both write to the same saved list
 * (CfStore) as Settings → Clubflare, so the two screens always agree.
 */
@Composable
fun CfHomeCleanIps(a: CfAccount, enabled: Boolean) {
    // key(name): the text box restarts when another account becomes the active one.
    key(a.name) {
        var ips by remember { mutableStateOf(a.cleanIps.joinToString(", ")) }
        val bad = CfIps.bad(ips)
        if (enabled) {
            CfScanSection(a.host) { found ->
                val merged = cfMergeIps(found, CfIps.good(ips))
                ips = merged.joinToString(", ")
                CfStore.update(a.name) { acc -> acc.copy(cleanIps = merged) }
            }
        }
        TextRow(stringResource(R.string.cf_clean_ips), ips, "104.16.0.1, 104.17.0.1", isError = bad.isNotEmpty()) {
            ips = it
            // Only valid entries are saved: a typo never reaches the core.
            CfStore.update(a.name) { acc -> acc.copy(cleanIps = CfIps.good(it)) }
        }
        if (bad.isNotEmpty()) Hint(stringResource(R.string.cf_ips_invalid, bad.joinToString(", ")), error = true)
    }
}
