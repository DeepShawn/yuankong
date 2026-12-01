package com.aicode.lancmd

import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tesseraui.Tessera
import com.tesseraui.TesseraSpace
import com.tesseraui.TesseraText
import com.tesseraui.components.TesseraTag
import com.tesseraui.components.TesseraTone
import com.tesseraui.foundation.TesseraShape
import com.tesseraui.icons.TesseraIcons

class AppearanceActivity : WorkspaceActivity() {
    private var draft by mutableStateOf(Appearance())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val stored = Prefs.appearance(this)
        draft = Appearance(
            shape = TesseraShape.entries.firstOrNull { it.name == savedInstanceState?.getString("shape") } ?: stored.shape,
            colorMode = ColorMode.entries.firstOrNull { it.name == savedInstanceState?.getString("mode") } ?: stored.colorMode,
            highContrast = savedInstanceState?.getBoolean("contrast", stored.highContrast) ?: stored.highContrast
        )
        content { AppearanceScreen() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("shape", draft.shape.name)
        outState.putString("mode", draft.colorMode.name)
        outState.putBoolean("contrast", draft.highContrast)
        super.onSaveInstanceState(outState)
    }

    @Composable
    private fun AppearanceScreen() = Scaffold(topBar = { WorkspaceHeader("外观主题", ::onBack) }) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                Preview()
                SectionCard("界面形状") {
                    ActionRow {
                        TesseraShape.entries.forEach { shape ->
                            SelectionAction(shape.label, selected = draft.shape == shape, modifier = Modifier.weight(1f)) {
                                draft = draft.copy(shape = shape)
                            }
                        }
                    }
                }
                SectionCard("配色") {
                    ActionRow {
                        ColorMode.entries.forEach { mode ->
                            SelectionAction(mode.label, selected = draft.colorMode == mode, modifier = Modifier.weight(1f)) {
                                draft = draft.copy(colorMode = mode)
                            }
                        }
                    }
                    SuperSwitch(
                        checked = draft.highContrast,
                        onCheckedChange = { draft = draft.copy(highContrast = it) },
                        title = "增强对比度"
                    )
                }
            }
            SectionCard {
                ActionRow {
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

    @Composable
    private fun Preview() {
        SectionLabel("外观预览", Modifier.padding(start = 20.dp, top = 6.dp, bottom = 3.dp))
        LanCmdTheme(draft) {
            Box(Modifier.fillMaxWidth().padding(horizontal = TesseraSpace.s3).background(Tessera.colors.bgCanvas)) {
                SectionCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(TesseraSpace.s3),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconTile(TesseraIcons.Sidebar)
                        Column(Modifier.weight(1f)) {
                            TesseraText("我的电脑", style = Tessera.type.title3)
                            TesseraText("局域网设备", style = Tessera.type.caption, color = Tessera.colors.textSecondary)
                        }
                        TesseraTag("在线", tone = TesseraTone.Success)
                    }
                    if (draft.shape == TesseraShape.Flow && Tessera.shape != TesseraShape.Flow) {
                        Note("当前设备或系统设置使用圆融效果。")
                    }
                }
            }
        }
    }
}
