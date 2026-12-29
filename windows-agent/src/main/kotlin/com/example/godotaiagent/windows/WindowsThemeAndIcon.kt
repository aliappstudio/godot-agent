package com.example.godotaiagent.windows

import com.formdev.flatlaf.FlatDarkLaf
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import javax.swing.UIManager

object WindowsTheme {
    val BgDeep = Color(0x0B, 0x10, 0x1B)
    val BgSurface = Color(0x13, 0x1B, 0x2E)
    val BgCard = Color(0x19, 0x23, 0x3A)
    val BgInput = Color(0x0F, 0x16, 0x26)
    val BorderSubtle = Color(0x28, 0x38, 0x58)
    val CyanAccent = Color(0x00, 0xE5, 0xFF)
    val VioletAccent = Color(0x7C, 0x4D, 0xFF)
    val EmeraldOk = Color(0x22, 0xC5, 0x5E)
    val AmberWarn = Color(0xF5, 0x9E, 0x0B)
    val RedError = Color(0xEF, 0x44, 0x44)
    val TextPrimary = Color(0xF1, 0xF5, 0xF9)
    val TextSecondary = Color(0x94, 0xA3, 0xB8)

    val TitleFont = Font("Segoe UI", Font.BOLD, 18)
    val HeadingFont = Font("Segoe UI", Font.BOLD, 14)
    val BodyFont = Font("Segoe UI", Font.PLAIN, 13)
    val MonoFont = Font("Consolas", Font.PLAIN, 12)

    fun install() {
        FlatDarkLaf.setup()
        UIManager.put("Panel.background", BgDeep)
        UIManager.put("TabbedPane.background", BgSurface)
        UIManager.put("TabbedPane.selectedBackground", BgCard)
        UIManager.put("TabbedPane.foreground", TextPrimary)
        UIManager.put("Button.arc", 10)
        UIManager.put("Component.arc", 10)
        UIManager.put("TextComponent.arc", 8)
        UIManager.put("ScrollBar.thumbArc", 999)
        UIManager.put("ScrollBar.width", 10)
    }

    /**
     * Renders a crisp, transparent-background circular Godot-inspired AI assistant logo.
     */
    fun createAppLogoImage(
        size: Int,
        ringColor: Color = CyanAccent,
        includeGlow: Boolean = true
    ): BufferedImage {
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)

        val pad = if (includeGlow) (size * 0.09f) else (size * 0.04f)
        val d = size - pad * 2f
        val cx = size / 2f
        val cy = size / 2f

        if (includeGlow) {
            g.color = Color(ringColor.red, ringColor.green, ringColor.blue, 52)
            g.fill(Ellipse2D.Float(pad - size * 0.05f, pad - size * 0.05f, d + size * 0.10f, d + size * 0.10f))
        }

        // Dark circular core gradient
        g.paint = GradientPaint(
            pad, pad, Color(0x16, 0x24, 0x42),
            pad + d, pad + d, Color(0x0B, 0x11, 0x20)
        )
        g.fill(Ellipse2D.Float(pad, pad, d, d))

        // Outer luminous ring
        g.stroke = BasicStroke((size * 0.055f).coerceAtLeast(1.6f))
        g.color = ringColor
        g.draw(Ellipse2D.Float(pad, pad, d, d))

        // Stylized Godot-inspired robot head silhouette inside circle
        val headW = d * 0.56f
        val headH = d * 0.44f
        val hx = cx - headW / 2f
        val hy = cy - headH / 2f + d * 0.03f
        g.paint = GradientPaint(hx, hy, CyanAccent, hx + headW, hy + headH, VioletAccent)
        g.fill(RoundRectangle2D.Float(hx, hy, headW, headH, d * 0.14f, d * 0.14f))

        // Top gear notches
        val notchW = headW * 0.18f
        val notchH = d * 0.09f
        g.fill(RoundRectangle2D.Float(cx - notchW / 2f, hy - notchH * 0.7f, notchW, notchH, 3f, 3f))
        g.fill(RoundRectangle2D.Float(hx + headW * 0.12f, hy - notchH * 0.55f, notchW * 0.9f, notchH * 0.85f, 3f, 3f))
        g.fill(RoundRectangle2D.Float(hx + headW * 0.72f, hy - notchH * 0.55f, notchW * 0.9f, notchH * 0.85f, 3f, 3f))

        // Glowing eyes
        val eyeSize = (d * 0.11f).coerceAtLeast(2.5f)
        val eyeY = hy + headH * 0.34f
        g.color = Color(0x09, 0x10, 0x1D)
        g.fill(Ellipse2D.Float(cx - headW * 0.27f - eyeSize / 2f, eyeY, eyeSize, eyeSize))
        g.fill(Ellipse2D.Float(cx + headW * 0.27f - eyeSize / 2f, eyeY, eyeSize, eyeSize))

        // Smile/visor arc
        g.stroke = BasicStroke((size * 0.04f).coerceAtLeast(1.2f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = Color(0x09, 0x10, 0x1D)
        g.draw(
            Arc2D.Float(
                cx - headW * 0.22f,
                hy + headH * 0.45f,
                headW * 0.44f,
                headH * 0.34f,
                200f,
                140f,
                Arc2D.OPEN
            )
        )

        g.dispose()
        return img
    }

    /**
     * Writes a multi-resolution PNG-backed Windows .ico container (16, 32, 48, 256 px).
     */
    fun writeWindowsIco(outputFile: File) {
        outputFile.parentFile?.mkdirs()
        val sizes = listOf(16, 32, 48, 256)
        val pngEntries = sizes.map { sz ->
            val img = createAppLogoImage(sz, CyanAccent, includeGlow = sz >= 48)
            val baos = ByteArrayOutputStream()
            ImageIO.write(img, "png", baos)
            sz to baos.toByteArray()
        }

        val headerSize = 6 + (16 * pngEntries.size)
        val totalPayload = pngEntries.sumOf { it.second.size }
        val buffer = ByteBuffer.allocate(headerSize + totalPayload).order(ByteOrder.LITTLE_ENDIAN)

        // ICONDIR header
        buffer.putShort(0) // reserved
        buffer.putShort(1) // type = 1 (ICO)
        buffer.putShort(pngEntries.size.toShort())

        var offset = headerSize
        for ((sz, bytes) in pngEntries) {
            val dimByte = if (sz >= 256) 0 else sz
            buffer.put(dimByte.toByte())
            buffer.put(dimByte.toByte())
            buffer.put(0) // palette count
            buffer.put(0) // reserved
            buffer.putShort(1) // color planes
            buffer.putShort(32) // bits per pixel
            buffer.putInt(bytes.size)
            buffer.putInt(offset)
            offset += bytes.size
        }

        for ((_, bytes) in pngEntries) {
            buffer.put(bytes)
        }

        outputFile.writeBytes(buffer.array())
    }
}
