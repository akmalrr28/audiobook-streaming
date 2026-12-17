package com.example.audiobookstreamer.desktop.ui.common

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Arc2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage

/**
 * Programmatically rendered Midnight Amber app icon for the Windows taskbar and System Tray.
 */
object DesktopAppIcon {

    fun createPainter(sizePx: Int = 64): Painter {
        val img = BufferedImage(sizePx, sizePx, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

        val bg = Color(0x14, 0x12, 0x10)
        val amber = Color(0xE8, 0xB1, 0x65)
        val pad = sizePx * 0.06f
        val corner = sizePx * 0.24f

        // Warm nocturnal slate badge
        g.color = bg
        g.fill(RoundRectangle2D.Float(pad, pad, sizePx - pad * 2, sizePx - pad * 2, corner, corner))

        // Subtle amber border
        g.color = Color(0xE8, 0xB1, 0x65, 90)
        g.stroke = BasicStroke(sizePx * 0.03f)
        g.draw(RoundRectangle2D.Float(pad, pad, sizePx - pad * 2, sizePx - pad * 2, corner, corner))

        // Headphones headband arc
        g.color = amber
        g.stroke = BasicStroke(sizePx * 0.085f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        val arcMargin = sizePx * 0.24f
        val arcSize = sizePx - arcMargin * 2
        g.draw(Arc2D.Float(arcMargin, sizePx * 0.22f, arcSize, arcSize, 0f, 180f, Arc2D.OPEN))

        // Ear cups
        val cupW = sizePx * 0.14f
        val cupH = sizePx * 0.26f
        val cupY = sizePx * 0.50f
        g.fill(RoundRectangle2D.Float(arcMargin - cupW * 0.35f, cupY, cupW, cupH, cupW * 0.45f, cupW * 0.45f))
        g.fill(RoundRectangle2D.Float(sizePx - arcMargin - cupW * 0.65f, cupY, cupW, cupH, cupW * 0.45f, cupW * 0.45f))

        g.dispose()
        return BitmapPainter(img.toComposeImageBitmap())
    }
}
