package com.aicode.lancmd

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import android.view.View
import com.aicode.lancmd.net.AgentClient
import com.aicode.lancmd.net.ConnectionManager
import com.aicode.lancmd.net.parentOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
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
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.net.ServerSocket

@RunWith(RobolectricTestRunner::class)
// Robolectric 的原生图形库只提供 x86_64/arm64 桌面版，
// 在 aarch64 Linux 容器上会抛 "native runtime is not supported on Linux (aarch64)"。
// 这是环境限制，不是代码问题，所以仅在支持原生运行时的平台执行。
@Config(sdk = [33], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FeatureUiTest {

    /**
     * Robolectric 的原生图形库只有 x86_64 桌面版，
     * aarch64 Linux 上会抛 "native runtime is not supported on Linux (aarch64)"。
     * 属环境限制，非代码问题，这里跳过。
     */
    @org.junit.Before
    fun skipOnUnsupportedNativeRuntime() {
        org.junit.Assume.assumeFalse(
            "需要 Robolectric 原生图形运行时（x86_64 桌面），当前 " +
                System.getProperty("os.name") + "/" + System.getProperty("os.arch"),
            System.getProperty("os.arch") == "aarch64" && !System.getProperty("os.name").orEmpty().contains("Windows")
        )
    }
    @After fun stopConnection() {
        ConnectionManager.stop()
        val field = ConnectionManager::class.java.getDeclaredField("loopJob").apply { isAccessible = true }
        runBlocking { (field.get(ConnectionManager) as? Job)?.join() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun render(activity: android.app.Activity, name: String, width: Int = 411, height: Int = 891) {
        shadowOf(Looper.getMainLooper()).idle()
        val view = activity.findViewById<View>(android.R.id.content)
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val destination = File("build/ui-previews/$name.png")
        destination.parentFile!!.mkdirs()
        destination.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("UI should render content", destination.length() > 3000)
        bitmap.recycle()
    }

    private fun assertFrameCorners(view: PreviewImageView, source: Bitmap) {
        val rendered = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(rendered))
        val area = requireNotNull(RemoteTouch.frame(view.width, view.height, source.width, source.height))
        for (x in listOf(.04f, .96f)) for (y in listOf(.04f, .96f)) {
            val expected = source.getPixel((x * source.width).toInt(), (y * source.height).toInt())
            val actual = rendered.getPixel((area.left + x * area.width).toInt(), (area.top + y * area.height).toInt())
            assertEquals("Every corner of the source frame must stay visible", expected, actual)
        }
        rendered.recycle()
    }

    /** 该视图及其所有父级是否都可见：隐藏整行时按钮自身的 visibility 不变。 */
    private fun onScreen(view: View): Boolean {
        var current: View? = view
        while (current != null) {
            if (current.visibility != View.VISIBLE) return false
            current = current.parent as? View
        }
        return true
    }

    @Test fun cameraAndScreenPreviewSupportFullscreen() {
        stopConnection()
        listOf("camera" to "camera-fullscreen", "screen" to "screen-fullscreen").forEach { (kind, preview) ->
            val intent = Intent(RuntimeEnvironment.getApplication(), MediaActivity::class.java).putExtra("kind", kind)
            val controller = Robolectric.buildActivity(MediaActivity::class.java, intent).setup()
            val activity = controller.get()
            val root = activity.findViewById<View>(android.R.id.content)
            val image = activity.findViewById<View>(android.R.id.content).let { content ->
                fun find(view: View): View? = when {
                    view.contentDescription == "摄像头实时画面" || view.contentDescription == "电脑屏幕实时画面" -> view
                    view is android.view.ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { find(view.getChildAt(it)) }
                    else -> null
                }
                find(content) as PreviewImageView
            }
            assertFalse(activity.fullscreen)
            val source = Bitmap.createBitmap(320, if (kind == "camera") 240 else 180, Bitmap.Config.ARGB_8888)
            Canvas(source).apply {
                val halfWidth = source.width / 2f
                val halfHeight = source.height / 2f
                val paint = Paint()
                for (index in 0 until 4) {
                    paint.color = Color.rgb(36 + 28 * index, 73 + 12 * index, 95 - 12 * index)
                    val left = (index % 2) * halfWidth
                    val top = (index / 2) * halfHeight
                    drawRect(left, top, left + halfWidth, top + halfHeight, paint)
                }
            }
            image.showFrame(source)
            render(activity, "$kind-preview-portrait")
            assertFrameCorners(image, source)

            activity.showFullscreen(true)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Exit control must appear in fullscreen", activity.fullscreen)
            root.measure(View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(891, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 411, 891)
            assertTrue("Fullscreen preview must use the full height, was ${image.height}", image.height > 800)
            render(activity, preview)
            assertFrameCorners(image, source)
            render(activity, "$preview-landscape", width = 891, height = 411)
            assertFrameCorners(image, source)

            activity.showFullscreen(false)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(activity.fullscreen)
            assertTrue("Controls return after leaving fullscreen", onScreen(image))

            activity.showFullscreen(true)
            shadowOf(Looper.getMainLooper()).idle()
            activity.onBackPressedDispatcher.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("Back must leave fullscreen before closing the page", activity.fullscreen)
            assertFalse(activity.isFinishing)
            image.clearFrame()
            source.recycle()
            controller.pause().stop().destroy()
        }
    }

    @Test fun homeRoutesToScreenCameraKeyboardMessagesAndStorage() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        stopConnection()
        StubAgent().use { stub ->
            stub.install()
            val activity = controller.get()
            MainActivity::class.java.getDeclaredField("firewallChecked").apply { isAccessible = true }.setBoolean(activity, true)
            activity.onStatus(ConnectionManager.Status(state = ConnectionManager.State.CONNECTED, name = "个人电脑", host = "192.168.1.8", latencyMs = 12, paired = true))
            activity.onEvent("连接已就绪。选择上方功能，或在下方输入命令。", ConnectionManager.LogKind.INFO)
            // 首页已迁移到 Compose（miuix）：工具入口按名字驱动。
            val labels = activity.toolGroups.values.flatten().map { it.label }
            activity.openTool("远程桌面")
            assertEquals(DesktopActivity::class.java.name, shadowOf(activity).nextStartedActivity.component!!.className)
            assertFalse("Screen is consolidated into the desktop entry", labels.contains("屏幕"))
            val expected = mapOf("摄像头" to MediaActivity::class.java,
                "按键" to ControlActivity::class.java, "消息" to ControlActivity::class.java, "文件管理" to StorageActivity::class.java, "文件搜索" to FileSearchActivity::class.java)
            expected.forEach { (label, type) ->
                activity.openTool(label)
                assertEquals(type.name, shadowOf(activity).nextStartedActivity.component!!.className)
            }
            render(activity, "home")
            controller.pause().stop().destroy()
        }
    }

    @Test fun mediaNeverStartsCaptureOnPageOpen() {
        listOf("screen", "camera").forEach { kind ->
            val intent = Intent(RuntimeEnvironment.getApplication(), MediaActivity::class.java).putExtra("kind", kind)
            val controller = Robolectric.buildActivity(MediaActivity::class.java, intent).setup()
            val activity = controller.get()
            // 预览页已迁移到 Compose（miuix）：开页不取帧，停止与保存入口保持不可用。
            assertFalse("打开页面不应开始预览", activity.previewing)
            assertFalse(activity.canSave)
            render(activity, kind)
            controller.pause().stop().destroy()
        }
    }

    @Test fun keyboardRequiresConsentAndMessagePageRenders() {
        listOf("input", "message").forEach { kind ->
            val intent = Intent(RuntimeEnvironment.getApplication(), ControlActivity::class.java).putExtra("kind", kind)
            val controller = Robolectric.buildActivity(ControlActivity::class.java, intent).setup()
            val activity = controller.get()
            // 按键页已迁移到 Compose（miuix）：未取得控制前按键与文字入口不可用。
            if (kind == "input") assertFalse("未经同意不应取得键盘控制", activity.controlling)
            render(activity, kind)
            controller.pause().stop().destroy()
        }
    }

    @Test fun storageShowsDiskUsageAndDirectoriesBeforeFiles() {
        stopConnection()
        StubAgent().use { stub ->
            stub.install()
            // 文件管理页已迁移到 Compose（miuix）：目录内容按页面状态断言，目录排在文件前。
            val controller = Robolectric.buildActivity(StorageActivity::class.java).setup()
            val activity = controller.get()
            waitUntil { activity.visible.size == 3 }
            render(activity, "storage")
            assertEquals("Documents", activity.visible.first().optString("name"))
            assertTrue("目录应排在文件之前", activity.visible.first().optBoolean("dir"))
            controller.pause().stop().destroy()
        }
    }

    @Test fun keyboardStopsItsApprovedConnectionWhenPageCloses() {
        stopConnection()
        StubAgent().use { stub ->
            stub.install()
            val controller = Robolectric.buildActivity(ControlActivity::class.java,
                Intent(RuntimeEnvironment.getApplication(), ControlActivity::class.java).putExtra("kind", "input")).setup()
            val page = controller.get()
            page.begin()
            waitUntil { page.controlling }
            assertEquals("input", stub.requests.single { it.optString("cmd") == "session" }.optString("scope"))
            controller.pause().stop()
            shadowOf(Looper.getMainLooper()).idleFor(1,java.util.concurrent.TimeUnit.SECONDS)
            waitUntil { stub.requests.any { it.optString("cmd") == "session" && it.optString("action") == "end" } }
            assertEquals("approved-test-session", stub.requests.single { it.optString("action") == "end" }.optString("sid"))
            waitUntil { !page.controlling }
            controller.destroy()
        }
    }

    @Test fun cameraPreviewSurvivesInternalChildAndWaitsForCameraRecordingToFinish() {
        stopConnection()
        StubAgent().use { stub->
            stub.install()
            val parent=Robolectric.buildActivity(MediaActivity::class.java,Intent(RuntimeEnvironment.getApplication(),MediaActivity::class.java).putExtra("kind","camera")).setup()
            val activity=parent.get()
            activity.begin()
            waitUntil { activity.canSave }
            val child=Robolectric.buildActivity(android.app.Activity::class.java).setup()
            parent.pause().stop();stub.recordingActive=true
            shadowOf(Looper.getMainLooper()).idleFor(1500,java.util.concurrent.TimeUnit.MILLISECONDS)
            assertFalse(stub.requests.any { it.optString("action")=="end" })
            child.get().finish();child.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idleFor(1500,TimeUnit.MILLISECONDS)
            assertFalse("A slow return handoff must not end preview leases",stub.requests.any { it.optString("action")=="end" })
            parent.restart().start().resume()
            waitUntil { activity.note.contains("摄像头正在录制") }
            assertFalse(stub.requests.any { it.optString("action")=="end" })
            val before=stub.requests.count { it.optString("cmd")=="camera" && it.optString("action")!="list" }
            stub.recordingActive=false
            waitUntil { stub.requests.count { it.optString("cmd")=="camera" && it.optString("action")!="list" }>before }
            assertEquals(1,stub.requests.count { it.optString("cmd")=="session" && it.optString("action").isEmpty() })
            parent.pause().stop().destroy()
        }
    }


    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idleFor(10,java.util.concurrent.TimeUnit.MILLISECONDS)
            if (condition()) return
            Thread.sleep(20)
        }
        fail("Asynchronous UI action did not finish")
    }

    private class StubAgent : Closeable {
        val server = ServerSocket(0)
        val client = AgentClient("127.0.0.1", server.localPort)
        val requests = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        @Volatile var recordingActive=false
        private val jpeg=java.io.ByteArrayOutputStream().also { out->
            Bitmap.createBitmap(64,32,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG,80,out)
        }.toByteArray()
        private val worker = Thread {
            try {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    val output = socket.getOutputStream().bufferedWriter()
                    while (true) {
                        val line = input.readLine() ?: break
                        val request = JSONObject(line)
                        requests.add(request)
                        val result = JSONObject().put("ok", true).put("id", request.getInt("id"))
                        when (request.optString("cmd")) {
                            "capabilities" -> result.put("features", JSONArray(listOf("input","screen","camera","recordings")))
                            "camera" -> if(request.optString("action")=="list")result.put("devices",JSONArray().put(JSONObject().put("id",0).put("name","Test camera"))) else result.put("data",android.util.Base64.encodeToString(jpeg,android.util.Base64.NO_WRAP))
                            "screen" -> result.put("data",android.util.Base64.encodeToString(jpeg,android.util.Base64.NO_WRAP))
                            "recordings" -> result.put("recordings",JSONArray().apply { if(recordingActive)put(JSONObject().put("mode","camera").put("status","recording")) })
                            "session" -> result.put("sid", "approved-test-session").put("active", true)
                            "storage" -> result.put("home", "C:\\Users\\Public").put("drives", JSONArray()
                                .put(JSONObject().put("path", "C:\\").put("total", 256L * 1024 * 1024 * 1024)
                                    .put("free", 120L * 1024 * 1024 * 1024).put("percent", 53)))
                            "ls" -> result.put("path", request.optString("path", "C:\\Users\\Public")).put("items", JSONArray()
                                .put(JSONObject().put("name", "旅行照片.jpg").put("dir", false).put("size", 3456789).put("mtime", 1792700000))
                                .put(JSONObject().put("name", "Documents").put("dir", true).put("mtime", 1792700000))
                                .put(JSONObject().put("name", "会议纪要.txt").put("dir", false).put("size", 1245).put("mtime", 1792700000)))
                        }
                        output.write(result.toString() + "\n"); output.flush()
                    }
                }
            } catch (_: IOException) {}
        }.apply { isDaemon = true; start() }

        fun install() {
            runBlocking { withContext(Dispatchers.IO) { client.connect() } }
            ConnectionManager::class.java.getDeclaredField("client").apply { isAccessible = true }.set(ConnectionManager, client)
        }
        override fun close() { client.close(); server.close(); worker.join(2000) }
    }
}
