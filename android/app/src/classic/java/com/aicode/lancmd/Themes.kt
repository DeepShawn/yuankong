package com.aicode.lancmd

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import com.tesseraui.TesseraColors
import com.tesseraui.TesseraDarkColors
import com.tesseraui.TesseraDarkHighContrastColors
import com.tesseraui.TesseraLightColors
import com.tesseraui.TesseraLightHighContrastColors
import com.tesseraui.foundation.TesseraShape

internal data class Appearance(
    val shape: TesseraShape = TesseraShape.Tile,
    val colorMode: ColorMode = ColorMode.SYSTEM,
    val highContrast: Boolean = false
)

internal val TesseraShape.label: String
    get() = when (this) {
        TesseraShape.Tile -> "拼贴"
        TesseraShape.Round -> "圆融"
        TesseraShape.Flow -> "流韵"
    }

object Themes {
    internal fun dark(context: Context, mode: ColorMode = Prefs.appearance(context).colorMode): Boolean =
        when (mode) {
            ColorMode.SYSTEM ->
                context.applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            ColorMode.LIGHT -> false
            ColorMode.DARK -> true
        }

    internal fun highContrast(context: Context): Boolean =
        Prefs.appearance(context).highContrast ||
            (Build.VERSION.SDK_INT >= 34 && (context.getSystemService(UiModeManager::class.java)?.contrast ?: 0f) >= .5f)

    private fun palette(context: Context): TesseraColors = when {
        dark(context) && highContrast(context) -> TesseraDarkHighContrastColors
        dark(context) -> TesseraDarkColors
        highContrast(context) -> TesseraLightHighContrastColors
        else -> TesseraLightColors
    }

    /** Themes native editors, process lists, and custom drawing with the same tokens as Compose. */
    fun color(context: Context, id: Int): Int {
        val c = palette(context)
        val color = when (id) {
            R.color.bg -> c.bgCanvas
            R.color.surface -> c.bgSurface
            R.color.surface_variant -> c.fillDefault.compositeOver(c.bgSurface)
            R.color.surface_high -> c.bgElevated
            R.color.outline -> c.borderStrong
            R.color.outline_soft -> c.borderSubtle
            R.color.text -> c.textPrimary
            R.color.dim -> c.textSecondary
            R.color.overlay -> c.bgScrim
            R.color.accent -> c.accentText
            R.color.accent_2 -> c.accentControl
            R.color.accent_dim -> c.accentSubtle.compositeOver(c.bgSurface)
            R.color.accent_glow -> c.focusGlow
            R.color.on_accent -> c.textOnSolid
            R.color.danger -> c.dangerText
            R.color.warn -> c.warningText
            R.color.ok -> c.successText
            else -> return ContextCompat.getColor(context, id)
        }
        return color.toArgb()
    }

    internal fun actionColor(context: Context): Int = palette(context).accentSolid.toArgb()

    internal fun corner(context: Context, tile: Int = 12, round: Int = 22): Int =
        when (Prefs.appearance(context).shape) {
            TesseraShape.Tile -> tile
            TesseraShape.Round, TesseraShape.Flow -> round
        }

    internal fun styleInput(view: android.widget.EditText) {
        val density = view.resources.displayMetrics.density
        val context = view.context
        val palette = palette(context)
        val radius = corner(context) * density
        fun background(focused: Boolean) = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = radius
            setColor(
                (if (focused) palette.bgSurface else palette.fillDefault.compositeOver(palette.bgSurface)).toArgb()
            )
            val border = if (focused) palette.focusRing else palette.borderField
            if (border.alpha > 0f) setStroke(density.toInt().coerceAtLeast(1), border.toArgb())
        }
        view.background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), background(true))
            addState(intArrayOf(), background(false))
        }
        view.setTextColor(palette.textPrimary.toArgb())
        view.setHintTextColor(palette.textTertiary.toArgb())
        view.highlightColor = ColorUtils.compositeColors(palette.selection.toArgb(), palette.bgSurface.toArgb())
        view.setPadding((12 * density).toInt(), (10 * density).toInt(), (12 * density).toInt(), (10 * density).toInt())
        view.minHeight = (48 * density).toInt()
    }
}

internal fun readAppearance(prefs: android.content.SharedPreferences): Appearance {
    val savedShape = TesseraShape.entries.firstOrNull { it.name == prefs.getString("tessera_shape", null) }
    val savedMode = ColorMode.entries.firstOrNull { it.name == prefs.getString("tessera_color", null) }
    val shape = savedShape ?: when (prefs.getString("ui_style", null)) {
        "miuix" -> TesseraShape.Round
        "glass" -> TesseraShape.Flow
        else -> if (BuildConfig.FLAVOR == "liquid") TesseraShape.Flow else TesseraShape.Tile
    }
    val colorMode = savedMode ?: when (prefs.getString("theme_tone", null)) {
        "paper", "porcelain" -> ColorMode.LIGHT
        "deep", "navy", "graphite", "black" -> ColorMode.DARK
        else -> ColorMode.SYSTEM
    }
    return Appearance(shape, colorMode, prefs.getBoolean("tessera_contrast", false))
}

internal fun writeAppearance(prefs: android.content.SharedPreferences, appearance: Appearance) {
    prefs.edit()
        .putString("tessera_shape", appearance.shape.name)
        .putString("tessera_color", appearance.colorMode.name)
        .putBoolean("tessera_contrast", appearance.highContrast)
        .apply()
}
