package com.aicode.lancmd

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.graphics.ColorUtils

/** Draw the original frame over a soft background in the unused space around it. */
open class PreviewImageView(context: Context, attrs: AttributeSet? = null) : AppCompatImageView(context, attrs) {
    private val bounds = RectF()
    private val framePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val surroundPaint = Paint().apply { color = 0xff05080c.toInt() }
    private val taperPaint = Paint()
    private val edgeColors = IntArray(4)
    private var softwareFrame = false
    private var layoutDirty = true

    internal var surroundColor: Int
        get() = surroundPaint.color
        set(value) {
            if (surroundPaint.color == value) return
            surroundPaint.color = value
            layoutDirty = true
            invalidate()
        }

    init { scaleType = ScaleType.FIT_CENTER }

    open fun showFrame(bitmap: Bitmap) {
        softwareFrame = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || bitmap.config != Bitmap.Config.HARDWARE
        if (softwareFrame) {
            edgeColors[0] = averageEdge(bitmap, horizontal = true, start = true)
            edgeColors[1] = averageEdge(bitmap, horizontal = true, start = false)
            edgeColors[2] = averageEdge(bitmap, horizontal = false, start = true)
            edgeColors[3] = averageEdge(bitmap, horizontal = false, start = false)
        }
        layoutDirty = true
        setImageBitmap(bitmap)
        invalidate()
    }

    open fun clearFrame() {
        layoutDirty = true
        setImageDrawable(null)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        layoutDirty = true
    }

    override fun onDraw(canvas: Canvas) {
        val bitmap = (drawable as? BitmapDrawable)?.bitmap
        if (layoutDirty) {
            layoutDirty = false
            updateBounds(bitmap)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), surroundPaint)
        if (taperPaint.shader != null) canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), taperPaint)
        if (bitmap != null && !bounds.isEmpty) {
            canvas.drawBitmap(bitmap, null, bounds, framePaint)
            drawFrameOverlay(canvas, bounds)
        }
    }

    protected open fun drawFrameOverlay(canvas: Canvas, bounds: RectF) = Unit

    private fun updateBounds(bitmap: Bitmap?) {
        bounds.setEmpty()
        surroundPaint.shader = null
        taperPaint.shader = null
        if (bitmap == null) return
        val frame = RemoteTouch.frame(
            width - paddingLeft - paddingRight, height - paddingTop - paddingBottom, bitmap.width, bitmap.height
        ) ?: return
        val left = paddingLeft + frame.left
        val top = paddingTop + frame.top
        bounds.set(left, top, left + frame.width, top + frame.height)
        if (!softwareFrame) return
        when {
            frame.top >= 1f -> shadeLetterbox(true, bounds.top, bounds.bottom, edgeColors[0], edgeColors[1])
            frame.left >= 1f -> shadeLetterbox(false, bounds.left, bounds.right, edgeColors[2], edgeColors[3])
        }
    }

    private fun shadeLetterbox(vertical: Boolean, start: Float, end: Float, startColor: Int, endColor: Int) {
        val length = if (vertical) height.toFloat() else width.toFloat()
        val tintStart = ColorUtils.blendARGB(surroundColor, startColor, .86f)
        val tintEnd = ColorUtils.blendARGB(surroundColor, endColor, .86f)
        surroundPaint.shader = LinearGradient(
            0f, 0f, if (vertical) 0f else length, if (vertical) length else 0f,
            intArrayOf(surroundColor, tintStart, tintEnd, surroundColor),
            floatArrayOf(0f, start / length, end / length, 1f), Shader.TileMode.CLAMP
        )
        // The sides of each tint also fade into the page so the margin has no hard outline.
        val crossLength = if (vertical) width.toFloat() else height.toFloat()
        val fade = (24f * resources.displayMetrics.density / crossLength).coerceAtMost(.24f)
        val clear = ColorUtils.setAlphaComponent(surroundColor, 0)
        taperPaint.shader = LinearGradient(
            0f, 0f, if (vertical) crossLength else 0f, if (vertical) 0f else crossLength,
            intArrayOf(surroundColor, clear, clear, surroundColor),
            floatArrayOf(0f, fade, 1f - fade, 1f), Shader.TileMode.CLAMP
        )
    }

    private fun averageEdge(bitmap: Bitmap, horizontal: Boolean, start: Boolean): Int {
        val length = if (horizontal) bitmap.width else bitmap.height
        val depth = if (horizontal) bitmap.height else bitmap.width
        val inset = (depth / 32).coerceAtMost(depth - 1)
        val row = if (start) inset else depth - inset - 1
        var red = 0
        var green = 0
        var blue = 0
        val samples = 8
        repeat(samples) { sample ->
            val position = (sample * 2 + 1) * length / (samples * 2)
            val pixel = if (horizontal) bitmap.getPixel(position, row) else bitmap.getPixel(row, position)
            red += Color.red(pixel)
            green += Color.green(pixel)
            blue += Color.blue(pixel)
        }
        return Color.rgb(red / samples, green / samples, blue / samples)
    }
}
