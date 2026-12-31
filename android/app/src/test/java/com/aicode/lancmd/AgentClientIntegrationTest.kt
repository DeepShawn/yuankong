package com.aicode.lancmd

import com.aicode.lancmd.net.AgentClient
import com.aicode.lancmd.net.ClientTls
import com.aicode.lancmd.net.TCP_PORT
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 与本机运行中的接收端做真实握手/执行/断线重连验证。
 * 接收端未启动时自动跳过（不影响常规单测）。
 */
class AgentClientIntegrationTest {

    private fun reachable(): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", TCP_PORT), 800) }
        true
    } catch (e: Exception) {
        false
    }

    private fun connect(): AgentClient {
        useLiveTls()
        val c = AgentClient("127.0.0.1", TCP_PORT)
        c.connect()
        return c
    }

    @Test
    fun reservedEnvelopeFieldsAreRejectedBeforeSendingAndDoNotConsumeRequestIds() = runBlocking {
        testTlsServer().use { server ->
            val received = java.util.concurrent.CompletableFuture<JSONObject>()
            val worker = Thread {
                try { server.accept().use { socket ->
                    val request = JSONObject(socket.getInputStream().bufferedReader().readLine())
                    received.complete(request)
                    socket.getOutputStream().bufferedWriter().apply {
                        write(JSONObject().put("id",request.getInt("id")).put("ok",true).toString()+"\n");flush()
                    }
                } } catch(error:Exception) { received.completeExceptionally(error) }
            }.apply { isDaemon=true;start() }
            val client=AgentClient("127.0.0.1",server.localPort)
            try {
                client.connect()
                for(field in listOf("id","cmd")) {
                    try { client.call("privacy_devices",JSONObject().put(field,"wrong"));org.junit.Assert.fail("Reserved $field must be rejected") }
                    catch(expected:IllegalArgumentException) { assertTrue(expected.message.orEmpty().contains("协议字段")) }
                    assertEquals(0,client.pendingRequests())
                    assertFalse(client.closed)
                }
                assertTrue(client.call("privacy_devices",JSONObject().put("device_id","microphone-endpoint")).getBoolean("ok"))
                val request=received.get(2,java.util.concurrent.TimeUnit.SECONDS)
                assertEquals(1,request.getInt("id"));assertEquals("privacy_devices",request.getString("cmd"))
                assertEquals("microphone-endpoint",request.getString("device_id"))
                assertEquals(0,client.pendingRequests())
            } finally { client.close();worker.join(2000) }
        }
    }

    @Test
    fun invitationPinsServerBeforeSendingCodeAndReconnectsWithKey() {
        val dir = System.getenv("LANCMD_TEST_TLS_DIR")
        org.junit.Assume.assumeNotNull(dir)
        val folder = java.io.File(dir!!)
        require(JSONObject(folder.resolve("agent.json").readText()).getString("bind") == "127.0.0.1")
        val pid = folder.resolve("agent.pid").readText().trim().toLong()
        val pin = folder.resolve("pin.txt").readText().trim()
        val key = okhttp3.tls.HeldCertificate.Builder().commonName("invited").build()
        val der = key.certificate.encoded
        val ident = ClientTls.fingerprint(der)
        val phone = java.util.Base64.getEncoder().encodeToString(der) to ident
        val invitation = folder.resolve("pairing.code")
        val grant = folder.resolve("authorized_keys/$ident.der")
        val previous = ClientTls.provider
        try {
            invitation.writeText("$pid ${System.currentTimeMillis() / 1000 + 90} 01234567")
            fun enroll(server: String, code: String) =
                ClientTls.enroll("127.0.0.1", TCP_PORT, server, code, null, phone)
            org.junit.Assert.assertThrows(java.io.IOException::class.java) { enroll("a".repeat(64), "01234567") }
            org.junit.Assert.assertThrows(java.io.IOException::class.java) { enroll(pin, "00000000") }
            assertFalse(grant.exists())
            assertTrue(invitation.exists())
            enroll(pin, "01234567")
            assertFalse(invitation.exists())
            org.junit.Assert.assertArrayEquals(der, grant.readBytes())
            val identity = java.security.KeyStore.PrivateKeyEntry(key.keyPair.private, arrayOf(key.certificate))
            ClientTls.provider = { ClientTls.factory(setOf(pin), identity) }
            repeat(2) {
                val client = AgentClient("127.0.0.1", TCP_PORT)
                try {
                    client.connect()
                    assertTrue(runBlocking { client.handshake() }.optBoolean("ok"))
                } finally { client.close() }
            }
        } finally {
            ClientTls.provider = previous
            invitation.delete()
            grant.delete()
        }
    }

    @Test
    fun untrustedComputerFailsBeforeHello() {
        testTlsServer(trustServer = false).use { server ->
            val worker = Thread {
                runCatching { server.accept().use { it.getInputStream().read() } }
            }.apply { isDaemon = true; start() }
            val client = AgentClient("127.0.0.1", server.localPort)
            val error = org.junit.Assert.assertThrows(java.io.IOException::class.java) { client.connect() }
            assertTrue(error.cause is ClientTls.UnknownHost)
            assertTrue(client.closed)
            worker.join(2000)
        }
    }

    @Test
    fun handshakeAndExec() = runBlocking {
        assumeTrue("接收端未运行，跳过集成测试", reachable())
        val client = connect()
        try {
            val hs = client.handshake()
            assertTrue("握手应成功", hs.optBoolean("ok"))
            assertFalse(hs.has("token"))
            assertTrue("应返回 agent_id", hs.optString("agent_id").isNotEmpty())

            val info = client.call("info")
            assertTrue(info.optBoolean("ok"))
            assertTrue(info.optString("host").isNotEmpty())

            val shell = if (info.optString("os").startsWith("Windows")) "cmd" else "sh"
            val exec = client.call(
                "exec",
                JSONObject().put("shell", shell).put("line", "echo kotlin-client-ok")
            )
            assertTrue(exec.optBoolean("ok"))
            assertEquals("kotlin-client-ok", exec.optString("out").trim())

            val bad = client.call("no_such_command")
            assertFalse("未知命令应返回失败", bad.optBoolean("ok"))
        } finally {
            client.close()
        }
    }

    @Test
    fun certificateReconnectsWithoutApproval() = runBlocking {
        assumeTrue("接收端未运行，跳过集成测试", reachable())
        val first = connect()
        val hs = first.handshake()
        assertTrue("首次握手需成功", hs.optBoolean("ok"))
        assertFalse(hs.has("token"))
        val agentId = hs.optString("agent_id")
        first.close()

        val second = connect()
        try {
            val hs2 = second.handshake()
            assertTrue("证书验证后应自动重连", hs2.optBoolean("ok"))
            assertFalse("重连不应走首次配对", hs2.optBoolean("fresh"))
            assertEquals("仍是同一台电脑", agentId, hs2.optString("agent_id"))
            assertTrue("重连后命令可用", second.call("ping").optBoolean("ok"))
        } finally {
            second.close()
        }
    }

    @Test
    fun pingKeepsConnectionAlive() = runBlocking {
        assumeTrue("接收端未运行，跳过集成测试", reachable())
        val client = connect()
        try {
            val hs = client.handshake()
            assertTrue(hs.optBoolean("ok"))
            repeat(5) {
                val r = client.call("ping")
                assertTrue("心跳应持续成功", r.optBoolean("ok"))
                assertTrue("应回传时间戳", r.optLong("ts", 0) > 0)
            }
            assertFalse("连接应仍然打开", client.closed)
        } finally {
            client.close()
        }
    }
}
