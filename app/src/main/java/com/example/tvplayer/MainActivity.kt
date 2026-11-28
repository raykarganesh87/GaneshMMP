package com.example.tvplayer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private var kind = Kind.VIDEO
    private var items: List<MediaFile> = emptyList()
    private var loadGen = 0

    private lateinit var adapter: MediaAdapter
    private lateinit var empty: TextView
    private lateinit var tabs: Map<Kind, Button>
    private lateinit var btnBrowse: Button
    private lateinit var btnAllFiles: Button

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    private val openDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) openPicked(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        empty = findViewById(R.id.empty)
        btnBrowse = findViewById(R.id.btnBrowse)
        btnAllFiles = findViewById(R.id.btnAllFiles)
        tabs = mapOf(
            Kind.VIDEO to findViewById<Button>(R.id.btnVideos),
            Kind.MUSIC to findViewById<Button>(R.id.btnMusic),
            Kind.PHOTO to findViewById<Button>(R.id.btnPhotos),
            Kind.DOCUMENT to findViewById<Button>(R.id.btnDocs)
        )
        for ((k, b) in tabs) b.setOnClickListener { kind = k; refresh() }
        btnBrowse.setOnClickListener { openDocument.launch(arrayOf("*/*")) }
        btnAllFiles.setOnClickListener { requestAllFiles() }

        val dm = resources.displayMetrics
        val span = maxOf(2, (dm.widthPixels / dm.density / 210f).toInt())
        adapter = MediaAdapter { index -> open(index) }
        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = GridLayoutManager(this@MainActivity, span)
            adapter = this@MainActivity.adapter
        }

        val missing = neededPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun neededPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33)
            arrayOf(
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_IMAGES
            )
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    private fun hasMediaPermission() = neededPermissions().all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun needsAllFiles() =
        Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()

    private fun requestAllFiles() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (e2: Exception) {
                Toast.makeText(this, R.string.all_files_unavailable, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun refresh() {
        tabs.forEach { (k, b) -> b.isSelected = (k == kind) }
        btnBrowse.visibility = if (kind == Kind.DOCUMENT) View.VISIBLE else View.GONE
        btnAllFiles.visibility =
            if (kind == Kind.DOCUMENT && needsAllFiles()) View.VISIBLE else View.GONE

        val gen = ++loadGen
        val k = kind
        if (!hasMediaPermission()) {
            items = emptyList()
            adapter.submit(items)
            empty.text = getString(R.string.need_permission)
            empty.visibility = View.VISIBLE
            return
        }
        Thread {
            val list = MediaRepository.load(this, k)
            runOnUiThread {
                if (gen != loadGen || isFinishing) return@runOnUiThread
                items = list
                adapter.submit(list)
                empty.text = getString(
                    if (k == Kind.DOCUMENT) R.string.no_documents else R.string.no_media
                )
                empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }
        }.start()
    }

    private fun open(index: Int) {
        if (index < 0 || index >= items.size) return
        val item = items[index]
        Session.items = items
        when (item.kind) {
            Kind.VIDEO, Kind.MUSIC -> startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra("index", index)
                    .putExtra("video", item.kind == Kind.VIDEO)
            )
            Kind.PHOTO -> startActivity(
                Intent(this, ImageViewerActivity::class.java).putExtra("index", index)
            )
            Kind.DOCUMENT -> openDocumentActivity(item.uri, item.title + "." + item.ext, item.ext)
        }
    }

    private fun openDocumentActivity(uri: Uri, name: String, ext: String) {
        startActivity(Intent(this, DocumentActivity::class.java).apply {
            data = uri
            putExtra("name", name)
            putExtra("ext", ext)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }

    private fun openPicked(uri: Uri) {
        var name = "Document"
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0) ?: name
        }
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        openDocumentActivity(uri, name, ext)
    }
}
