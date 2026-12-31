package com.aicode.lancmd

import android.os.Build
import android.os.Bundle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.RadioButtonPreference

class AppearanceActivity : WorkspaceActivity() {
    private var draft by mutableStateOf(Appearance())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val saved = Prefs.appearance(this)
        draft = saved.copy(
            colorMode = ColorMode.entries.firstOrNull { it.name == savedInstanceState?.getString("mode") } ?: saved.colorMode,
            highContrast = savedInstanceState?.getBoolean("contrast", saved.highContrast) ?: saved.highContrast,
            blurEnabled = savedInstanceState?.getBoolean("blur", saved.blurEnabled) ?: saved.blurEnabled,
            smoothCorners = savedInstanceState?.getBoolean("smooth", saved.smoothCorners) ?: saved.smoothCorners
        )
        // Apply the draft to the real page, including all controls, without writing it until Apply.
        content(appearance = { draft }) {
            val light = !Themes.dark(this@AppearanceActivity, draft.colorMode)
            val background = MiuixTheme.colorScheme.surface.toArgb()
            LaunchedEffect(light, background) {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
                if (Build.VERSION.SDK_INT < 35) {
                    @Suppress("DEPRECATION")
                    window.statusBarColor = background
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = if (Build.VERSION.SDK_INT < 26) darkCanvasColor().toArgb() else background
                }
            }
            Scaffold(topBar = { WorkspaceHeader("外观主题", ::onBack) }) {
                Column(Modifier.widthIn(max = 820.dp).fillMaxSize().padding(horizontal = 16.dp)) {
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val wide = maxWidth >= 650.dp
                        Row(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(Modifier.weight(1f)) {
                                Modes()
                                if (!wide) Effects()
                            }
                            if (wide) Column(Modifier.weight(1f)) { Effects() }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Action("取消", modifier = Modifier.weight(1f), onClick = ::finish)
                        Action("应用", primary = true, modifier = Modifier.weight(1f)) {
                            if (draft != Prefs.appearance(this@AppearanceActivity)) {
                                Prefs.saveAppearance(this@AppearanceActivity, draft)
                                setResult(RESULT_OK)
                            }
                            finish()
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Modes() {
        SmallTitle(text = "颜色模式")
        Card(Modifier.fillMaxWidth().selectableGroup()) {
            for (mode in ColorMode.entries) {
                val active = mode == draft.colorMode
                RadioButtonPreference(
                    title = mode.label, selected = active, modifier = Modifier.semantics { selected = active },
                    onClick = { draft = draft.copy(colorMode = mode) }
                )
            }
        }
    }

    @Composable
    private fun Effects() {
        SmallTitle(text = "显示效果")
        val systemContrast = Themes.systemContrast(this@AppearanceActivity)
        Card(Modifier.fillMaxWidth()) {
            SuperSwitch(
                title = "高对比度", checked = draft.highContrast || systemContrast,
                enabled = !systemContrast,
                summary = if (systemContrast) "已由系统开启" else "加深文字和分隔线的对比",
                onCheckedChange = { draft = draft.copy(highContrast = it) }
            )
            SuperSwitch(
                title = "玻璃模糊", checked = draft.blurEnabled && supportsMaterials, enabled = supportsMaterials,
                summary = if (supportsMaterials) "让导航和弹出菜单透出背景" else "当前设备使用纯色背景",
                onCheckedChange = { draft = draft.copy(blurEnabled = it) }
            )
            SuperSwitch(
                title = "平滑圆角", checked = draft.smoothCorners && supportsMaterials, enabled = supportsMaterials,
                summary = if (supportsMaterials) "让卡片与控件边缘过渡更柔和" else "当前设备使用标准圆角",
                onCheckedChange = { draft = draft.copy(smoothCorners = it) }
            )
        }
        Note("当前页面会实时预览，点按「应用」后保存。", Modifier.padding(10.dp))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("mode", draft.colorMode.name)
        outState.putBoolean("contrast", draft.highContrast)
        outState.putBoolean("blur", draft.blurEnabled)
        outState.putBoolean("smooth", draft.smoothCorners)
        super.onSaveInstanceState(outState)
    }
}
