package com.aicode.lancmd

import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.stylusHoverIcon
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.aicode.lancmd.net.AgentClient
import com.aicode.lancmd.net.ConnectionManager
import com.tesseraui.TesseraDarkColors
import com.tesseraui.foundation.pillGap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Shared Android page lifecycle and layout. */
abstract class WorkspaceActivity : AppCompatActivity() {
    /** 打开页面时的连接，操作不会跟随电脑切换。 */
    protected val origin: AgentClient? by lazy { runCatching { ConnectionManager.sessionClient() }.getOrNull() }

    protected val noteText = mutableStateOf("")
    protected val noteFailed = mutableStateOf(false)

    override fun attachBaseContext(newBase: Context) {
        delegate.localNightMode = when (Prefs.appearance(newBase).colorMode) {
            ColorMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ColorMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ColorMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        }
        super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val light = !Themes.dark(this)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
        // 让系统栏与页面背景连成一片；导航栏不再额外压一层灰色遮罩。
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        }
        if (android.os.Build.VERSION.SDK_INT < 26 && light) window.navigationBarColor = TesseraDarkColors.bgCanvas.toArgb()
        AppVisibility.install(application)
        origin
        EntryMotion.enter(this, savedInstanceState)
    }

    override fun finish() {
        val returningToPage = !isTaskRoot
        super.finish()
        if (returningToPage) EntryMotion.exit(this)
    }

    /** 用 Compose 作为页面内容，不引入 activity-compose 依赖。 */
    protected fun content(body: @Composable () -> Unit) {
        setContentView(ComposeView(this).apply {
            layoutParams = ViewGroup.LayoutParams(-1, -1)
            setContent { LanCmdTheme { body() } }
        })
    }

    /** Standard scrollable workspace. */
    @Composable
    protected fun Page(title: String, content: @Composable ColumnScope.() -> Unit) {
        Scaffold(topBar = { WorkspaceHeader(title, { onBack() }) }) {
            Column(
                modifier = Modifier.widthIn(max = 900.dp).fillMaxSize().verticalScroll(rememberScrollState())
            ) {
                StatusNote(noteText.value, noteFailed.value)
                content()
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    /**
     * 不滚动的页面骨架：内容自己分配高度，用于画面要占满剩余空间的页面
     * （远程桌面）。状态提示同样在顶部。
     */
    @Composable
    protected fun FixedPage(
        title: String,
        actions: @Composable () -> Unit = {},
        content: @Composable ColumnScope.() -> Unit
    ) {
        Scaffold(topBar = { WorkspaceHeader(title, { onBack() }, actions) }) {
            Column(Modifier.fillMaxSize().padding(bottom = 6.dp)) {
                StatusNote(noteText.value, noteFailed.value)
                content()
            }
        }
    }

    /** Large management lists render only visible rows. */
    @Composable
    protected fun ListPage(title: String, content: LazyListScope.() -> Unit) {
        Scaffold(topBar = { WorkspaceHeader(title, { onBack() }) }) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 1000.dp).fillMaxSize(),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                item { StatusNote(noteText.value, noteFailed.value) }
                content()
            }
        }
    }

    /** 顶栏返回键的行为，子类可覆盖（例如先提示未保存内容）。 */
    protected open fun onBack() {
        finish()
    }

    /** 当前状态提示，供测试读取（Compose 文本不在 View 树里）。 */
    internal val note: String get() = noteText.value

    protected fun status(text: String, failed: Boolean = false) {
        noteText.value = text
        noteFailed.value = failed
    }

    // Only explicit, foreground connections may offer to trust a new host.
    private var pendingTrust: Target? = null

    protected fun connectComputer(target: Target): Boolean {
        val changed = ConnectionManager.selectTarget(this, target)
        pendingTrust = target.takeIf { changed }
        return changed
    }

    internal fun offerTrust(s: ConnectionManager.Status) {
        val target = pendingTrust ?: return
        if (s.host != target.host || s.port != target.port) return
        if (s.connected) pendingTrust = null
        val pin = s.untrustedPin ?: return
        if (s.state != ConnectionManager.State.WAITING || !lifecycle.currentState.isAtLeast(
                androidx.lifecycle.Lifecycle.State.STARTED)) return
        pendingTrust = null
        showTrustDialog(target, pin)
    }

    internal fun showTrustDialog(target: Target, pin: String) {
        val input = dialogInput(hint = "8 位一次性配对码").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(android.text.InputFilter.LengthFilter(8))
            isSaveEnabled = false
        }
        val shortPin = pin.take(16).chunked(4).joinToString(" ")
        val dialog = WorkspaceDialog.Builder(this).setTitle("信任这台电脑？")
            .setMessage("${target.host}:${target.port}\n电脑指纹  $shortPin\n\n" +
                "在电脑启动面板点「添加手机」。确认指纹一致再输入配对码，指纹不符请取消。")
            .setView(input).focusInput(input).setNegativeButton("取消", null)
            .setPositiveButton("信任并连接", null).create()
        dialog.setOnShowListener {
            val submit = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            val cancel = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE)
            submit.setOnClickListener {
                val code = input.text.toString()
                if (!code.matches(Regex("[0-9]{8}"))) {
                    input.error = "请输入 8 位数字"
                    return@setOnClickListener
                }
                submit.isEnabled = false
                cancel.isEnabled = false
                dialog.setCancelable(false)
                submit.text = "正在配对…"
                input.text.clear()
                task {
                    try {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.aicode.lancmd.net.ClientTls.enroll(
                                target.host, target.port, pin, code, ConnectionManager.physicalNetwork()
                            )
                        }
                        Prefs.trustHost(this@WorkspaceActivity, pin)
                        dialog.dismiss()
                        ConnectionManager.retryNow()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        input.error = e.message ?: "请在电脑点「添加手机」后重试"
                    } finally {
                        submit.isEnabled = true
                        cancel.isEnabled = true
                        dialog.setCancelable(true)
                        submit.text = "信任并连接"
                    }
                }
            }
        }
        dialog.show()
    }

    private fun px(value: Int) = (value * resources.displayMetrics.density).toInt()

    /**
     * 供系统确认框内使用的输入框。确认与删除一类的弹窗仍用系统对话框，
     * 这里让其中的控件与页面外观一致。
     */
    protected fun dialogInput(
        hint: String = "",
        text: String = "",
        singleLine: Boolean = true,
        enabled: Boolean = true
    ): android.widget.EditText = android.widget.EditText(this).apply {
        this.hint = hint
        setText(text)
        isEnabled = enabled
        if (singleLine) setSingleLine()
        Themes.styleInput(this)
        textSize = 14f
    }

    /** 供系统确认框内使用的下拉框。 */
    protected fun dialogSpinner(items: List<String>, selected: Int = 0): android.widget.Spinner =
        android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(
                this@WorkspaceActivity,
                android.R.layout.simple_spinner_dropdown_item,
                items
            )
            if (selected in items.indices) setSelection(selected)
            setBackgroundResource(R.drawable.input_bg)
            minimumHeight = px(48)
            setPadding(px(14), paddingTop, px(14), paddingBottom)
        }

    /** 供系统确认框内使用的按钮。 */
    protected fun dialogButton(text: String, onClick: () -> Unit) =
        com.google.android.material.button.MaterialButton(this).apply {
            this.text = text
            minHeight = px(48)
            setTextColor(Themes.color(this@WorkspaceActivity, R.color.accent))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                Themes.color(this@WorkspaceActivity, R.color.surface_variant)
            )
            cornerRadius = px(Themes.corner(context))
            isAllCaps = false
            setOnClickListener { onClick() }
        }

    /** 系统确认框内的纵向容器。 */
    protected fun dialogBox(): android.widget.LinearLayout = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(px(20), 0, px(20), 0)
    }

    protected fun task(block: suspend () -> Unit): Job = lifecycleScope.launch(com.aicode.lancmd.net.DelayNotice { status(it) }) {
        try { block() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { status(e.message ?: "操作失败", true) }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ActionRow(content: @Composable RowScope.() -> Unit) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 3.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = (maxWidth.value / (69f * scale)).toInt().coerceIn(1, 6),
            horizontalArrangement = Arrangement.spacedBy(pillGap),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) { content() }
    }
}

/**
 * 承载一个自绘 View（画面、画板、虚拟键盘）。
 *
 * 每个节点自带容器，并在 update 时把 [view] 搬进来：同一个 View 实例可能出现在
 * 界面的不同分支（例如全屏与非全屏），直接交给 AndroidView 的 factory 会让它
 * 同时挂在两个节点上，然后被反复 attach / detach。
 */
@Composable
fun HostedView(view: View, modifier: Modifier = Modifier) {
    // Compose resolves hover icons before the embedded View on some input
    // paths. Apply the same empty icon here, scoped to the remote picture.
    val hostedModifier = if (view is RemoteScreenView) {
        val hidden = PointerIcon(android.view.PointerIcon.TYPE_NULL)
        modifier.pointerHoverIcon(hidden, overrideDescendants = true)
            .stylusHoverIcon(hidden, overrideDescendants = true)
    } else modifier
    AndroidView(
        factory = { FrameLayout(it) },
        modifier = hostedModifier,
        update = { host ->
            if (view.parent !== host) {
                (view.parent as? ViewGroup)?.removeView(view)
                host.removeAllViews()
                // Keyboards measure all rows naturally inside their scrollable workspace.
                host.addView(view, ViewGroup.LayoutParams(-1, if (view is VirtualKeyboard) -2 else -1))
            }
        }
    )
}
