package com.mekinial.karte

import androidx.core.content.res.ResourcesCompat
import com.mekinial.karte.core.KarteIcon
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import com.mekinial.karte.core.DrawPoint
import com.mekinial.karte.core.TripRecap
import java.io.File

/**
 * Draws the trip recap (see [TripRecap]) as a 1080 × 1350 picture: the route on a dark green card,
 * the meet's name and date, the figures and "Driven together with Karte". Drawn by hand so it looks
 * the same on every phone and needs no network. The iPhone draws the same layout in SwiftUI.
 */
object TripRecapImage {
    private const val GREEN = 0xFF2BD46E.toInt()
    private const val DARK = 0xFF0B3D1E.toInt()
    private const val IVORY = 0xFFEDE8D8.toInt()

    fun draw(context: Context, recap: TripRecap): Bitmap {
        val w = TripRecap.WIDTH.toInt()
        val h = TripRecap.HEIGHT.toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val titles = ResourcesCompat.getFont(context, R.font.instrument_sans) ?: Typeface.DEFAULT_BOLD

        // Background: deep green, a little lighter at the top.
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF1B4632.toInt(), 0xFF0A1A12.toInt(), Shader.TileMode.CLAMP)
        })

        // Name and date.
        // One line, shrunk to fit a long name (the date and the route sit below it).
        val title = text(66f, IVORY, bold = true).apply { typeface = titles }
        while (title.measureText(recap.title) > w - 180 && title.textSize > 44f) title.textSize -= 2f
        val titleLayout = layout(recap.title, title, w - 180, maxLines = 1)
        c.save(); c.translate(90f, 80f); titleLayout.draw(c); c.restore()
        c.drawText(recap.dateText, 90f, 80f + titleLayout.height + 52f, text(36f, 0xB3FFFFFF.toInt()))

        // The route on a panel.
        val panel = RectF(TripRecap.MAP_LEFT - 70, TripRecap.MAP_TOP - 60, TripRecap.MAP_LEFT + TripRecap.MAP_WIDTH + 70, TripRecap.MAP_TOP + TripRecap.MAP_HEIGHT + 60)
        c.drawRoundRect(panel, 40f, 40f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1FFFFFFF })
        c.drawPath(path(recap.route), line(0x55FFFFFF, 12f))
        if (recap.driven.size >= 2) {
            c.drawPath(path(recap.driven), line(DARK, 26f))
            c.drawPath(path(recap.driven), line(GREEN, 16f))
        }
        recap.start?.let { dot(c, it, GREEN) }
        recap.finish?.let { p ->
            dot(c, p, Color.WHITE)
            KarteIcon.FLAG.draw(context, c, p.x + 46f, p.y - 2f, 44f, IVORY) // beside the dot, so it never leaves the panel
        }

        // Headline and figures.
        val headline = recap.trip.headline
        val headLayout = layout(headline, text(44f, IVORY, bold = true).apply { typeface = titles }, w - 180, maxLines = 2)
        val headTop = panel.bottom + 50f
        c.save(); c.translate(90f, headTop); headLayout.draw(c); c.restore()

        val tilesTop = headTop + headLayout.height + 34f
        val gap = 20f
        val tileW = (w - 180f - gap * 3) / 4
        recap.stats.forEachIndexed { i, (value, label) ->
            val left = 90f + i * (tileW + gap)
            val tile = RectF(left, tilesTop, left + tileW, tilesTop + 170f)
            c.drawRoundRect(tile, 28f, 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x24FFFFFF })
            val valuePaint = text(50f, IVORY, bold = true).apply { textAlign = Paint.Align.CENTER; typeface = titles }
            while (valuePaint.measureText(value) > tileW - 20 && valuePaint.textSize > 26f) valuePaint.textSize -= 2f
            c.drawText(value, tile.centerX(), tile.top + 88f, valuePaint)
            c.drawText(label, tile.centerX(), tile.top + 136f, text(28f, 0xB3FFFFFF.toInt()).apply { textAlign = Paint.Align.CENTER })
        }

        // Footer: the app's three dots on a road, and the line.
        val footY = h - 70f
        for (i in 0..2) c.drawCircle(102f + i * 30f, footY - 11f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GREEN })
        c.drawText(TripRecap.FOOTER, 180f, footY, text(34f, IVORY, bold = true))
        return bmp
    }

    /** Saves the picture and opens the share sheet (Instagram, WhatsApp, save to photos…). */
    fun share(context: Context, recap: TripRecap) {
        val dir = File(context.cacheDir, "recaps").apply { mkdirs() }
        val file = File(dir, "karte-trip.png")
        file.outputStream().use { draw(context, recap).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.recaps", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, recap.shareText)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share trip recap"))
    }

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun layout(s: String, paint: TextPaint, width: Int, maxLines: Int): StaticLayout =
        StaticLayout.Builder.obtain(s, 0, s.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()

    private fun line(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun path(points: List<DrawPoint>) = Path().apply {
        points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
    }

    private fun dot(c: Canvas, p: DrawPoint, fill: Int) {
        c.drawCircle(p.x, p.y, 17f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DARK })
        c.drawCircle(p.x, p.y, 11f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill })
    }
}
