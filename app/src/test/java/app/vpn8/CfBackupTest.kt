package app.vpn8

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CfBackupTest {
    private val id = "0123456789abcdef0123456789abcdef"
    private val token = "A".repeat(40)
    private val uuid = "123e4567-e89b-12d3-a456-426614174000"

    private fun acc(name: String = "home") = CfAccount(
        name, id, token, host = "cf-0a1b2c3d.me.workers.dev", uuid = uuid, cleanIps = listOf("104.16.1.1"),
        scriptName = "cf-0a1b2c3d", workerVersion = 4, fragLen = listOf(10, 40), fragInterval = listOf(2, 8), fragMode = "sni",
        keepalive = 30, warm = 1,
    )

    @Test fun roundTripKeepsSecretsAndSettings() {
        val bytes = CfBackup.export(listOf(acc("home"), acc("work")), "work")
        assertTrue(CfBackup.looksLikeBackup(bytes))
        val p = CfBackup.parse(bytes)!!
        assertEquals(listOf("home", "work"), p.accounts.map { it.name })
        assertEquals("work", p.active)
        val a = p.accounts[0]
        assertEquals(token, a.apiToken); assertEquals(uuid, a.uuid); assertEquals("cf-0a1b2c3d", a.scriptName)
        assertEquals(listOf(10, 40), a.fragLen); assertEquals("sni", a.fragMode); assertEquals(30, a.keepalive); assertEquals(1, a.warm)
    }

    @Test fun rejectsForeignAndBrokenFiles() {
        assertNull(CfBackup.parse("PK\u0003\u0004zip".toByteArray()))
        assertNull(CfBackup.parse("{\"format\":\"other\",\"version\":1,\"accounts\":[]}".toByteArray()))
        assertNull(CfBackup.parse(CfBackup.export(emptyList(), "")))
        assertFalse(CfBackup.looksLikeBackup(ByteArray(0)))
    }

    @Test fun dropsUnusableAccountsAndDuplicates() {
        val j = JSONObject(String(CfBackup.export(listOf(acc("a"), acc("a")), "a")))
        j.getJSONArray("accounts").put(JSONObject().put("name", "bad name!").put("accountId", id).put("apiToken", token))
        j.getJSONArray("accounts").put(JSONObject().put("name", "short").put("accountId", id).put("apiToken", "tooshort"))
        val p = CfBackup.parse(j.toString().toByteArray())!!
        assertEquals(listOf("a"), p.accounts.map { it.name })
    }

    @Test fun badUuidForgetsTheWorker() {
        val o = JSONObject(String(CfBackup.export(listOf(acc()), ""))).getJSONArray("accounts").getJSONObject(0).put("uuid", "nope")
        val a = CfBackup.clean(o)!!
        assertEquals("", a.host); assertEquals("", a.uuid); assertEquals("", a.scriptName); assertEquals(0, a.workerVersion)
    }

    @Test fun cleansOutOfRangeValues() {
        val o = JSONObject(String(CfBackup.export(listOf(acc()), ""))).getJSONArray("accounts").getJSONObject(0)
            .put("keepalive", 9999).put("warm", 7).put("fragMode", "evil")
        val a = CfBackup.clean(o)!!
        assertEquals(120, a.keepalive); assertEquals(2, a.warm); assertEquals("", a.fragMode)
        assertNotNull(a)
    }
}
