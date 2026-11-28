package com.example.tvplayer

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class DocumentActivity : AppCompatActivity() {

    private lateinit var uri: Uri
    private var name = "Document"
    private var ext = ""
    private lateinit var scroll: ScrollView
    private lateinit var docText: TextView
    private lateinit var pages: RecyclerView
    private lateinit var docTitle: TextView
    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_document)
        uri = intent.data ?: run { finish(); return }
        name = intent.getStringExtra("name") ?: "Document"
        ext = (intent.getStringExtra("ext") ?: "").lowercase()

        docTitle = findViewById(R.id.docTitle)
        scroll = findViewById(R.id.scroll)
        docText = findViewById(R.id.docText)
        pages = findViewById(R.id.pages)
        docTitle.text = name
        findViewById<Button>(R.id.btnExternal).setOnClickListener { openExternal() }

        when {
            ext == "pdf" -> showPdf()
            DocText.supports(ext) -> showText()
            else -> {
                docText.text = getString(R.string.doc_unsupported, ext.uppercase())
            }
        }
    }

    // ---------- text-like documents ----------
    private fun showText() {
        docText.text = getString(R.string.loading)
        Thread {
            val t = try {
                DocText.extract(this, uri, ext, 300_000)
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                docText.text = if (t.isNullOrBlank()) getString(R.string.doc_empty) else t
            }
        }.start()
    }

    // ---------- PDF ----------
    private fun showPdf() {
        try {
            val fd = contentResolver.openFileDescriptor(uri, "r")
                ?: throw IllegalStateException("no fd")
            pfd = fd
            val r = PdfRenderer(fd)
            renderer = r
            scroll.visibility = View.GONE
            pages.visibility = View.VISIBLE
            pages.layoutManager = LinearLayoutManager(this)
            pages.adapter = PdfAdapter(r, minOf(resources.displayMetrics.widthPixels, 1200))
            docTitle.text = "$name  (${r.pageCount} pages)"
        } catch (e: Throwable) {
            docText.text = getString(R.string.doc_unsupported, "PDF")
        }
    }

    private class PdfAdapter(
        private val renderer: PdfRenderer,
        private val widthPx: Int
    ) : RecyclerView.Adapter<PdfAdapter.VH>() {

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val img: ImageView = v.findViewById(R.id.page)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_page, parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            try {
                val page = renderer.openPage(position)
                try {
                    val h = (widthPx.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                    val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    holder.img.setImageBitmap(bmp)
                } finally {
                    page.close()
                }
            } catch (e: Throwable) {
                holder.img.setImageDrawable(null)
            }
        }

        override fun onViewRecycled(holder: VH) {
            holder.img.setImageDrawable(null)
        }

        override fun getItemCount() = renderer.pageCount
    }

    // ---------- other apps ----------
    private fun openExternal() {
        val mime = contentResolver.getType(uri) ?: "*/*"
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(view, name))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_app_for_file, Toast.LENGTH_LONG).show()
        }
    }

    // ---------- remote control ----------
    private fun scrollPage(dir: Int, factor: Float) {
        val dy = (resources.displayMetrics.heightPixels * factor).toInt() * dir
        if (pages.visibility == View.VISIBLE) pages.smoothScrollBy(0, dy)
        else scroll.smoothScrollBy(0, dy)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_DOWN -> { scrollPage(1, 0.5f); true }
        KeyEvent.KEYCODE_DPAD_UP -> { scrollPage(-1, 0.5f); true }
        KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> { scrollPage(1, 0.9f); true }
        KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_LEFT -> { scrollPage(-1, 0.9f); true }
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { openExternal(); true }
        else -> super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        super.onDestroy()
        try { renderer?.close() } catch (e: Throwable) { }
        try { pfd?.close() } catch (e: Throwable) { }
    }
}
