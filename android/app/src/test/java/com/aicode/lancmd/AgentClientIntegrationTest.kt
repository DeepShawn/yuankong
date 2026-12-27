package com.aicode.lancmd

import com.aicode.lancmd.net.AgentClient
import com.aicode.lancmd.net.TCP_PORT
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.ServerSocket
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

    private fun connect(token: String = ""): AgentClient {
        val c = AgentClient("127.0.0.1", TCP_PORT)
        c.connect()
        return c
    }

    @Test
    fun reservedEnvelopeFieldsAreRejectedBeforeSendingAndDoNotConsumeRequestIds() = runBlocking {
        ServerSocket(0).use { server ->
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
    fun savedLegacyKeyReconnectsWithNewAndExistingReceivers() = runBlocking {
        val key = "7".repeat(32)
        for (challenge in listOf(true, false)) {
            ServerSocket(0).use { server ->
                val requests = java.util.concurrent.CompletableFuture<List<JSONObject>>()
                val worker = Thread {
                    try {
                        server.accept().use { socket ->
                            socket.soTimeout = 5000
                            val reader = socket.getInputStream().bufferedReader()
                            val writer = socket.getOutputStream().bufferedWriter()
                            val frames = mutableListOf(JSONObject(reader.readLine()))
                            fun respond(frame: JSONObject, body: JSONObject) {
                                writer.write(body.put("id", frame.getInt("id")).toString() + "\n")
                                writer.flush()
                            }
                            if (challenge) {
                                respond(frames.first(), JSONObject().put("ok", false).put("ecode", 401)
                                    .put("challenge", "a".repeat(64)))
                                frames.add(JSONObject(reader.readLine()))
                                respond(frames.last(), JSONObject().put("ok", true).put("fresh", false))
                            } else {
                                respond(frames.first(), JSONObject().put("ok", true).put("fresh", false).put("token", key))
                            }
                            requests.complete(frames)
                        }
                    } catch (error: Exception) { requests.completeExceptionally(error) }
                }.apply { isDaemon = true; start() }
                val client = AgentClient("127.0.0.1", server.localPort)
                try {
                    client.connect()
                    val result = client.handshake("saved-phone", "JUnit", key)
                    assertTrue(result.getBoolean("ok"))
                    assertFalse(result.getBoolean("fresh"))
                    assertEquals(key, result.getString("token"))
                    val frames = requests.get(5, java.util.concurrent.TimeUnit.SECONDS)
                    assertTrue(frames.first().getBoolean("resume"))
                    assertTrue(frames.all { it.getString("token").isEmpty() })
                    if (challenge) {
                        assertEquals("b6bfd562e829ca4862c5d83ef646e2956fff5c3d88d9d159471af6d98a469e55",
                            frames.last().getString("proof"))
                    }
                } finally { client.close(); worker.join(2000) }
            }
        }
    }

    @Test
    fun handshakeAndExec() = runBlocking {
        assumeTrue("接收端未运行，跳过集成测试", reachable())
        val client = connect()
        try {
            val hs = client.handshake("jvm-test-client", "JUnit", System.getenv("LANCMD_TEST_PAIR_KEY").orEmpty())
            assertTrue("握手应成功", hs.optBoolean("ok"))
            assertTrue("应拿到 token", hs.optString("token").isNotEmpty())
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
    fun tokenReconnectsWithoutApproval() = runBlocking {
        assumeTrue("接收端未运行，跳过集成测试", reachable())
        val first = connect()
        val hs = first.handshake("jvm-reconnect", "JUnit", System.getenv("LANCMD_TEST_PAIR_KEY").orEmpty())
        assertTrue("首次握手需成功", hs.optBoolean("ok"))
        val token = hs.optString("token")
        val agentId = hs.optString("agent_id")
        first.close()

        val second = connect()
        try {
            val hs2 = second.handshake("jvm-reconnect", "JUnit", token)
            assertTrue("带 token 应免确认重连", hs2.optBoolean("ok"))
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
            val hs = client.handshake("jvm-ping", "JUnit", System.getenv("LANCMD_TEST_PAIR_KEY").orEmpty())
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
