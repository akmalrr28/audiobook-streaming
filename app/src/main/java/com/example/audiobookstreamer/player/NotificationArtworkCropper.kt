package com.example.audiobookstreamer.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import kotlin.math.roundToInt

/**
 * Pure pixel crop rectangle `[left, top, right, bottom)` inside a source image.
 */
data class CropRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

/**
 * Aspect-preserving center-crop + warm dark gradient scrim builder for full-bleed notification
 * cover backgrounds so book artwork is never stretched and foreground controls keep >7:1 contrast.
 */
object NotificationArtworkCropper {

    /**
     * Computes the maximal aspect-ratio-preserving crop rectangle inside `(srcWidth, srcHeight)`
     * matching `(dstWidth, dstHeight)` with zero stretching.
     *
     * [verticalBias] controls vertical focal framing when cropping a taller image into a wide
     * banner (`0.0f` = top, `0.5f` = center, `0.38f` = upper-middle so cover titles/faces stay framed).
     */
    fun computeCenterCropRect(
        srcWidth: Int,
        srcHeight: Int,
        dstWidth: Int,
        dstHeight: Int,
        verticalBias: Float = 0.38f
    ): CropRect {
        require(srcWidth > 0 && srcHeight > 0) { "Source dimensions must be positive" }
        require(dstWidth > 0 && dstHeight > 0) { "Destination dimensions must be positive" }

        val srcAspect = srcWidth.toFloat() / srcHeight.toFloat()
        val dstAspect = dstWidth.toFloat() / dstHeight.toFloat()

        return if (srcAspect > dstAspect) {
            // Source is wider than destination -> crop left/right symmetrically.
            val cropW = (srcHeight * dstAspect).roundToInt().coerceIn(1, srcWidth)
            val left = ((srcWidth - cropW) / 2).coerceIn(0, srcWidth - cropW)
            CropRect(left = left, top = 0, right = left + cropW, bottom = srcHeight)
        } else {
            // Source is taller/squarer than wide notification banner -> crop top/bottom using bias.
            val cropH = (srcWidth / dstAspect).roundToInt().coerceIn(1, srcHeight)
            val bias = verticalBias.coerceIn(0f, 1f)
            val top = ((srcHeight - cropH) * bias).roundToInt().coerceIn(0, srcHeight - cropH)
            CropRect(left = 0, top = top, right = srcWidth, bottom = top + cropH)
        }
    }

    /**
     * Renders an aspect-locked, scrimmed notification background bitmap ready for `RemoteViews`.
     * Left side carries deeper warm charcoal scrim for crisp typography; right side lets the
     * book cover artwork show through cleanly.
     */
    fun createScrimmedBackground(
        source: Bitmap,
        targetWidthPx: Int,
        targetHeightPx: Int,
        verticalBias: Float = 0.38f
    ): Bitmap {
        val crop = computeCenterCropRect(
            srcWidth = source.width,
            srcHeight = source.height,
            dstWidth = targetWidthPx,
            dstHeight = targetHeightPx,
            verticalBias = verticalBias
        )
        val out = Bitmap.createBitmap(targetWidthPx, targetHeightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val srcRect = Rect(crop.left, crop.top, crop.right, crop.bottom)
        val dstRect = Rect(0, 0, targetWidthPx, targetHeightPx)
        canvas.drawBitmap(source, srcRect, dstRect, bitmapPaint)

        // Horizontal warm-charcoal scrim: strong contrast behind left text/controls, richer cover glow on right.
        val horizontalScrim = Paint().apply {
            shader = LinearGradient(
                0f,
                0f,
                targetWidthPx.toFloat(),
                0f,
                intArrayOf(0xE6141210.toInt(), 0xB8141210.toInt(), 0x73141210.toInt()),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, targetWidthPx.toFloat(), targetHeightPx.toFloat(), horizontalScrim)

        // Subtle vertical vignette for uniform legibility across bright book covers.
        val verticalScrim = Paint().apply {
            shader = LinearGradient(
                0f,
                0f,
                0f,
                targetHeightPx.toFloat(),
                intArrayOf(0x45141210.toInt(), 0x1A141210.toInt(), 0x66141210.toInt()),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, targetWidthPx.toFloat(), targetHeightPx.toFloat(), verticalScrim)

        return out
    }
}
