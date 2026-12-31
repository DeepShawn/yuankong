package com.aicode.lancmd

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.aicode.lancmd.net.AgentClient
import com.aicode.lancmd.net.ConnectionManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import java.io.Closeable
import java.io.File
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class CameraAndKernelTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private val notifications get() = app.getSystemService(NotificationManager::class.java)
    private val camera = AlertCamera("a".repeat(64), "USB 摄像头")

    @Before fun setup() {
        ConnectionManager.stop()
        runBlocking {
            (ConnectionManager::class.java.getDeclaredField("loopJob").apply { isAccessible = true }
                .get(ConnectionManager) as? Job)?.join()
        }
        ConnectionManager::class.java.getDeclaredField("appCtx").apply { isAccessible = true }.set(ConnectionManager, app)
        Prefs.forget(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        CameraNotification.prepare(app)
    }

    @After fun cleanup() {
        CameraAlerts.stop()
        ConnectionManager.stop()
        shadowOf(Looper.getMainLooper()).idle()
        notifications.cancelAll()
    }

    private fun waitFor(check: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            if (check()) return
            Thread.sleep(10)
        }
        fail("超时 · ${CameraAlerts.message}")
    }

    private fun preview(view: View, name: String) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/ui-previews/${BuildConfig.FLAVOR}-$name.png").apply { parentFile!!.mkdirs() }
            .outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    @Test fun diagnosticsRejectUnknownLinesBeforeQuerying() {
        assertEquals(listOf("ver", "counts", "ver"), KernelDiagnostics.parse(" VER  \r\n\ncounts\rver"))
        assertThrows(IllegalArgumentException::class.java) { KernelDiagnostics.parse("  \n") }
        assertThrows(IllegalArgumentException::class.java) { KernelDiagnostics.parse("ver\n".repeat(33)) }
        assertTrue(assertThrows(IllegalArgumentException::class.java) {
            KernelDiagnostics.parse("ver\n\ncounts extra")
        }.message!!.contains("第 3 行"))
        val stats = JSONObject().put("physical_bytes", 16L shl 30).put("available_bytes", 1L shl 30)
            .put("cache_bytes", 100L shl 20)
        assertTrue(KernelDiagnostics.format("memory", stats).contains("16.00 GiB"))
        val lines = KernelDiagnostics.parse("echo Test A & B\nDATE /T\nTime /t")
        val output = KernelDiagnostics.render(lines, stats.put("local_time", "2026-12-01T12:34:56"))
        assertEquals("Test A & B\n> date /t\n2026-12-01\n> time /t\n12:34:56", output)
    }

    @Test fun toolsPageShowsKernelPoolsAndObjectCounts() {
        Receiver().use { receiver ->
            val controller = Robolectric.buildActivity(KernelStatsActivity::class.java).setup()
            try {
                waitFor { receiver.requests.any { it.optString("cmd") == "kernel_stats" } }
                compose.waitUntil(5000) {
                    compose.onAllNodes(androidx.compose.ui.test.hasText("内核内存池 · pool")).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("内核版本 · ver").assertIsDisplayed()
                compose.onNodeWithText("物理内存 · memory · 已用 50%").assertExists()
                compose.onNodeWithText("12 个进程 · 90 个线程 · 123 个句柄").assertExists()
                preview(controller.get().window.decorView, "kernel")
            } finally { controller.pause().stop().destroy() }
        }
    }

    @Test fun consoleUsesOneSnapshotWithoutCallingAShellAndKeepsDraftsSeparate() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            Receiver().use { receiver ->
                val page = controller.get()
                if (BuildConfig.FLAVOR == "miuix") {
                    compose.onNodeWithContentDescription("控制台").performClick()
                }
                page.shell = "diagnostics"
                page.commandLine = "existing draft"
                page.diagnosticDraft = "ver\nunknown"
                page.sendTyped()
                assertTrue(page.consoleText.contains("第 2 行"))
                page.consoleText = ""
                page.onStatus(ConnectionManager.Status(state = ConnectionManager.State.CONNECTED,
                    name = "测试电脑", host = "127.0.0.1", latencyMs = 2))
                page.diagnosticDraft = "uptime\r\n\nver"
                page.sendTyped()
                waitFor { "Windows NT 10.0.26100" in page.consoleText }
                assertTrue(page.consoleText.indexOf("> uptime") < page.consoleText.indexOf("> ver"))
                assertTrue("1 天 1 小时 1 分 1 秒" in page.consoleText)
                assertEquals("existing draft", page.commandLine)
                assertEquals("uptime\r\n\nver", page.diagnosticDraft)
                compose.onNodeWithText("查询").assertExists()
                preview(page.window.decorView, "diagnostics")
                val queries = receiver.requests.filter { it.getString("cmd") == "kernel_stats" }
                assertEquals(1, queries.size)
                assertEquals(setOf("cmd", "id"), queries.single().keys().asSequence().toSet())
                assertFalse(receiver.requests.any { it.optString("cmd") in setOf("exec", "commands", "scripts") })
            }
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun onlyNewEventsFromSelectedDeviceAreDelivered() {
        val events = CameraEvents(camera.id)
        val frame = JSONObject().put("device_id", camera.id).put("status", "pending").put("sequence", 1)
        assertEquals(0L, events.consume(frame))
        assertEquals(1L, events.consume(frame.put("status", "watching")))
        assertEquals(0L, events.consume(frame))
        assertEquals(2L, events.consume(frame.put("sequence", 3).put("active", false)))
        assertThrows(IllegalArgumentException::class.java) { events.consume(frame.put("sequence", 0)) }
        assertThrows(IllegalArgumentException::class.java) { events.consume(frame.put("device_id", "other")) }
    }

    @Test fun alertUsesIndependentHighImportanceChannelAndStopsOnDisconnect() {
        Receiver().use { receiver ->
            val controller = Robolectric.buildActivity(CameraAlertsActivity::class.java).setup()
            waitFor { receiver.requests.any { it.optString("action") == "list" } }
            assertFalse(receiver.requests.any { it.optString("action") == "start" })
            compose.waitUntil(5000) {
                compose.onAllNodes(androidx.compose.ui.test.hasText(camera.label)).fetchSemanticsNodes().isNotEmpty()
            }
            preview(controller.get().window.decorView, "camera-alerts")
            assertFalse(CameraAlerts.failed)
            compose.onNodeWithText(camera.label).performClick()
            controller.pause().stop().destroy()
            val noticeId = CameraNotification.ID + (camera.id.hashCode() and 0x0FFF)
            waitFor { notifications.activeNotifications.any { it.id == noticeId } }
            val notice = notifications.activeNotifications.single { it.id == noticeId }.notification
            assertEquals(CameraNotification.CHANNEL, notice.channelId)
            assertEquals(NotificationManager.IMPORTANCE_HIGH, notifications.getNotificationChannel(notice.channelId).importance)
            assertTrue(notice.extras.getString(Notification.EXTRA_TEXT)!!.contains(camera.name))
            assertEquals(camera.id, receiver.requests.single { it.optString("action") == "start" }.getString("device_id"))
            assertFalse(receiver.requests.any { it.optString("cmd") in setOf("camera", "screen", "session") })
            ConnectionManager.stop()
            waitFor { CameraAlerts.selected.isEmpty() && receiver.featureClosed }
            assertTrue(CameraAlerts.failed)
        }
    }

    @Test fun denialAndBlockedNotificationPermissionDoNotNotify() {
        Receiver(deny = true).use { receiver ->
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            CameraAlerts.start(app, receiver.primary, camera)
            waitFor { CameraAlerts.selected.isEmpty() }
            assertTrue(CameraAlerts.failed)
            assertTrue(receiver.requests.isEmpty())
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            CameraAlerts.start(app, receiver.primary, camera)
            waitFor { CameraAlerts.selected.isEmpty() && receiver.featureClosed }
            assertTrue(CameraAlerts.message.contains("未同意"))
            assertTrue(notifications.activeNotifications.isEmpty())
            assertFalse(receiver.primary.closed)
        }
    }

    private inner class Receiver(val deny: Boolean = false) : Closeable {
        private val server = testTlsServer()
        val requests = CopyOnWriteArrayList<JSONObject>()
        private val sockets = CopyOnWriteArrayList<Socket>()
        @Volatile var featureClosed = false
        val primary = AgentClient("127.0.0.1", server.localPort)

        init {
            Thread {
                while (!server.isClosed) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    sockets.add(socket)
                    Thread { runCatching { socket.use { serve(it) } } }.apply { isDaemon = true; start() }
                }
            }.apply { isDaemon = true; start() }
            primary.connect()
            Prefs.saveTarget(app, Target(primary.host, primary.port, "Test", "test"))
            ConnectionManager::class.java.getDeclaredField("client").apply { isAccessible = true }.set(ConnectionManager, primary)
        }

        private fun serve(socket: Socket) {
            val reader = socket.getInputStream().bufferedReader()
            val writer = socket.getOutputStream().bufferedWriter()
            var feature = false
            try {
                while (true) {
                    val q = JSONObject(reader.readLine() ?: break)
                    requests.add(q)
                    val response = JSONObject().put("ok", true).put("id", q.getInt("id"))
                    when (q.getString("cmd")) {
                        "hello" -> response.put("agent_id", "test").put("pairing", 3)
                        "kernel_stats" -> response.put("stats", JSONObject().put("uptime_s", 90061)
                            .put("page_bytes", 4096).put("version", "10.0.26100")
                            .put("physical_bytes", 16L shl 30).put("available_bytes", 8L shl 30).put("cache_bytes", 1L shl 30)
                            .put("kernel_bytes", 1L shl 30).put("paged_bytes", 768L shl 20).put("nonpaged_bytes", 256L shl 20)
                            .put("commit_bytes", 12L shl 30).put("limit_bytes", 32L shl 30).put("peak_bytes", 18L shl 30)
                            .put("processes", 12).put("threads", 90).put("handles", 123))
                        "camera_alerts" -> when (q.getString("action")) {
                            "list" -> response.put("items", JSONArray().put(JSONObject()
                                .put("name", camera.name).put("device_id", camera.id)))
                            "start" -> {
                                feature = true
                                response.put("status", "pending")
                            }
                            "status" -> response.put("status", if (deny) "denied" else "watching")
                                .put("device_id", camera.id).put("sequence", 1).put("active", false)
                        }
                    }
                    writer.write(response.toString() + "\n")
                    writer.flush()
                }
            } finally { if (feature) featureClosed = true }
        }

        override fun close() {
            primary.close()
            server.close()
            sockets.forEach { it.close() }
        }
    }
}
