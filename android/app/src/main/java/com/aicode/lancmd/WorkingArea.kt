package com.aicode.lancmd

import android.content.res.Configuration
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import com.tesseraui.Tessera
import com.tesseraui.TesseraRadius
import com.tesseraui.TesseraRound
import com.tesseraui.foundation.shapeOf
import com.tesseraui.foundation.sunken
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tesseraui.LocalTesseraHighContrast
import com.tesseraui.TesseraTheme
import com.tesseraui.components.TesseraIconButton
import com.tesseraui.icons.TesseraIcons

/** The picture and controls share all remaining space; neither is below a page scroll. */
@Composable
fun WorkingArea(view:View,modifier:Modifier=Modifier,controlFraction:Float=.50f,onResize:()->Unit={},horizontal:Boolean?=null,controls:@Composable ColumnScope.()->Unit) {
    var fraction by rememberSaveable(controlFraction) { mutableFloatStateOf(controlFraction) }
    val landscape=horizontal ?: (LocalConfiguration.current.orientation==Configuration.ORIENTATION_LANDSCAPE)
    val density=LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val availableWidth=maxWidth
        val availableHeight=maxHeight
        if(landscape)Row(Modifier.fillMaxSize()) {
            PicturePane(view, Modifier.weight(1f).fillMaxHeight().padding(start = 5.dp, bottom = 4.dp))
            val widthPixels=with(density){availableWidth.toPx()}.coerceAtLeast(1f)
            Box(Modifier.width(24.dp).fillMaxHeight().semantics {
                contentDescription="调整画面与操作栏比例"
                customActions=listOf(
                    CustomAccessibilityAction("增大画面"){onResize();fraction=(fraction-.1f).coerceIn(.25f,.70f);true},
                    CustomAccessibilityAction("增大操作栏"){onResize();fraction=(fraction+.1f).coerceIn(.25f,.70f);true})
            }.pointerInput(widthPixels,controlFraction){detectHorizontalDragGestures(onDragStart={onResize()}){change,amount ->
                change.consume();fraction=(fraction-amount/widthPixels).coerceIn(.25f,.70f)
            }},contentAlignment=Alignment.Center) {
                Spacer(Modifier.width(4.dp).height(46.dp).background(Tessera.colors.borderStrong, RoundedCornerShape(2.dp)))
            }
            Column(Modifier.width(availableWidth*fraction.coerceIn(.25f,.70f)).fillMaxHeight().verticalScroll(rememberScrollState()).testTag("working-controls"),content=controls)
        } else Column(Modifier.fillMaxSize()) {
            PicturePane(view, Modifier.fillMaxWidth().weight(1f).padding(horizontal = 5.dp))
            val heightPixels=with(density){availableHeight.toPx()}.coerceAtLeast(1f)
            fun resize(value:Float) {onResize();fraction=value.coerceIn(.25f,.78f)}
            Box(Modifier.fillMaxWidth().height(24.dp).semantics {
                contentDescription="调整画面与操作栏比例"
                customActions=listOf(
                    CustomAccessibilityAction("增大画面"){resize(fraction-.1f);true},
                    CustomAccessibilityAction("增大操作栏"){resize(fraction+.1f);true})
            }.pointerInput(heightPixels,controlFraction){detectVerticalDragGestures(onDragStart={onResize()}) { change,amount ->
                change.consume();fraction=(fraction-amount/heightPixels).coerceIn(.25f,.78f)
            }},contentAlignment=Alignment.Center) {
                Spacer(Modifier.width(46.dp).height(4.dp).background(Tessera.colors.borderStrong, RoundedCornerShape(2.dp)))
            }
            Column(Modifier.fillMaxWidth().height(availableHeight*fraction).verticalScroll(rememberScrollState()).testTag("working-controls"),content=controls)
        }
    }
}

@Composable
private fun PicturePane(view: View, modifier: Modifier) {
    if (view is PreviewImageView) {
        StreamPreview(view, modifier.padding(horizontal = 6.dp), Tessera.colors.bgCanvas)
        return
    }
    Box(modifier.clip(shapeOf(TesseraRadius.md, TesseraRound.row)).background(Tessera.colors.fillDefault).sunken().padding(3.dp)) {
        HostedView(view, Modifier.fillMaxSize().testTag("working-picture"))
    }
}

@Composable
private fun StreamPreview(view: PreviewImageView, modifier: Modifier, backdrop: Color) {
    SideEffect { view.surroundColor = backdrop.toArgb() }
    HostedView(view, modifier.testTag("working-picture"))
}

@Composable
internal fun FullscreenPreview(view: PreviewImageView, onExit: () -> Unit) {
    val backdrop = consoleColors().bgCanvas
    Box(Modifier.fillMaxSize().background(backdrop)) {
        StreamPreview(view, Modifier.fillMaxSize(), backdrop)
        TesseraTheme(darkTheme = true, highContrast = LocalTesseraHighContrast.current, shape = Tessera.shape) {
            TesseraIconButton(
                TesseraIcons.Collapse, "退出全屏", onExit,
                Modifier.align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(10.dp)
                    .background(Tessera.colors.bgElevated.copy(alpha = .92f), shapeOf(TesseraRadius.md, TesseraRound.row))
            )
        }
    }
}
