package com.aicode.lancmd

import android.content.Context
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.doOnDetach
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** WindowManager overlays have no Activity to own their composition. */
private class AlertOwner : SavedStateRegistryOwner {
    override val lifecycle = LifecycleRegistry(this)
    private val state = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = state.savedStateRegistry

    init {
        state.performRestore(null)
        lifecycle.currentState = Lifecycle.State.RESUMED
    }
}

internal fun cameraAlertView(app: Context, title: String, detail: String, fullScreen: Boolean, dismiss: () -> Unit): View {
    val owner = AlertOwner()
    return ComposeView(app).apply {
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        doOnDetach { owner.lifecycle.currentState = Lifecycle.State.DESTROYED }
        setContent {
            MiuixAppearance(Prefs.appearance(app)) {
                Card(Modifier.fillMaxWidth(), cornerRadius = if (fullScreen) 0.dp else 28.dp) {
                    val size = if (fullScreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
                    Column(
                        size.verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        MiuixText(title, textAlign = TextAlign.Center, style = MiuixTheme.textStyles.title2)
                        MiuixText(detail, Modifier.padding(vertical = 16.dp), textAlign = TextAlign.Center,
                            color = secondaryTextColor(), style = MiuixTheme.textStyles.body1)
                        Action("关闭", primary = true, modifier = Modifier.fillMaxWidth(), onClick = dismiss)
                    }
                }
            }
        }
    }
}
