package com.aicode.lancmd

import android.app.Application
import android.os.Build
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.aicode.lancmd.net.ConnectionManager
import com.aicode.lancmd.net.ConnectionManager.LogKind
import com.aicode.lancmd.net.ConnectionManager.State
import com.aicode.lancmd.net.ConnectionManager.Status
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 正向路径：接收端在线时，应能走到 CONNECTED，且全程无未捕获异常。
 * 接收端没跑时自动跳过（Assume）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
@ConscryptMode(ConscryptMode.Mode.OFF)
class LiveConnectSuccessTest {

    private val crashes = CopyOnWriteArrayList<Throwable>()
    private var prev: Thread.UncaughtExceptionHandler? = null

    private fun reachable(): Boolean = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", 47823), 800) }
        true
    } catch (e: Exception) {
        false
    }

    @After
    fun done() {
        prev?.let { Thread.setDefaultUncaughtExceptionHandler(it) }
        ConnectionManager.stop()
    }

    @Test
    fun connectsAndReachesConnected() {
        assumeTrue("接收端未运行，跳过", reachable())
        prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            crashes.add(e)
            println("=== 未捕获异常 ${t.name}: $e")
            e.stackTrace.take(8).forEach { println("    at $it") }
        }

        val ctx = ApplicationProvider.getApplicationContext<Application>()
        System.getenv("LANCMD_TEST_PAIR_KEY")?.let { key ->
            ctx.getSharedPreferences("lancmd", 0).edit().putString("client_id", "jvm-live").commit()
            Prefs.saveToken(ctx, "127.0.0.1", 47823, key)
        }
        val seen = CopyOnWriteArrayList<State>()
        val listener = object : ConnectionManager.Listener {
            override fun onStatus(status: Status) { seen.add(status.state) }
            override fun onEvent(text: String, kind: LogKind) {}
        }
        ConnectionManager.addListener(listener)
        // Application startup may already be discovering peers. Select the fixture through
        // the app's normal connection switch so the old discovery cannot replace it.
        ConnectionManager.selectTarget(ctx, Target("127.0.0.1", 47823, "local", ""))

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()

        for (attempt in 1..80) {
            shadowOf(Looper.getMainLooper()).idle()
            if (seen.contains(State.CONNECTED) && ComputerBook.read(ctx).history.any { it.port == 47823 }) break
            Thread.sleep(100)
        }
        shadowOf(Looper.getMainLooper()).idle()

        ConnectionManager.removeListener(listener)
        controller.pause().stop().destroy()

        assertTrue("应经过 CONNECTING", seen.contains(State.CONNECTING))
        assertTrue("最终应连上: $seen (${ConnectionManager.snapshot().message})", seen.contains(State.CONNECTED))
        assertTrue("成功连接应保存本地连接历史",ComputerBook.read(ctx).history.any{it.host.isNotBlank() && it.port==47823})
        assertTrue("不应有未捕获异常: ${crashes.map { it.toString() }}", crashes.isEmpty())
    }
}
