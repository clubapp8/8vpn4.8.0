package app.vpn8

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Back up / restore of the Clubflare accounts, saved and opened with the system file dialogs (no storage permission). */
@Composable
fun CfBackupSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts by CfStore.accounts.collectAsStateWithLifecycle()
    val active by CfStore.active.collectAsStateWithLifecycle()

    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeError by remember { mutableStateOf(false) }
    var exportAsk by remember { mutableStateOf(false) }
    var exportPass by remember { mutableStateOf("") }
    var exportPass2 by remember { mutableStateOf("") }
    var pendingExport by remember { mutableStateOf<ByteArray?>(null) }
    var importLocked by remember { mutableStateOf<ByteArray?>(null) }
    var importPass by remember { mutableStateOf("") }
    var importPeek by remember { mutableStateOf<CfBackup.Peek?>(null) }

    fun say(text: String, error: Boolean = false) { notice = text; noticeError = error }

    val createLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pendingExport
        pendingExport = null
        if (uri != null && bytes != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } != null }.getOrDefault(false)
                }
                if (ok) say(ctx.getString(R.string.fx_backup_saved)) else say(ctx.getString(R.string.fx_backup_failed), error = true)
            }
        }
    }

    fun inspect(json: ByteArray) {
        val peek = CfBackup.parse(json)
        if (peek == null) say(ctx.getString(R.string.fx_backup_not_backup), error = true) else importPeek = peek
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                val bytes = withContext(Dispatchers.IO) {
                    runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                }
                if (bytes == null || bytes.isEmpty() || bytes.size > 2_000_000) {
                    say(ctx.getString(R.string.fx_backup_read_failed), error = true)
                } else if (FxBackupCrypto.isEncrypted(bytes)) {
                    importPass = ""
                    importLocked = bytes
                } else if (CfBackup.looksLikeBackup(bytes)) {
                    inspect(bytes)
                } else {
                    say(ctx.getString(R.string.fx_backup_not_backup), error = true)
                }
                busy = false
            }
        }
    }

    fun startExport() {
        val pw = exportPass
        exportPass = ""
        exportPass2 = ""
        busy = true
        scope.launch {
            val json = CfBackup.export(accounts, active)
            val data = if (pw.isEmpty()) json else withContext(Dispatchers.Default) { FxBackupCrypto.encrypt(json, pw) }
            val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            pendingExport = data
            busy = false
            createLauncher.launch("8VPN-clubflare-$day" + if (pw.isEmpty()) ".json" else ".8vbk")
        }
    }

    fun unlockImport() {
        val blob = importLocked ?: return
        val pw = importPass
        importPass = ""
        importLocked = null
        busy = true
        scope.launch {
            val json = withContext(Dispatchers.Default) { FxBackupCrypto.decrypt(blob, pw) }
            if (json == null) say(ctx.getString(R.string.fx_backup_wrong), error = true) else inspect(json)
            busy = false
        }
    }

    fun doImport(peek: CfBackup.Peek) {
        importPeek = null
        val before = CfStore.accounts.value.map { it.name }.toSet()
        val added = peek.accounts.count { it.name !in before }
        val updated = peek.accounts.size - added
        CfStore.restore(peek.accounts, peek.active)
        say(ctx.getString(R.string.fx_backup_imported, added, updated))
    }

    Hint(stringResource(R.string.cf_backup_note))
    ActionRow(Ico.DOWN, stringResource(R.string.fx_backup_save), enabled = !busy) {
        if (accounts.isEmpty()) say(ctx.getString(R.string.cf_backup_empty), error = true) else exportAsk = true
    }
    ActionRow(Ico.UP, stringResource(R.string.fx_backup_restore), enabled = !busy) { openLauncher.launch(arrayOf("*/*")) }
    notice?.let { Hint(it, error = noticeError) }

    if (exportAsk) {
        val match = exportPass == exportPass2
        val valid = exportPass.isEmpty() || (exportPass.length >= 6 && match)
        AlertDialog(
            onDismissRequest = { exportAsk = false; exportPass = ""; exportPass2 = "" },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.fx_backup_pass_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Hint(stringResource(R.string.fx_backup_pass_rule))
                    TextRow(stringResource(R.string.fx_password), exportPass, "", password = true) { exportPass = it }
                    TextRow(stringResource(R.string.fx_backup_pass2), exportPass2, "", password = true, isError = exportPass2.isNotEmpty() && !match) { exportPass2 = it }
                    if (exportPass.isEmpty()) Hint(stringResource(R.string.cf_backup_nopass_warn), error = true)
                }
            },
            confirmButton = { TextButton(enabled = valid, onClick = { exportAsk = false; startExport() }) { Text(stringResource(R.string.fx_backup_save)) } },
            dismissButton = { TextButton(onClick = { exportAsk = false; exportPass = ""; exportPass2 = "" }) { Text(stringResource(R.string.cancel)) } }
        )
    }

    if (importLocked != null) {
        AlertDialog(
            onDismissRequest = { importLocked = null; importPass = "" },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.fx_backup_locked_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Hint(stringResource(R.string.fx_backup_locked_text))
                    TextRow(stringResource(R.string.fx_password), importPass, "", password = true) { importPass = it }
                }
            },
            confirmButton = { TextButton(enabled = importPass.isNotEmpty(), onClick = { unlockImport() }) { Text(stringResource(R.string.confirm)) } },
            dismissButton = { TextButton(onClick = { importLocked = null; importPass = "" }) { Text(stringResource(R.string.cancel)) } }
        )
    }

    importPeek?.let { peek ->
        val existing = accounts.map { it.name }.toSet()
        AlertDialog(
            onDismissRequest = { importPeek = null },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.fx_backup_import_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.fx_backup_import_text, peek.accounts.size))
                    peek.accounts.forEach { a ->
                        Column {
                            Text(a.name, fontWeight = FontWeight.SemiBold)
                            Hint(stringResource(if (a.name in existing) R.string.fx_backup_update else R.string.fx_backup_new))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { doImport(peek) }) { Text(stringResource(R.string.fx_backup_import_confirm)) } },
            dismissButton = { TextButton(onClick = { importPeek = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}
