package com.aicode.lancmd

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.aicode.lancmd.net.AgentClient
import com.aicode.lancmd.net.ConnectionManager
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.Closeable
import java.io.File
import java.net.ServerSocket
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk=[33],application=Application::class,qualifiers="w411dp-h891dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NavigationDateUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var zone:TimeZone
    @Before fun before(){zone=TimeZone.getDefault();TimeZone.setDefault(TimeZone.getTimeZone("UTC"));disconnect()}
    @After fun after(){TimeZone.setDefault(zone);disconnect()}
    private fun disconnect(){ConnectionManager.stop();runBlocking { (ConnectionManager::class.java.getDeclaredField("loopJob").apply { isAccessible=true }.get(ConnectionManager) as? Job)?.join() };shadowOf(Looper.getMainLooper()).idle()}
    private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun buttons(v:View)=all(v).filterIsInstance<MaterialButton>()
    private fun latest()=ShadowDialog.getLatestDialog() as AlertDialog
    private fun waitFor(check:()->Boolean) { val end=System.currentTimeMillis()+8000;while(System.currentTimeMillis()<end){shadowOf(Looper.getMainLooper()).idle();if(check())return;Thread.sleep(10)};fail("UI did not settle") }
    private fun preview(v:View,name:String,height:Int=891) {
        v.measure(View.MeasureSpec.makeMeasureSpec(411,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));v.layout(0,0,411,height)
        val bitmap=Bitmap.createBitmap(411,height,Bitmap.Config.ARGB_8888);v.draw(Canvas(bitmap))
        File("build/ui-previews/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) };bitmap.recycle()
    }
    @Test fun multilineDiagnosticsOwnTheirDraftAcrossModeChangesAndRecreation() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            controller.get().commandLine = "ordinary draft"
            compose.onNodeWithContentDescription("选择命令环境").performClick()
            compose.onNodeWithText("多行诊断").performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement("memory\npool\ncounts")
            controller.recreate()
            compose.onNodeWithText("查询").assertIsDisplayed()
            assertEquals("memory\npool\ncounts", controller.get().diagnosticDraft)
            compose.onNodeWithContentDescription("选择命令环境").performClick()
            compose.onNodeWithText("CMD").performClick()
            assertEquals("ordinary draft", controller.get().commandLine)
            compose.onNodeWithText("发送").assertIsDisplayed()
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun homeToolCategoriesAndSearchSurviveRecreationAndBackNavigation() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val home = controller.get()
            home.commandLine = "echo draft"
            compose.onNodeWithText("发送").assertIsDisplayed()
            compose.onNodeWithText("工具库").performClick()
            compose.onNodeWithText("连接与网络").assertIsDisplayed()
            compose.onNodeWithText("快捷入口").assertIsDisplayed()
            compose.onNodeWithText("网络管理").performClick()
            assertEquals(NetworkManagementActivity::class.java.name, shadowOf(home).nextStartedActivity.component!!.className)
            compose.onNodeWithText("全部").assertDoesNotExist()
            preview(home.window.decorView, "tool-categories-small", 640)
            compose.onNodeWithText("文件与存储").performClick()
            compose.onNodeWithText("文件管理").assertIsDisplayed()
            preview(home.window.decorView, "home-file-category-small", 640)
            compose.onNodeWithContentDescription("返回工具分类").performClick()
            compose.onNodeWithText("应用与进程").performClick()
            compose.onNodeWithText("任务管理器").assertIsDisplayed()

            controller.recreate()
            compose.onNodeWithText("任务管理器").assertIsDisplayed()
            val search = compose.onNode(hasSetTextAction())
            search.performTextReplacement("USB")
            compose.onNodeWithText("U 盘与移动设备").assertIsDisplayed()
            search.performTextReplacement("WiFi")
            compose.onNodeWithText("网络管理").assertIsDisplayed()
            search.performTextReplacement("桌面背景")
            compose.onNodeWithText("桌面控制").assertIsDisplayed()
            compose.onNode(hasText("桌面背景") and !hasSetTextAction()).assertIsDisplayed()
            search.performTextReplacement("通配符")
            compose.onNodeWithText("文件搜索").assertIsDisplayed()
            controller.recreate()
            compose.onNodeWithText("文件搜索").assertIsDisplayed()
            controller.get().onBackPressedDispatcher.onBackPressed()
            compose.onNodeWithText("任务管理器").assertIsDisplayed()
            compose.onNodeWithText("控制台").performClick()
            assertEquals("echo draft", controller.get().commandLine)
            compose.onNodeWithText("发送").assertIsDisplayed()
            compose.onNodeWithText("工具库").performClick()
            compose.onNodeWithText("任务管理器").assertIsDisplayed()
            controller.get().onBackPressedDispatcher.onBackPressed()
            compose.onNodeWithText("应用与进程").assertIsDisplayed()
            compose.onNodeWithText("任务管理器").assertDoesNotExist()
            controller.get().onBackPressedDispatcher.onBackPressed()
            compose.onNodeWithText("发送").assertIsDisplayed()
        } finally {
            controller.pause().stop().destroy()
        }
    }
    @Test fun sharedToolSearchFindsDateWorkflowAndOpensFileManager() {
        val home = Robolectric.buildActivity(MainActivity::class.java).setup()
        ToolNavigator.show(home.get())
        assertEquals(ToolLibraryActivity::class.java.name, shadowOf(home.get()).nextStartedActivity.component!!.className)
        home.pause().stop().destroy()

        val library = Robolectric.buildActivity(ToolLibraryActivity::class.java).setup()
        val page = library.get()
        try {
            val search = compose.onNode(hasSetTextAction())
            search.performTextReplacement("没有这样的工具")
            compose.onNodeWithText("没有匹配的工具，请换个关键词。").assertIsDisplayed()
            search.performTextReplacement("日期")
            val result = compose.onNodeWithText("文件管理")
            result.assertIsDisplayed()
            preview(page.window.decorView, "tool-search-date")
            result.performClick()
            assertEquals(StorageActivity::class.java.name, shadowOf(page).nextStartedActivity.component!!.className)
            assertTrue(page.isFinishing)
        } finally {
            library.pause().stop().destroy()
        }
    }
    @Test fun groupedFileMenuEditsModifiedDateAndRejectsInvalidCalendarDate() {
        Stub().use { stub->
            // 文件管理页已迁移到 Compose（miuix）：分组菜单改用系统列表弹窗，分组不变。
            stub.install();val c=Robolectric.buildActivity(StorageActivity::class.java).setup();val a=c.get();val root=a.window.decorView
            waitFor { a.visible.any { it.optString("name")=="report.docx" } }
            val item=JSONObject().put("name","report.docx").put("mtime",1700000000).put("file_id","a".repeat(64))
            assertEquals(listOf("打开与预览","编辑与属性","传输与整理","删除"),a.menuGroups(item).keys.toList())
            a.act("最后修改日期",item)
            shadowOf(Looper.getMainLooper()).idle();val dialog=latest();val field=all(dialog.window!!.decorView).filterIsInstance<EditText>().single()
            assertTrue(buttons(dialog.window!!.decorView).any { it.text=="选择日期" });assertTrue(buttons(dialog.window!!.decorView).any { it.text=="选择时间" })
            field.setText("2025-02-30 10:20:30");dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();assertTrue(dialog.isShowing)
            assertFalse(stub.requests.any { it.optString("action")=="mtime" })
            field.setText("2025-03-08 10:20:30");preview(dialog.window!!.decorView,"modified-date-editor")
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            waitFor { a.note.contains("修改日期已保存") }
            val q=stub.requests.single { it.optString("action")=="mtime" }
            assertEquals(1741429230L,q.getDouble("modified").toLong());assertEquals("a".repeat(64),q.getString("file_id"))
            assertFalse(dialog.isShowing);c.pause().stop().destroy()
        }
    }
    @Test fun deviceFailureRemainsBesideItsCardAfterRefreshAndFiltering() {
        Stub().use { stub->
            // 隐私设备页已迁移到 Compose（miuix）：失败提示按设备编号留在该设备的卡片上，
            // 刷新和切换分类都不会把它挪到全局状态里。
            stub.install();val c=Robolectric.buildActivity(PrivacyDevicesActivity::class.java).setup()
            val page=c.get();val root=page.window.decorView
            waitFor { page.devices.isNotEmpty() && !page.busy }
            page.selectedKind="camera"
            val camera=page.devices.single { it.kind=="camera" }
            page.confirmToggle(camera);shadowOf(Looper.getMainLooper()).idle()
            latest().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            waitFor { page.feedback["camera"]?.first?.contains("驱动拒绝")==true && !page.busy }
            assertTrue("失败提示应标记为错误",page.feedback.getValue("camera").second)
            preview(root,"privacy-device-failure")
            page.selectedKind="microphone";shadowOf(Looper.getMainLooper()).idle()
            assertTrue("切换分类不丢弃该设备的结果",page.feedback.containsKey("camera"))
            page.selectedKind="camera";shadowOf(Looper.getMainLooper()).idle()
            assertTrue(page.feedback.getValue("camera").first.contains("驱动拒绝"))
            c.pause().stop().destroy()
        }
    }
    private class Stub:Closeable {
        private val server=ServerSocket(0);private val client=AgentClient("127.0.0.1",server.localPort)
        val requests=CopyOnWriteArrayList<JSONObject>()
        private val worker=Thread {
            try { server.accept().use { socket->
                val reader=socket.getInputStream().bufferedReader();val writer=socket.getOutputStream().bufferedWriter()
                while(true) {
                    val q=JSONObject(reader.readLine()?:break);val r=JSONObject().put("id",q.getInt("id")).put("ok",true)
                    when(q.optString("cmd")) {
                        "storage"->r.put("home","C:\\data").put("drives",JSONArray())
                        "ls"->r.put("path","C:\\data").put("items",JSONArray().put(JSONObject().put("name","report.docx").put("mtime",1700000000).put("file_id","a".repeat(64))))
                        "file_jobs"->r.put("jobs",JSONArray())
                        "privacy_devices"->{
                            if(q.optString("action")=="set_enabled")r.put("ok",false).put("error","驱动拒绝停用，其他程序仍在占用")
                            r.put("admin",true).put("items",JSONArray().put(JSONObject().put("id","camera").put("name","SC06").put("kind","camera").put("enabled",true).put("problem",0)).put(JSONObject().put("id","mic").put("name","Microphone").put("kind","microphone").put("enabled",true).put("problem",0).put("muted",false)))
                        }
                    }
                    requests.add(q);writer.write(r.toString()+"\n");writer.flush()
                }
            } } catch(_:Exception){}
        }.apply { isDaemon=true;start() }
        fun install(){runBlocking { client.connect() };ConnectionManager::class.java.getDeclaredField("client").apply { isAccessible=true }.set(ConnectionManager,client)}
        override fun close(){client.close();server.close();worker.join(2000)}
    }
}
