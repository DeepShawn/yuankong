package com.aicode.lancmd.net

import android.net.Network
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 一条 TCP 长连接，行分隔 JSON 帧。call 自动在 IO 线程发送，可从界面协程调用。
 */
class AgentClient(val host: String, val port: Int) {

    private var socket: Socket? = null
    private var reader: BufferedReader? = null
    private var writer: BufferedWriter? = null
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val serial = AtomicInteger(0)
    private val inFlight = AtomicInteger(0)

    /** 所有在途请求的数量。心跳在发起前或结束后调用，不能再减去不存在的自己。
     *  服务端串行执行命令，长命令拖住 ping 时应视为繁忙。 */
    fun pendingRequests(): Int = inFlight.get()

    @Volatile
    var closed = true
        private set

    @Volatile
    var onClosed: ((String) -> Unit)? = null

    /**
     * @param via 绑定到指定网络（通常是 Wi-Fi）。VPN 开启时系统默认路由指向 tun，
     *            不绑定就会把 TCP 也送进 VPN，导致连不上电脑。
     */
    fun connect(timeoutMs: Int = 6000, via: Network? = null) {
        val s = Socket()
        if (via != null) {
            try {
                via.bindSocket(s)
            } catch (_: Exception) {
            }
        }
        try {
            s.connect(InetSocketAddress(host, port), timeoutMs)
        } catch (e: SocketTimeoutException) {
            // 超时 = SYN 没有回应，几乎都是防火墙静默丢包；
            // 真没程序监听会立刻 "Connection refused"，两者要区分开才能给出对的提示
            s.close()
            throw IOException("TIMEOUT:$host:$port", e)
        }
        s.tcpNoDelay = true
        s.soTimeout = 0
        socket = s
        reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
        writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8))
        closed = false
        Thread({ readLoop() }, "lancmd-reader").apply { isDaemon = true }.start()
    }

    private fun readLoop() {
        var reason = "连接已断开"
        try {
            val r = reader ?: return
            while (true) {
                val line = r.readLine() ?: break
                if (line.isBlank()) continue
                val obj = try {
                    JSONObject(line)
                } catch (_: Exception) {
                    continue
                }
                val id = obj.optInt("id", -1)
                pending.remove(id)?.complete(obj)
            }
        } catch (e: Exception) {
            reason = e.message ?: reason
        } finally {
            shutdown(reason)
        }
    }

    private fun shutdown(reason: String) {
        if (closed && socket == null) return
        closed = true
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        val all = ArrayList(pending.values)
        pending.clear()
        for (d in all) d.completeExceptionally(IOException(reason))
        onClosed?.invoke(reason)
    }

    suspend fun handshake(clientId: String, clientName: String, token: String,
                          expectedUuid: String = "", replacePairing: Boolean = false,
                          resumeOnly: Boolean = false): JSONObject {
        val resume = token.matches(Regex("(?:lc2-[0-9a-f]{64}|[0-9a-f]{32})"))
        val p = JSONObject()
            .put("v", PROTO_VERSION)
            .put("client", clientName)
            .put("client_id", clientId)
            .put("pairing", 2)
            .put("resume", resume)
            .put("token", "")
        if (expectedUuid.isNotBlank()) p.put("expected_uuid", expectedUuid)
        if (replacePairing) p.put("replace_pairing", true)
        if (resumeOnly) p.put("resume_only", true)
        // Never send a saved key, even if a damaged copy fails validation.
        val first = rawCall("hello", p, 90_000)
        if (replacePairing && (first.has("challenge") || first.optBoolean("ok") && !first.optBoolean("fresh"))) {
            throw IOException("请先更新 Windows 接收端再重新配对")
        }
        if (first.optBoolean("ok") && first.optBoolean("fresh") &&
            (resumeOnly || !first.optString("token").matches(Regex("lc2-[0-9a-f]{64}")))) {
            throw IOException("连接凭据无效，请重新连接")
        }
        if (!first.has("challenge")) {
            if (resume && first.optBoolean("ok")) {
                val legacyReceiver = token.matches(Regex("[0-9a-f]{32}")) &&
                    !first.optBoolean("fresh") && first.optString("token") == token
                if (!legacyReceiver && !first.optBoolean("fresh")) {
                    throw IOException("握手协议不符，请确认目标电脑并更新接收端")
                }
            }
            return first
        }
        val nonce = first.getString("challenge")
        if (!resume || first.optInt("ecode") != 401 || !nonce.matches(Regex("[0-9a-f]{64}"))) {
            throw IOException("电脑返回的握手请求无效")
        }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(token.toByteArray(Charsets.US_ASCII), "HmacSHA256"))
        val proof = mac.doFinal(nonce.toByteArray(Charsets.US_ASCII)).joinToString("") { "%02x".format(it) }
        val result = rawCall("hello", p.put("proof", proof), 15_000)
        if (result.optBoolean("ok")) result.put("token", token)
        return result
    }

    suspend fun call(cmd:String,params:JSONObject=JSONObject(),timeoutMs:Long=30_000):JSONObject {
        val initial=rawCall(cmd,params,timeoutMs)
        if(!initial.optBoolean("ok") || !initial.optBoolean("deferred"))return initial
        val ident=initial.getJSONObject("job").getString("id")
        val progress=currentCoroutineContext()[DelayNotice]
        var previous=""
        while(true) {
            val response=rawCall("delays",JSONObject().put("action","get").put("job_id",ident),30_000)
            if(!response.optBoolean("ok"))return response
            val job=response.getJSONObject("job")
            when(job.optString("status")) {
                "completed"->return JSONObject(job.getJSONObject("result").toString()).put("ok",true).put("id",initial.optInt("id"))
                "failed","cancelled"->return JSONObject().put("ok",false).put("id",initial.optInt("id"))
                    .put("error",if(job.optString("status")=="cancelled")"延迟操作已取消" else job.optString("error","延迟操作失败"))
            }
            val text=if(job.optString("status")=="waiting")"电脑将在 ${job.optInt("remaining")} 秒后执行 · 可在全局延迟中取消"
                else "电脑正在执行延迟操作…"
            if(text!=previous && progress!=null)withContext(Dispatchers.Main){progress.update(text)}
            previous=text
            delay(500)
        }
    }

    private suspend fun rawCall(
        cmd: String,
        params: JSONObject = JSONObject(),
        timeoutMs: Long = 30_000
    ): JSONObject = withContext(Dispatchers.IO) {
        // The envelope owns these fields. Object IDs must use a specific name
        // (device_id, lock_id, etc.) so replies retain the numeric request ID.
        require(!params.has("id") && !params.has("cmd")) { "请求参数不能覆盖协议字段 id 或 cmd" }
        if (closed) throw IOException("未连接")
        val id = serial.incrementAndGet()
        val req = JSONObject().put("id", id).put("cmd", cmd)
        val keys = params.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            req.put(k, params.get(k))
        }
        val deferred = CompletableDeferred<JSONObject>()
        pending[id] = deferred
        inFlight.incrementAndGet()
        try {
            try {
                val w = writer ?: throw IOException("未连接")
                synchronized(w) {
                    if (closed) throw IOException("连接已断开")
                    w.write(req.toString())
                    w.write("\n")
                    w.flush()
                }
            } catch (e: Exception) {
                throw IOException("发送失败（" + describe(e) + "）", e)
            }
            // 只把本请求的等待超时转换为提示；外层取消与真实断线原因原样传播。
            withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: throw IOException("请求超时: " + cmd)
        } finally {
            pending.remove(id)
            inFlight.decrementAndGet()
        }
    }

    /** 保证错误信息永远有内容：类型名 + message + 第一层 cause，不会出现 "null"。 */
    private fun describe(e: Throwable): String {
        val parts = ArrayList<String>()
        parts.add(e.javaClass.simpleName)
        e.message?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        e.cause?.let { c ->
            val m = c.message?.takeIf { it.isNotBlank() } ?: c.javaClass.simpleName
            parts.add("cause: " + m)
        }
        return parts.joinToString(": ")
    }

    fun close() {
        shutdown("已断开")
    }
}
