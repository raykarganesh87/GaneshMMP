package com.example.tvplayer

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.util.Locale
import java.util.concurrent.Executors

/** Creates and caches the preview picture shown on every card in the grid. */
object Thumbs {

    private const val W = 480
    private const val H = 360

    private val cache = object : LruCache<String, Bitmap>(
        ((Runtime.getRuntime().maxMemory() / 1024) / 8).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    fun load(ctx: Context, item: MediaFile, view: ImageView) {
        val key = item.uri.toString()
        view.tag = key
        val cached = cache.get(key)
        if (cached != null) {
            view.setImageBitmap(cached)
            return
        }
        view.setImageDrawable(null)
        loadAsync(ctx, item) { bmp -> if (view.tag == key) view.setImageBitmap(bmp) }
    }

    fun loadAsync(ctx: Context, item: MediaFile, callback: (Bitmap) -> Unit) {
        val key = item.uri.toString()
        val cached = cache.get(key)
        if (cached != null) {
            callback(cached)
            return
        }
        val app = ctx.applicationContext
        pool.execute {
            val bmp = try { create(app, item) } catch (t: Throwable) { null } ?: placeholder(item)
            cache.put(key, bmp)
            main.post { callback(bmp) }
        }
    }

    private fun create(ctx: Context, item: MediaFile): Bitmap? = when (item.kind) {
        Kind.DOCUMENT -> docPreview(ctx, item)
        Kind.MUSIC -> audioArt(ctx, item.uri)
        Kind.VIDEO -> mediaThumb(ctx, item, true) ?: videoFrame(ctx, item.uri)
        Kind.PHOTO -> mediaThumb(ctx, item, false) ?: decodeSampled(ctx, item.uri)
    }

    // ---------- photos & videos ----------
    @Suppress("DEPRECATION")
    private fun mediaThumb(ctx: Context, item: MediaFile, video: Boolean): Bitmap? {
        val cr = ctx.contentResolver
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                cr.loadThumbnail(item.uri, Size(W, H), null)
            } else {
                val id = ContentUris.parseId(item.uri)
                if (video) MediaStore.Video.Thumbnails.getThumbnail(
                    cr, id, MediaStore.Video.Thumbnails.MINI_KIND, null
                ) else MediaStore.Images.Thumbnails.getThumbnail(
                    cr, id, MediaStore.Images.Thumbnails.MINI_KIND, null
                )
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun videoFrame(ctx: Context, uri: Uri): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (t: Throwable) {
            null
        } finally {
            try { r.release() } catch (t: Throwable) { }
        }
    }

    private fun decodeSampled(ctx: Context, uri: Uri): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > W * 2 || bounds.outHeight / sample > H * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    } catch (t: Throwable) {
        null
    }

    // ---------- music ----------
    private fun audioArt(ctx: Context, uri: Uri): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            val pic = r.embeddedPicture
            if (pic != null) BitmapFactory.decodeByteArray(pic, 0, pic.size) else null
        } catch (t: Throwable) {
            null
        } finally {
            try { r.release() } catch (t: Throwable) { }
        }
    }

    // ---------- documents ----------
    private fun docPreview(ctx: Context, item: MediaFile): Bitmap {
        if (item.ext == "pdf") {
            val pdf = pdfTop(ctx, item.uri)
            if (pdf != null) return pdf
        }
        val text = try { DocText.extract(ctx, item.uri, item.ext, 700) } catch (t: Throwable) { null }
        return drawPage(item.ext, text)
    }

    private fun pdfTop(ctx: Context, uri: Uri): Bitmap? {
        return try {
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: return null
            val renderer = PdfRenderer(pfd)
            try {
                if (renderer.pageCount == 0) return null
                val page = renderer.openPage(0)
                try {
                    val h = (W.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                    val full = Bitmap.createBitmap(W, h, Bitmap.Config.ARGB_8888)
                    full.eraseColor(Color.WHITE)
                    page.render(full, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
                    val c = Canvas(out)
                    c.drawColor(Color.WHITE)
                    c.drawBitmap(full, 0f, 0f, null)
                    out
                } finally {
                    page.close()
                }
            } finally {
                renderer.close()
                pfd.close()
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun extColor(ext: String): Int = when (ext) {
        "pdf" -> 0xFFD32F2F.toInt()
        "doc", "docx", "odt", "rtf" -> 0xFF1565C0.toInt()
        "xls", "xlsx", "ods", "csv" -> 0xFF2E7D32.toInt()
        "ppt", "pptx", "odp" -> 0xFFE65100.toInt()
        else -> 0xFF616161.toInt()
    }

    private fun drawPage(ext: String, text: String?): Bitmap {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.WHITE)
        val band = Paint().apply { color = extColor(ext) }
        c.drawRect(0f, 0f, W.toFloat(), 44f, band)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
        }
        c.drawText(ext.uppercase(Locale.ROOT), 16f, 32f, tp)

        val lines = text?.lines()
            ?.map { it.replace(Regex("\\s+"), " ").trim() }
            ?.filter { it.isNotEmpty() }
            ?.take(13) ?: emptyList()

        if (lines.isEmpty()) {
            tp.color = extColor(ext)
            tp.textSize = 90f
            tp.textAlign = Paint.Align.CENTER
            c.drawText(ext.uppercase(Locale.ROOT), W / 2f, 230f, tp)
        } else {
            val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.DKGRAY
                textSize = 17f
            }
            var y = 72f
            for (l in lines) {
                c.drawText(l.take(40), 16f, y, lp)
                y += 22f
            }
        }
        return b
    }

    // ---------- fallback ----------
    private fun placeholder(item: MediaFile): Bitmap {
        if (item.kind == Kind.DOCUMENT) return drawPage(item.ext, null)
        val (color, label) = when (item.kind) {
            Kind.VIDEO -> 0xFF283593.toInt() to "VIDEO"
            Kind.MUSIC -> 0xFF6A1B9A.toInt() to "MUSIC"
            else -> 0xFF00695C.toInt() to "PHOTO"
        }
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(color)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = Color.WHITE
            textSize = 64f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        c.drawText(label, W / 2f, H / 2f + 22f, p)
        return b
    }
}
