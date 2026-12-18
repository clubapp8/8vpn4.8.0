package app.vpn8

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * P11: reach Cloudflare's API through the core's ECH gateway (P10) when api.cloudflare.com is blocked by its name.
 *
 * With the switch on, every call to https://api.cloudflare.com/... (deploy, update, delete, scan, usage, domain) is sent to
 * http://127.0.0.1:<port>/... instead. The gateway is a second, short-lived copy of the core (libclubflare.so with only
 * -ech-listen) that starts on the first call and stops after [IDLE_MS] without use. It is independent of the VPN: it works
 * before you connect, and it never touches the VPN's own SOCKS port (it listens on an ephemeral one nobody uses).
 * Plain HTTP only ever goes to 127.0.0.1 (res/xml/network_security_config.xml allows exactly that).
 */
object CfEch {
    const val HOST = "https://api.cloudflare.com"
    private const val IDLE_MS = 120_000L
    private const val START_WAIT_MS = 8_000L

    private lateinit var ctx: Context
    private lateinit var prefs: SharedPreferences
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled

    private var proc: Process? = null
    private var port = 0
    @Volatile private var lastUse = 0L
    private var watcher: Thread? = null
    private val tail = ArrayDeque<String>()

    fun init(c: Context) {
        if (::prefs.isInitialized) return
        ctx = c.applicationContext
        prefs = ctx.getSharedPreferences("clubflare", Context.MODE_PRIVATE)
        _enabled.value = prefs.getBoolean("ech", false)
    }

    fun setEnabled(v: Boolean) {
        if (!::prefs.isInitialized) return
        prefs.edit().putBoolean("ech", v).apply()
        _enabled.value = v
        if (!v) stop()
    }

    /** Pure: the same URL on the local gateway. Anything that is not on api.cloudflare.com is left alone. */
    fun rewriteUrl(url: String, port: Int): String =
        if (url.startsWith("$HOST/")) "http://127.0.0.1:$port" + url.removePrefix(HOST) else url

    /** Pure: error texts that look like "the API cannot be reached" (not "the token is wrong"), to suggest the ECH switch. */
    fun looksBlocked(msg: String): Boolean {
        val m = msg.lowercase()
        return listOf("unable to resolve host", "unknownhost", "timed out", "timeout", "failed to connect", "connection reset", "connection refused",
            "ssl", "handshake", "unexpected end of stream", "software caused connection abort", "network is unreachable").any { it in m }
    }

    /** The URL to really call: unchanged when the switch is off, otherwise the gateway's (started on demand). Blocks up to ~8 s on the first call. */
    @Synchronized
    fun route(url: String, force: Boolean = false): String {
        if ((!_enabled.value && !force) || !url.startsWith("$HOST/")) return url
        check(::ctx.isInitialized) { "ECH is not initialised" }
        ensureRunning()
        lastUse = System.currentTimeMillis()
        return rewriteUrl(url, port)
    }

    private fun ensureRunning() {
        if (proc?.isAlive == true) return
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libclubflare.so")
        check(bin.exists()) { "libclubflare.so is missing" }
        val dir = File(ctx.filesDir, "clubflare").apply { mkdirs() }
        port = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        // The core also opens a SOCKS port; ":0" picks a free one so it can never clash with the VPN's 1819.
        val pb = ProcessBuilder(bin.path, "-config", File(dir, "ech-gateway.json").path, "-listen", "127.0.0.1:0", "-ech-listen", "127.0.0.1:$port")
            .directory(dir).redirectErrorStream(true)
        pb.environment().apply {
            put("HOME", dir.path)
            put("TMPDIR", ctx.cacheDir.path)
            remove("CLUBFLARE_API_TOKEN")
        }
        val p = pb.start()
        proc = p
        tail.clear()
        thread(isDaemon = true, name = "clubflare-ech-log") {
            try {
                p.inputStream.bufferedReader().forEachLine { synchronized(tail) { tail.addLast(it); if (tail.size > 6) tail.removeFirst() } }
            } catch (_: Exception) { }
        }
        val until = System.currentTimeMillis() + START_WAIT_MS
        while (System.currentTimeMillis() < until) {
            if (!p.isAlive) break
            try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 300) }
                startWatcher()
                return
            } catch (_: Exception) {
                Thread.sleep(100)
            }
        }
        val why = synchronized(tail) { tail.joinToString(" | ") }
        stop()
        error("The ECH gateway did not start" + if (why.isNotEmpty()) ": $why" else "")
    }

    private fun startWatcher() {
        if (watcher?.isAlive == true) return
        watcher = thread(isDaemon = true, name = "clubflare-ech-idle") {
            while (true) {
                Thread.sleep(15_000)
                synchronized(this) {
                    if (proc?.isAlive != true) return@thread
                    if (System.currentTimeMillis() - lastUse > IDLE_MS) { stop(); return@thread }
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        val p = proc ?: return
        proc = null
        p.destroy()
        try { if (!p.waitFor(500, TimeUnit.MILLISECONDS)) p.destroyForcibly() } catch (_: InterruptedException) { p.destroyForcibly() }
    }
}

/** The ECH switch (global, not per account) and, when a recent error looks like the API cannot be reached, a hint to turn it on. */
@Composable
fun CfEchRow(errors: List<String>) {
    val on by CfEch.enabled.collectAsStateWithLifecycle()
    SwitchRow(stringResource(R.string.cf_ech), on) { CfEch.setEnabled(it) }
    Hint(stringResource(R.string.cf_ech_note))
    if (!on && errors.any { CfEch.looksBlocked(it) }) Hint(stringResource(R.string.cf_ech_suggest), error = true)
}
