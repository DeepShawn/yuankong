package com.aicode.lancmd

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException

private const val HOME_HOST = "appassets.androidplatform.net"
private val homeOrigin = Uri.parse("https://$HOME_HOST")
private const val HOME_URL = "https://$HOME_HOST/liquid-ui/index.html"

internal enum class LiquidHomeAction(val key: String, val maxValueLength: Int = 0) {
    READY("ready"), CONSOLE("console"), TOOLS("tools"), COMPUTER("computer"), MORE("more"),
    OPEN_TOOL("openTool", 80), CATEGORY("category", 24), QUERY("query", 120), FILE_DELAY("fileDelay");

    companion object {
        fun parse(data: String): Pair<LiquidHomeAction, String>? {
            if (data.length > 1024) return null
            val request = runCatching { JSONObject(data) }.getOrNull() ?: return null
            val action = entries.firstOrNull { it.key == request.opt("action") } ?: return null
            val value = if (request.has("value")) request.opt("value") as? String ?: return null else ""
            return if (value.length <= action.maxValueLength) action to value else null
        }
    }
}

internal fun liquidHomeAsset(uri: Uri): Pair<String, String>? {
    if (uri.scheme != "https" || uri.encodedAuthority != HOME_HOST || uri.encodedQuery != null) return null
    val file = when (uri.encodedPath) {
        "/liquid-ui/index.html" -> "index.html" to "text/html"
        "/liquid-ui/home.js" -> "home.js" to "application/javascript"
        "/liquid-ui/home.css" -> "home.css" to "text/css"
        else -> return null
    }
    return "liquid-ui/${file.first}" to file.second
}

internal val liquidToolCatalog by lazy {
    JSONArray().apply {
        ToolNavigator.groups.forEach { (category, tools) ->
            put(JSONObject().put("id", category.name).put("title", category.title).put("examples", category.examples).put("tools", JSONArray().apply {
                tools.forEach { tool ->
                    put(JSONObject().put("title", tool.title).put("detail", tool.detail).put("keywords", tool.keywords))
                }
            }))
        }
    }
}

@Composable
internal fun LiquidHome(
    model: String,
    onAction: (LiquidHomeAction, String) -> Unit,
    onUnavailable: () -> Unit,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { context -> LiquidHomeView(context, onUnavailable) },
        modifier = modifier,
        onRelease = LiquidHomeView::release,
        update = { it.update(model, onAction) }
    )
}

private class LiquidHomeView(context: Context, onUnavailable: () -> Unit) : WebView(context) {
    private var port: WebMessagePort? = null
    private var model = "{}"
    private var onAction: ((LiquidHomeAction, String) -> Unit)? = null
    private var released = false
    private var ready = false
    private val readyTimeout = Runnable { if (!released && !ready) onUnavailable() }

    init {
        setBackgroundColor(Color.TRANSPARENT)
        settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                if (request.method == "GET") {
                    liquidHomeAsset(request.url)?.let { (asset, mime) ->
                        try {
                            return WebResourceResponse(mime, "UTF-8", context.assets.open(asset))
                        } catch (_: IOException) {
                            // The native workspace covers missing or unreadable assets.
                        }
                    }
                }
                return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(),
                    ByteArrayInputStream(ByteArray(0)))
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (released || url != HOME_URL || port != null) return
                val (nativePort, pagePort) = createWebMessageChannel()
                port = nativePort
                nativePort.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                    override fun onMessage(source: WebMessagePort, message: WebMessage) {
                        if (released || source != port) return
                        val (action, value) = LiquidHomeAction.parse(message.data.orEmpty()) ?: return
                        if (action == LiquidHomeAction.READY) {
                            ready = true
                            removeCallbacks(readyTimeout)
                        } else if (ready) {
                            onAction?.invoke(action, value)
                        }
                    }
                })
                postWebMessage(WebMessage(model, arrayOf(pagePort)), homeOrigin)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && !released) onUnavailable()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame && !released) onUnavailable()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (!released) onUnavailable()
                return true
            }
        }
        loadUrl(HOME_URL)
        postDelayed(readyTimeout, 5000)
    }

    fun update(newModel: String, action: (LiquidHomeAction, String) -> Unit) {
        onAction = action
        if (model != newModel) {
            model = newModel
            port?.postMessage(WebMessage(model))
        }
    }

    fun release() {
        released = true
        onAction = null
        removeCallbacks(readyTimeout)
        runCatching { port?.close() }
        port = null
        destroy()
    }
}
