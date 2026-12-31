package io.github.aimatochysia.iris

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Pictures are emojis, drawn by the device's own emoji font, images that come with the app, or images the user added. */
object Pics {
    private lateinit var app: Context
    private val dir get() = File(app.filesDir, "pics").apply { mkdirs() }
    private const val LARGEST = 1024
    fun init(c: Context) { app = c.applicationContext }

    fun isImport(id: String) = id.startsWith("pic-")
    fun isImage(id: String) = isImport(id) || id.startsWith("art-")
    private fun open(id: String) = if (isImport(id)) file(id).inputStream() else app.assets.open("art/${File(id.removePrefix("art-")).name}.png")
    fun file(id: String) = File(dir, File(id).name + ".png")
    fun imports(): List<String> = dir.listFiles().orEmpty().filter { it.name.startsWith("pic-") }.sortedByDescending { it.lastModified() }.map { it.nameWithoutExtension }
    fun remove(id: String) { if (isImport(id)) file(id).delete() }

    /** Shrinks, trims the empty border and stores a copy, so the original can move or go. */
    fun add(uri: Uri): String {
        val src = ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val k = LARGEST / max(info.size.width, info.size.height).toFloat(); if (k < 1) d.setTargetSize(max(1, (info.size.width * k).toInt()), max(1, (info.size.height * k).toInt()))
        }
        val box = trim(src); val out = if (box.width() == src.width && box.height() == src.height) src else Bitmap.createBitmap(src, box.left, box.top, box.width(), box.height())
        val id = "pic-" + System.currentTimeMillis().toString(36) + (100..999).random()
        val tmp = File(dir, "$id.tmp"); tmp.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }; check(tmp.renameTo(file(id)))
        return id
    }

    private fun trim(b: Bitmap): Rect {
        val row = IntArray(b.width); var l = b.width; var r = -1; var t = -1; var bot = -1
        for (y in 0 until b.height) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1); var a = 0; while (a < b.width && row[a] ushr 24 < 8) a++
            if (a == b.width) continue
            var z = b.width - 1; while (row[z] ushr 24 < 8) z--
            l = min(l, a); r = max(r, z); if (t < 0) t = y; bot = y
        }
        return if (r < 0) Rect(0, 0, b.width, b.height) else Rect(l, t, r + 1, bot + 1)
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    /** Emojis newer than the phone's font are swapped for the nearest one every Android 9 phone has. */
    private val older = mapOf("🫧" to "🔵", "🍂" to "🍁", "🌩️" to "☁️")
    fun has(emoji: String) = paint.hasGlyph(emoji)
    fun shown(emoji: String) = if (has(emoji)) emoji else older[emoji]?.takeIf(::has) ?: "⭐"

    /** A [cell]-sized square with the picture in its middle, and the share of the width and height it fills. */
    fun square(id: String, pkg: String?, cell: Int): Triple<Bitmap, Float, Float>? = runCatching {
        val out = Bitmap.createBitmap(cell, cell, Bitmap.Config.ARGB_8888); val c = Canvas(out); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); val room = cell - 2f
        when {
            isImage(id) -> {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; open(id).use { BitmapFactory.decodeStream(it, null, o) }
                if (o.outWidth <= 0) return null
                o.inJustDecodeBounds = false; o.inSampleSize = 1; while (max(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= cell) o.inSampleSize *= 2
                var b = open(id).use { BitmapFactory.decodeStream(it, null, o) } ?: return null; val k = room / max(b.width, b.height); val w = b.width * k; val h = b.height * k
                if (k > 1 && pixelArt(IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) })) { val n = ceil(k).toInt(); val big = Bitmap.createScaledBitmap(b, b.width * n, b.height * n, false); b.recycle(); b = big }
                c.drawBitmap(b, null, RectF((cell - w) / 2, (cell - h) / 2, (cell + w) / 2, (cell + h) / 2), p); b.recycle()
                Triple(out, min(1f, (w + 2) / cell), min(1f, (h + 2) / cell))
            }
            id == APP_ICON -> {
                val d = pkg?.let { runCatching { app.packageManager.getApplicationIcon(it) }.getOrNull() } ?: app.packageManager.getApplicationIcon(app.packageName)
                d.setBounds(1, 1, cell - 1, cell - 1); d.draw(c); Triple(out, 1f, 1f)
            }
            else -> {
                val e = shown(id); val r = Rect(); p.textSize = cell * .7f; p.getTextBounds(e, 0, e.length, r)
                if (r.isEmpty) { p.getFontMetricsInt().let { r.set(0, it.ascent, p.measureText(e).toInt(), it.descent) } }
                p.textSize *= room / max(r.width(), r.height()); p.getTextBounds(e, 0, e.length, r)
                c.drawText(e, cell / 2f - r.exactCenterX(), cell / 2f - r.exactCenterY(), p)
                Triple(out, min(1f, (r.width() + 2f) / cell), min(1f, (r.height() + 2f) / cell))
            }
        }
    }.getOrNull()
}
