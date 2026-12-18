package app.vpn8

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Default SOCKS5 port of CfCore when no port is given. The tunnel service passes the app's own SOCKS port instead. */
const val CF_CORE_PORT = 1824

/**
 * Part 2 of the Clubflare integration: runs the core (libclubflare.so) as a child process, like CoreProcess does for Aether.
 * Part 4 starts it from TunnelService (Route.CLUBFLARE) on the app's SOCKS port.
 *
 * The core reads one JSON file, so the account is written there and no control API (and no token) is needed.
 */
class CfCore(private val ctx: Context) : CoreHandle {
    private var proc: Process? = null

    override val alive: Boolean get() = proc?.isAlive == true

    /** The core printed its READY line: the SOCKS5 port is open. */
    @Volatile var ready = false

    /** Throws when the account has not been deployed yet or the binary is missing. */
    fun start(a: CfAccount, cleanIps: List<String> = emptyList(), port: Int = CF_CORE_PORT, bind: String = "127.0.0.1") {
        require(a.host.isNotEmpty() && a.uuid.isNotEmpty()) { "Worker is not deployed yet" }
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libclubflare.so")
        check(bin.exists()) { "libclubflare.so is missing" }
        val dir = File(ctx.filesDir, "clubflare").apply { mkdirs() }
        val cfg = File(dir, "clubflare.json")
        cfg.writeText(configJson(a, cleanIps))
        // The file holds the Worker's UUID, so keep it private to this app.
        cfg.setReadable(false, false); cfg.setReadable(true, true)
        if (cleanIps.isEmpty()) Engine.log("clubflare: no clean IP set. Android's Go resolver cannot look up the Worker host")

        val pb = ProcessBuilder(bin.path, "-config", cfg.path, "-listen", "$bind:$port")
            .directory(dir)
            .redirectErrorStream(true)
        pb.environment().apply {
            put("HOME", dir.path)
            put("TMPDIR", ctx.cacheDir.path)
            remove("CLUBFLARE_API_TOKEN")  // control API stays off
            // A static Go binary finds no root CAs on Android by itself ("certificate signed by unknown authority"),
            // so point it at the roots Android trusts: the updatable store (Android 10+), else the system one, plus user-added ones.
            val store = if (File(APEX_CERTS).isDirectory) APEX_CERTS else SYSTEM_CERTS
            if (File(store).isDirectory) put("SSL_CERT_DIR", "$store:$USER_CERTS")
        }
        ready = false
        Engine.log("core: Clubflare (${a.name})")
        val p = pb.start()
        proc = p
        thread(isDaemon = true, name = "clubflare-log") {
            try {
                p.inputStream.bufferedReader().forEachLine {
                    if (it.contains("READY")) ready = true
                    Engine.log(it)
                }
            } catch (_: Exception) { }
            val code = try { if (p.waitFor(3, TimeUnit.SECONDS)) p.exitValue() else null } catch (_: Exception) { null }
            Engine.log("clubflare exited (code ${code ?: "unknown"})")
        }
    }

    override fun stop(graceMs: Long) {
        val p = proc ?: return
        proc = null
        p.destroy()
        try {
            if (!p.waitFor(graceMs, TimeUnit.MILLISECONDS)) p.destroyForcibly()
        } catch (_: InterruptedException) {
            p.destroyForcibly()
        }
    }

    companion object {
        private const val APEX_CERTS = "/apex/com.android.conscrypt/cacerts"
        private const val SYSTEM_CERTS = "/system/etc/security/cacerts"
        private const val USER_CERTS = "/data/misc/keychain/certs-added"

        /** The core's file format: {"active": name, "profiles": {name: {host, uuid, clean_ips, fragment, frag_*, sni, alpn, exits, exit}}}. */
        fun configJson(a: CfAccount, cleanIps: List<String>): String {
            val profile = JSONObject()
                .put("host", a.host)
                .put("uuid", a.uuid)
                .put("clean_ips", JSONArray(cleanIps))
                .put("fragment", a.fragment)
            // Optional core settings (P13 fragment tuning, P15 SNI/ALPN). Left out when empty so the core keeps its defaults.
            if (a.fragLen.size == 2) profile.put("frag_len", JSONArray(a.fragLen))
            if (a.fragInterval.size == 2) profile.put("frag_interval", JSONArray(a.fragInterval))
            if (a.fragMode.isNotEmpty()) profile.put("frag_mode", a.fragMode)
            if (a.sni.isNotEmpty()) profile.put("sni", a.sni)
            if (a.alpn.isNotEmpty()) profile.put("alpn", JSONArray(a.alpn))
            // Optional performance settings (P16): left out while off so the core keeps its defaults.
            if (a.keepalive > 0) profile.put("keepalive", a.keepalive)
            if (a.warm > 0) profile.put("warm", a.warm)
            if (a.proxyIp.isNotEmpty()) profile.put("exits", JSONObject().put("custom", a.proxyIp)).put("exit", "custom")
            return JSONObject().put("active", a.name).put("profiles", JSONObject().put(a.name, profile)).toString()
        }
    }
}
