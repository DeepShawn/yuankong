package com.aicode.lancmd

import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.tesseraui.Tessera
import com.tesseraui.TesseraSpace
import com.tesseraui.TesseraRadius
import com.tesseraui.TesseraRound
import com.tesseraui.TesseraText
import com.tesseraui.components.TesseraTag
import com.tesseraui.components.TesseraTone
import com.tesseraui.foundation.TesseraShape
import com.tesseraui.foundation.shapeOf
import com.tesseraui.icons.TesseraIcons

/** Appearance options for the native pages shared by TesseraUI and LiquidUI. */
class AppearanceActivity : WorkspaceActivity() {
    private var draft by mutableStateOf(Appearance())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val stored = Prefs.appearance(this)
        draft = stored.copy(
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
        Column(Modifier.widthIn(max = 980.dp).fillMaxSize()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (maxWidth >= 680.dp) {
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                            Preview()
                        }
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                            AppearanceOptions()
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Preview()
                        AppearanceOptions()
                    }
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
    private fun AppearanceOptions() {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            SectionLabel("界面形状", Modifier.padding(start = 4.dp, bottom = 7.dp))
            ActionRow {
                TesseraShape.entries.forEach { shape ->
                    SelectionAction(shape.label, selected = draft.shape == shape, modifier = Modifier.weight(1f)) {
                        draft = draft.copy(shape = shape)
                    }
                }
            }
            SectionLabel("配色", Modifier.padding(start = 4.dp, top = 18.dp, bottom = 7.dp))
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
                title = "增强对比度",
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }

    @Composable
    private fun Preview() {
        SectionLabel("外观预览", Modifier.padding(start = 20.dp, top = 8.dp, bottom = 7.dp))
        LanCmdTheme(draft) {
            val colors = Tessera.colors
            val terminal = consoleColors()
            Column(
                Modifier.fillMaxWidth().padding(horizontal = TesseraSpace.s3)
                    .clip(shapeOf(TesseraRadius.lg, TesseraRound.card))
                    .background(colors.bgCanvas).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().clip(shapeOf(TesseraRadius.md, TesseraRound.row))
                        .background(colors.bgSurface).padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconTile(TesseraIcons.Sidebar)
                    TesseraText("我的电脑", Modifier.weight(1f), style = Tessera.type.label)
                    TesseraTag("在线", tone = TesseraTone.Success)
                }
                TesseraText(
                    "09:41:18  连接测试成功",
                    Modifier.fillMaxWidth().clip(shapeOf(TesseraRadius.md, TesseraRound.row))
                        .background(terminal.bgSurface).padding(horizontal = 12.dp, vertical = 15.dp),
                    style = Tessera.type.bodySm.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                    color = terminal.textPrimary
                )
                if (draft.shape == TesseraShape.Flow && Tessera.shape != TesseraShape.Flow) {
                    Note("流韵在当前设备上显示为圆融。")
                }
            }
        }
    }
}
