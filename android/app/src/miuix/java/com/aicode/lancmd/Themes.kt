package com.aicode.lancmd

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import top.yukonga.miuix.kmp.theme.*

internal data class Appearance(
    val colorMode: ColorMode = ColorMode.SYSTEM,
    val highContrast: Boolean = false,
    val blurEnabled: Boolean = true,
    val smoothCorners: Boolean = true
)

internal fun readAppearance(prefs: SharedPreferences): Appearance {
    // Earlier builds of this package saved the two common settings in the shared editor.
    val mode = prefs.getString("miuix_mode", null) ?: prefs.getString("tessera_color", null)
    val contrastKey = if (prefs.contains("miuix_contrast")) "miuix_contrast" else "tessera_contrast"
    return Appearance(
        colorMode = ColorMode.entries.firstOrNull { it.name == mode } ?: ColorMode.SYSTEM,
        highContrast = prefs.getBoolean(contrastKey, false),
        blurEnabled = prefs.getBoolean("miuix_blur", true),
        smoothCorners = prefs.getBoolean("miuix_smooth_corners", true)
    )
}

internal fun writeAppearance(prefs: SharedPreferences, appearance: Appearance) {
    prefs.edit {
        putString("miuix_mode", appearance.colorMode.name)
        putBoolean("miuix_contrast", appearance.highContrast)
        putBoolean("miuix_blur", appearance.blurEnabled)
        putBoolean("miuix_smooth_corners", appearance.smoothCorners)
    }
}

// Some renderers report shader support but cannot compile the OS4 color uniforms.
internal val supportsMaterials by lazy {
    Build.VERSION.SDK_INT >= 33 && isRuntimeShaderSupported() && runCatching {
        android.graphics.RuntimeShader("layout(color) uniform half4 tint; half4 main(float2 p) { return tint; }")
    }.isSuccess
}

internal val LocalPageBackdrop = staticCompositionLocalOf<Backdrop?> { null }
internal val LocalBlurEnabled = staticCompositionLocalOf { false }

private val day = lightColorScheme()
private val night = darkColorScheme()
private val contrastDay = day.copy(
    primary = Color(0xFF004EBD), onSurfaceSecondary = Color.Black,
    onSurfaceVariantSummary = Color(0xFF343434), onBackgroundVariant = Color(0xFF424242),
    outline = Color(0xFF636363), dividerLine = Color(0xFF797979)
)
private val contrastNight = night.copy(
    primary = Color(0xFF8EBBFF), onPrimary = Color.Black,
    onSurface = Color.White, onSurfaceSecondary = Color.White,
    onSurfaceVariantSummary = Color(0xFFF0F0F0), onBackgroundVariant = Color(0xFFE6E6E6),
    outline = Color(0xFFBEBEBE), dividerLine = Color(0xFF949494)
)

object Themes {
    internal fun dark(context: Context, mode: ColorMode = Prefs.appearance(context).colorMode) = when (mode) {
        ColorMode.SYSTEM -> context.applicationContext.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        ColorMode.LIGHT -> false
        ColorMode.DARK -> true
    }

    internal fun systemContrast(context: Context) = Build.VERSION.SDK_INT >= 34 &&
        (context.getSystemService(UiModeManager::class.java)?.contrast ?: 0f) >= .5f

    /** The drawing board, camera preview and other custom Android views share the OS4 palette. */
    fun color(context: Context, id: Int): Int {
        val appearance = Prefs.appearance(context)
        val dark = dark(context, appearance.colorMode)
        val strong = appearance.highContrast || systemContrast(context)
        val scheme = when {
            dark -> if (strong) contrastNight else night
            else -> if (strong) contrastDay else day
        }
        return when (id) {
            R.color.bg -> scheme.surface
            R.color.surface -> scheme.surfaceContainer
            R.color.surface_variant -> scheme.surfaceContainerHigh
            R.color.surface_high -> scheme.surfaceContainerHighest
            R.color.outline -> scheme.outline
            R.color.outline_soft -> scheme.dividerLine
            R.color.text -> scheme.onSurface
            R.color.dim -> scheme.onSurfaceVariantSummary
            R.color.overlay -> scheme.windowDimming
            R.color.accent, R.color.accent_2 -> scheme.primary
            R.color.accent_dim -> scheme.tertiaryContainerVariant
            R.color.accent_glow -> scheme.primary.copy(alpha = .20f)
            R.color.on_accent -> scheme.onPrimary
            R.color.danger -> scheme.error
            else -> return ContextCompat.getColor(context, id)
        }.toArgb()
    }
}

internal fun darkCanvasColor() = night.surface

@Composable
internal fun LanCmdTheme(
    appearance: Appearance = Prefs.appearance(LocalContext.current),
    dialogWindow: Boolean = false,
    content: @Composable () -> Unit
) {
    MiuixAppearance(appearance) {
        val blur = LocalBlurEnabled.current
        val colors = MiuixTheme.colorScheme
        val page = if (blur && !dialogWindow) rememberLayerBackdrop() else null
        CompositionLocalProvider(
            LocalTextSelectionColors provides TextSelectionColors(colors.primary, colors.primary.copy(alpha = .24f)),
            LocalPageBackdrop provides page
        ) {
            // The popup host stays outside the page recording. Menus can sample the whole
            // page (including navigation) without sampling themselves.
            MiuixScaffold(contentWindowInsets = WindowInsets(0), containerColor = Color.Transparent) {
                val layer = if (page != null) Modifier.layerBackdrop(page) else Modifier
                Box(layer.fillMaxSize().background(if (dialogWindow) Color.Transparent else colors.surface)) { content() }
            }
        }
    }
}

@Composable
internal fun MiuixAppearance(appearance: Appearance, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = remember(appearance.colorMode, LocalConfiguration.current.uiMode) {
        Themes.dark(context, appearance.colorMode)
    }
    val strong = appearance.highContrast || Themes.systemContrast(context)
    val controller = remember(dark, strong) {
        ThemeController(
            colorSchemeMode = if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light,
            lightColors = if (strong) contrastDay else day,
            darkColors = if (strong) contrastNight else night
        )
    }
    val blur = appearance.blurEnabled && supportsMaterials
    CompositionLocalProvider(
        LocalSquircleEnabled provides (appearance.smoothCorners && supportsMaterials),
        LocalBlurEnabled provides blur
    ) {
        MiuixTheme(controller = controller, content = content)
    }
}
