package com.aicode.lancmd

import android.app.Application
import android.os.Looper
import com.aicode.lancmd.net.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.Closeable
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real local sockets, with no discovery or remote actions required to switch. */
internal class SwitchPeer(val identity:String,val label:String=identity,val holdHello:CountDownLatch?=null):Closeable {
    private val server=ServerSocket(0)
    private val sockets=CopyOnWriteArrayList<Socket>()
    val requests=CopyOnWriteArrayList<JSONObject>()
    @Volatile var approvedReplacement: String? = null
    val target=Target("127.0.0.1",server.localPort,label,identity)
    fun agent()=AgentInfo(target.host,label,target.port,"Windows",true,identity)
    private val thread=Thread {
        try{while(!server.isClosed){
            val socket=server.accept();sockets.add(socket)
            Thread {
                runCatching{socket.use {
                    val input=socket.getInputStream().bufferedReader();val output=socket.getOutputStream().bufferedWriter()
                    while(true){
                        val request=JSONObject(input.readLine()?:break);requests.add(request)
                        if(request.optString("cmd")=="hello")holdHello?.await(6,TimeUnit.SECONDS)
                        val response=JSONObject().put("id",request.getInt("id")).put("ok",true).put("peer",identity)
                        if(request.optString("cmd")=="hello")response.put("agent",label).put("agent_id",identity).put("token","fixture-$identity")
                        if (request.optBoolean("replace_pairing")) approvedReplacement?.let {
                            response.put("fresh", true).put("token", it).put("uuid", request.optString("expected_uuid"))
                        }
                        output.write(response.toString()+"\n");output.flush()
                    }
                }}
            }.apply{isDaemon=true;start()}
        }}catch(_:Exception){}
    }.apply{isDaemon=true;start()}
    override fun close(){holdHello?.countDown();server.close();sockets.forEach{runCatching{it.close()}};thread.join(1000)}
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[33],application=Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class ComputerSwitchTest {
    private val ctx get()=RuntimeEnvironment.getApplication()
    @Before fun before(){disconnect();Prefs.forget(ctx);ctx.getSharedPreferences(ComputerBook.FILE,0).edit().clear().commit()}
    @After fun after()=disconnect()
    private fun disconnect(){
        val switching=ConnectionManager::class.java.getDeclaredField("switchJob").apply{isAccessible=true}.get(ConnectionManager) as? Job
        ConnectionManager.stop()
        runBlocking{switching?.join();(ConnectionManager::class.java.getDeclaredField("loopJob").apply{isAccessible=true}.get(ConnectionManager) as? Job)?.join()}
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun waitFor(check:()->Boolean){
        val until=System.currentTimeMillis()+8000
        while(System.currentTimeMillis()<until){shadowOf(Looper.getMainLooper()).idle();if(check())return;Thread.sleep(10)}
        fail("电脑连接未到达预期状态：${ConnectionManager.snapshot()}")
    }
    private fun connected(peer:SwitchPeer)=ConnectionManager.snapshot().let{it.connected && it.port==peer.target.port && it.agentId==peer.identity}

    @Test fun reusedAddressDoesNotMixCredentialsAndOtherInterfacesFollowTheVerifiedUuid() {
        val first = Target("192.0.2.1", 47823, "same", "same-id", "a".repeat(32))
        val second = first.copy(uuid = "b".repeat(32))
        val moved = first.copy(host = "192.0.2.2")
        Prefs.saveConnection(ctx, first, "key-a")
        assertEquals("", Prefs.token(ctx, second))
        Prefs.saveConnection(ctx, second, "key-b")
        assertEquals("key-a", Prefs.token(ctx, first))
        assertEquals("key-a", Prefs.token(ctx, moved, second.host))
        assertEquals("key-b", Prefs.token(ctx, second))
        Prefs.saveConnection(ctx, moved, "key-a-new")
        assertEquals("key-a-new", Prefs.token(ctx, first))
        assertEquals("key-b", Prefs.token(ctx, second.host, second.port))
        Prefs.forget(ctx)
        assertEquals("", Prefs.token(ctx, moved))
        assertEquals("", Prefs.token(ctx, second))
    }

    @Test fun upgradingAddressOnlyCredentialsUsesTheLastVerifiedAddressBeforeMigration() {
        val saved = Target("192.0.2.1", 47823, "pc", "code", "c".repeat(32))
        val moved = saved.copy(host = "192.0.2.8")
        Prefs.saveTarget(ctx, saved)
        Prefs.saveToken(ctx, saved.host, saved.port, "previous")
        Prefs.saveToken(ctx, moved.host, moved.port, "another")
        assertEquals("previous", Prefs.token(ctx, moved))
        assertEquals("another", Prefs.token(ctx, moved.host, moved.port))
        Prefs.saveConnection(ctx, moved, "previous")
        assertEquals("previous", Prefs.token(ctx, moved.copy(host = "192.0.2.20")))
    }

    @Test fun corruptStoreDoesNotExposeOrOverwriteLocalCredentials() {
        val prefs = ctx.getSharedPreferences("lancmd", 0)
        val damaged = "{\"test\":\"private-value\""
        prefs.edit().putString("tokens", damaged).commit()
        val target = Target("192.0.2.3", 47823, "pc", "id")
        val error = assertThrows(IllegalStateException::class.java) { Prefs.token(ctx, target) }
        assertFalse(error.message.orEmpty().contains("private-value"))
        assertThrows(IllegalStateException::class.java) { Prefs.saveConnection(ctx, target, "new") }
        assertEquals(damaged, prefs.getString("tokens", null))
    }

    @Test fun failedExplicitReplacementIsNotRetriedAndDoesNotForgetTheCurrentKey() {
        SwitchPeer("wrong-pc").use { peer ->
            val wanted = peer.target.copy(agentId = "expected", uuid = "f".repeat(32))
            val saved = "lc2-" + "3".repeat(64)
            Prefs.saveConnection(ctx, wanted, saved)
            ConnectionManager.selectTarget(ctx, wanted, replacePairing = true)
            waitFor { peer.requests.size >= 2 }
            assertTrue(peer.requests[0].getBoolean("replace_pairing"))
            assertFalse(peer.requests[1].has("replace_pairing"))
            assertTrue(peer.requests.all { it.optString("expected_uuid") == wanted.uuid })
            assertTrue(peer.requests.all { it.optString("token").isEmpty() })
            assertEquals(saved, Prefs.token(ctx, wanted))
            assertFalse(ConnectionManager.isConnected())
        }
    }

    @Test fun approvedReplacementUpdatesOnlyTheSelectedComputer() {
        SwitchPeer("target").use { peer ->
            val wanted = peer.target.copy(uuid = "e".repeat(32))
            val other = wanted.copy(uuid = "d".repeat(32), host = "192.0.2.3")
            val updated = "lc2-" + "7".repeat(64)
            peer.approvedReplacement = updated
            Prefs.saveConnection(ctx, other, "other-key")
            Prefs.saveConnection(ctx, wanted, "lc2-" + "6".repeat(64))
            ConnectionManager.selectTarget(ctx, wanted, replacePairing = true)
            waitFor { connected(peer) }
            assertEquals(updated, Prefs.token(ctx, wanted))
            assertEquals("other-key", Prefs.token(ctx, other))
            val request = peer.requests.first()
            assertTrue(request.getBoolean("replace_pairing"))
            assertTrue(request.getBoolean("resume"))
            assertEquals("", request.getString("token"))
        }
    }

    @Test fun switchingClosesOldClientKeepsTokensSeparateAndRejectsOldPageRequests(){
        SwitchPeer("pc-a").use{a->SwitchPeer("pc-b").use{b->
            assertTrue(ConnectionManager.selectTarget(ctx,a.target));waitFor{connected(a)}
            val old=ConnectionManager.sessionClient()
            assertFalse(ConnectionManager.selectTarget(ctx,a.target.copy(host="127.0.0.2")))
            assertSame(old,ConnectionManager.sessionClient())
            assertEquals(a.target.host,Prefs.target(ctx)!!.host)
            assertEquals(1,a.requests.count{it.optString("cmd")=="hello"})
            Prefs.saveToken(ctx,b.target.host,b.target.port,"saved-b")
            assertTrue(ConnectionManager.selectTarget(ctx,b.target));waitFor{connected(b)}
            assertTrue(old.closed);assertNotSame(old,ConnectionManager.sessionClient())
            assertEquals("", b.requests.first{it.optString("cmd")=="hello"}.getString("token"))
            assertEquals("fixture-pc-b", Prefs.token(ctx, b.target))
            assertEquals("fixture-pc-a",Prefs.token(ctx,a.target.host,a.target.port))
            assertEquals("pc-b",runBlocking{ConnectionManager.send("ping")}.getString("peer"))
            val count=b.requests.size
            val rejected=runCatching{runBlocking{pinnedCall(old,"ping")}}.exceptionOrNull()
            assertNotNull(rejected);assertTrue(rejected!!.message.orEmpty().contains("切换"))
            assertEquals(count,b.requests.size)
            assertFalse(ConnectionManager.selectTarget(ctx,b.target))
            assertEquals(1,b.requests.count{it.optString("cmd")=="hello"})
            assertTrue(ConnectionManager.selectTarget(ctx,a.target));waitFor{connected(a)}
            assertEquals("", a.requests.last{it.optString("cmd")=="hello"}.getString("token"))
            waitFor{ComputerBook.read(ctx).history.size==3}
            assertEquals(2,ComputerBook.read(ctx).history.count{it.ended>0})
            assertTrue(Prefs.explicitlySelected(ctx))
            Prefs.forget(ctx);assertFalse(Prefs.explicitlySelected(ctx))
        }}
    }

    @Test fun latestSelectionWinsWhileAnOlderHandshakeIsStillPending(){
        val release=CountDownLatch(1)
        SwitchPeer("slow-a",holdHello=release).use{a->SwitchPeer("pc-b").use{b->SwitchPeer("pc-c").use{c->
            ConnectionManager.selectTarget(ctx,a.target)
            waitFor{a.requests.any{it.optString("cmd")=="hello"}}
            ConnectionManager.selectTarget(ctx,b.target)
            ConnectionManager.selectTarget(ctx,c.target)
            waitFor{connected(c)}
            val chosen=ConnectionManager.sessionClient()
            release.countDown();Thread.sleep(150);shadowOf(Looper.getMainLooper()).idle()
            assertSame(chosen,ConnectionManager.sessionClient())
            assertEquals("pc-c",Prefs.target(ctx)!!.agentId)
            assertEquals("pc-c",runBlocking{ConnectionManager.send("ping")}.getString("peer"))
        }}}
    }

    @Test fun wrongHandshakeIdentityIsNotInstalledAsTheSelectedComputer(){
        SwitchPeer("wrong-device").use{other->
            ConnectionManager.selectTarget(ctx,other.target.copy(agentId="expected-device"))
            waitFor{ConnectionManager.snapshot().state==ConnectionManager.State.WAITING}
            assertFalse(ConnectionManager.isConnected())
            assertTrue(ConnectionManager.snapshot().message.contains("标识不一致"))
            assertEquals("expected-device",Prefs.target(ctx)!!.agentId)
            assertTrue(other.requests.all{it.optString("cmd")=="hello"})
        }
    }

    @Test fun explicitStopCancelsAnOutstandingSwitch(){
        val release=CountDownLatch(1)
        SwitchPeer("slow",holdHello=release).use{peer->
            ConnectionManager.selectTarget(ctx,peer.target)
            waitFor{peer.requests.isNotEmpty()}
            disconnect();release.countDown();Thread.sleep(100)
            assertFalse(ConnectionManager.isConnected())
            assertEquals(ConnectionManager.State.STOPPED,ConnectionManager.snapshot().state)
        }
    }

    @Test fun selectedPeerMissingFromDiscoveryDoesNotChooseAnotherOnlineComputer(){
        val target=Target("192.168.1.3",47823,"selected","known")
        val unrelated=AgentInfo("192.168.1.2","other",47823,"Windows",true,"other")
        val moved=AgentInfo("192.168.1.20","selected",47823,"Windows",true,"known")
        assertNull(TargetRouting.pick(target,listOf(unrelated),true))
        assertNull(TargetRouting.pick(target,listOf(moved.copy(port=47825)),true))
        assertSame(moved,TargetRouting.pick(target,listOf(unrelated,moved),true))
        assertNull(TargetRouting.pick(target.copy(agentId=""),listOf(unrelated),true))
        assertSame(unrelated,TargetRouting.pick(null,listOf(unrelated),false))
    }
}
