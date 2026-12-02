package com.aicode.lancmd

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class LiquidHomeTest {
    @Test
    fun onlyPackagedUiContentCanLoadInTheWebView() {
        val assets = ApplicationProvider.getApplicationContext<Context>().assets
        val origin = "https://appassets.androidplatform.net"
        for (name in listOf("index.html", "home.js", "home.css")) {
            val local = requireNotNull(liquidHomeAsset(Uri.parse("$origin/liquid-ui/$name")))
            assertEquals("liquid-ui/$name", local.first)
            assets.open(local.first).use { assertTrue(it.read() >= 0) }
        }
        val rejected = listOf(
            "http://appassets.androidplatform.net/liquid-ui/index.html",
            "https://appassets.androidplatform.net.example.com/liquid-ui/home.js",
            "$origin:443/liquid-ui/home.js",
            "$origin/liquid-ui/%69ndex.html",
            "$origin/liquid-ui/../index.html",
            "$origin/liquid-ui/home.js?redirect=1",
            "file:///android_asset/liquid-ui/home.js"
        )
        rejected.forEach { assertNull(it, liquidHomeAsset(Uri.parse(it))) }
    }

    @Test
    fun pageMessagesHaveABoundedNavigationContract() {
        assertEquals(LiquidHomeAction.OPEN_TOOL to "文件管理",
            LiquidHomeAction.parse("""{"action":"openTool","value":"文件管理"}"""))
        assertEquals(LiquidHomeAction.COMPUTER to "", LiquidHomeAction.parse("""{"action":"computer"}"""))
        assertNotNull(LiquidHomeAction.parse("""{"action":"query","value":"网络"}"""))
        assertNull(LiquidHomeAction.parse("""{"action":"rpc","value":"anything"}"""))
        assertNull(LiquidHomeAction.parse("""{"action":"computer","value":"hostname"}"""))
        assertNull(LiquidHomeAction.parse("""{"action":"openTool","value":{"tool":"文件管理"}}"""))
        assertNull(LiquidHomeAction.parse("""{"action":"query","value":"${"x".repeat(121)}"}"""))
    }

    @Test
    fun publishedToolsFollowTheNativeDirectory() {
        val tools = (0 until liquidToolCatalog.length()).flatMap { group ->
            val items = liquidToolCatalog.getJSONObject(group).getJSONArray("tools")
            (0 until items.length()).map { items.getJSONObject(it).getString("title") }
        }
        assertEquals(ToolNavigator.groups.values.flatten().map { it.title }, tools)
        assertEquals(tools.size, tools.toSet().size)
    }
}
