package com.example.tvplayer

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private var kind = Kind.VIDEO
    private var items: List<MediaFile> = emptyList()
    private var loadGen = 0

    // state of a delete / rename that needs the user's approval in a system dialog
    private var opTotal = 0
    private var opDone = 0
    private var afterGrant: (() -> Unit)? = null
    private var afterCancel: (() -> Unit)? = null

    private lateinit var adapter: MediaAdapter
    private lateinit var empty: TextView
    private lateinit var hint: TextView
    private lateinit var tabs: Map<Kind, Button>
    private lateinit var tabsScroll: View
    private lateinit var btnBrowse: Button
    private lateinit var btnAllFiles: Button
    private lateinit var selectionBar: View
    private lateinit var selCount: TextView
    private lateinit var btnSelAll: Button
    private lateinit var backCallback: OnBackPressedCallback

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    private val openDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) openPicked(uri)
        }

    private val grantLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
            val ok = afterGrant
            val cancel = afterCancel
            afterGrant = null
            afterCancel = null
            if (r.resultCode == RESULT_OK) ok?.invoke() else cancel?.invoke()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        empty = findViewById(R.id.empty)
        hint = findViewById(R.id.hint)
        tabsScroll = findViewById(R.id.tabsScroll)
        btnBrowse = findViewById(R.id.btnBrowse)
        btnAllFiles = findViewById(R.id.btnAllFiles)
        selectionBar = findViewById(R.id.selectionBar)
        selCount = findViewById(R.id.selCount)
        btnSelAll = findViewById(R.id.btnSelAll)

        tabs = mapOf(
            Kind.VIDEO to findViewById<Button>(R.id.btnVideos),
            Kind.MUSIC to findViewById<Button>(R.id.btnMusic),
            Kind.PHOTO to findViewById<Button>(R.id.btnPhotos),
            Kind.DOCUMENT to findViewById<Button>(R.id.btnDocs)
        )
        for ((k, b) in tabs) b.setOnClickListener { kind = k; refresh() }
        btnBrowse.setOnClickListener { openDocument.launch(arrayOf("*/*")) }
        btnAllFiles.setOnClickListener { requestAllFiles() }

        // selection bar buttons
        btnSelAll.setOnClickListener {
            if (adapter.allSelected()) adapter.clearSelection() else adapter.selectAll()
            updateSelectionUi()
        }
        findViewById<Button>(R.id.btnSelRename).setOnClickListener {
            val sel = adapter.selectedItems()
            if (sel.size == 1) askRename(sel[0]) else toast(R.string.select_one_to_rename)
        }
        findViewById<Button>(R.id.btnSelDelete).setOnClickListener {
            val sel = adapter.selectedItems()
            if (sel.isEmpty()) toast(R.string.nothing_selected) else confirmDelete(sel)
        }
        findViewById<Button>(R.id.btnSelCancel).setOnClickListener { exitSelection() }

        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() { exitSelection() }
        }
        onBackPressedDispatcher.addCallback(this, backCallback)

        val dm = resources.displayMetrics
        val span = maxOf(2, (dm.widthPixels / dm.density / 210f).toInt())
        adapter = MediaAdapter(
            onClick = { index -> onItemClick(index) },
            onLongClick = { index -> onItemLongClick(index) }
        )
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

    // ---------------------------------------------------------------- permissions
    private fun neededPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 33 -> arrayOf(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.READ_MEDIA_IMAGES
        )
        Build.VERSION.SDK_INT >= 29 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        else -> arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        )
    }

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
                toast(R.string.all_files_unavailable)
            }
        }
    }

    // ---------------------------------------------------------------- listing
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
            updateSelectionUi()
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
                updateSelectionUi()
                empty.text = getString(
                    if (k == Kind.DOCUMENT) R.string.no_documents else R.string.no_media
                )
                empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }
        }.start()
    }

    // ---------------------------------------------------------------- clicks
    private fun onItemClick(index: Int) {
        if (index < 0 || index >= items.size) return
        if (adapter.selectionMode) {
            adapter.toggle(index)
            if (adapter.selectedCount() == 0) exitSelection() else updateSelectionUi()
        } else {
            open(index)
        }
    }

    private fun onItemLongClick(index: Int) {
        if (index < 0 || index >= items.size) return
        if (adapter.selectionMode) {
            onItemClick(index)
        } else {
            showItemMenu(index)
        }
    }

    private fun showItemMenu(index: Int) {
        val item = items[index]
        AlertDialog.Builder(this)
            .setTitle(item.fileName())
            .setItems(
                arrayOf(
                    getString(R.string.select),
                    getString(R.string.rename),
                    getString(R.string.delete)
                )
            ) { _, which ->
                when (which) {
                    0 -> enterSelection(index)
                    1 -> askRename(item)
                    2 -> confirmDelete(listOf(item))
                }
            }
            .show()
    }

    private fun open(index: Int) {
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
            Kind.DOCUMENT -> openDocumentActivity(item.uri, item.fileName(), item.ext)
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

    // ---------------------------------------------------------------- selection mode
    private fun enterSelection(index: Int) {
        adapter.setSelectionMode(true)
        adapter.select(index)
        updateSelectionUi()
    }

    private fun exitSelection() {
        adapter.setSelectionMode(false)
        updateSelectionUi()
    }

    private fun updateSelectionUi() {
        val on = adapter.selectionMode
        tabsScroll.visibility = if (on) View.GONE else View.VISIBLE
        hint.visibility = if (on) View.GONE else View.VISIBLE
        selectionBar.visibility = if (on) View.VISIBLE else View.GONE
        backCallback.isEnabled = on
        selCount.text = getString(R.string.n_selected, adapter.selectedCount())
        btnSelAll.text = getString(if (adapter.allSelected()) R.string.deselect_all else R.string.select_all)
    }

    // ---------------------------------------------------------------- rename
    private fun askRename(item: MediaFile) {
        val input = EditText(this).apply {
            setText(item.title)
            setSingleLine()
            setSelectAllOnFocus(true)
        }
        val pad = (24 * resources.displayMetrics.density).toInt()
        val box = FrameLayout(this).apply {
            setPadding(pad, pad / 3, pad, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.rename)
            .setView(box)
            .setPositiveButton(R.string.rename) { _, _ -> doRename(item, input.text.toString()) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun doRename(item: MediaFile, typed: String) {
        val base = typed.trim()
        if (base.isEmpty() || Regex("[\\\\/:*?\"<>|]").containsMatchIn(base)) {
            toast(R.string.bad_name)
            return
        }
        val full = if (item.ext.isNotEmpty() && !base.endsWith("." + item.ext, ignoreCase = true))
            base + "." + item.ext else base
        if (full == item.fileName()) return

        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, full) }
        try {
            if (contentResolver.update(item.uri, values, null, null) > 0) renameDone() else toast(R.string.rename_failed)
        } catch (e: SecurityException) {
            val sender = grantSender(e, listOf(item.uri), forDelete = false)
            if (sender == null) {
                toast(R.string.rename_failed)
            } else {
                launchGrant(sender, {
                    try {
                        if (contentResolver.update(item.uri, values, null, null) > 0) renameDone()
                        else toast(R.string.rename_failed)
                    } catch (e2: Exception) {
                        toast(R.string.rename_failed)
                    }
                })
            }
        } catch (e: Exception) {
            toast(R.string.rename_failed)
        }
    }

    private fun renameDone() {
        toast(R.string.renamed)
        exitSelection()
        refresh()
    }

    // ---------------------------------------------------------------- delete
    private fun confirmDelete(files: List<MediaFile>) {
        AlertDialog.Builder(this)
            .setTitle(R.string.delete)
            .setMessage(getString(R.string.confirm_delete, files.size))
            .setPositiveButton(R.string.delete) { _, _ -> deleteUris(files.map { it.uri }) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun deleteUris(uris: List<Uri>) {
        val cr = contentResolver
        opTotal = uris.size
        opDone = 0
        val pending = ArrayList<Uri>()
        val recoverable = HashMap<Uri, IntentSender>()
        for (u in uris) {
            try {
                if (cr.delete(u, null, null) > 0) opDone++ else pending.add(u)
            } catch (e: SecurityException) {
                pending.add(u)
                val s = grantSender(e, listOf(u), forDelete = true)
                if (s != null && Build.VERSION.SDK_INT == 29) recoverable[u] = s
            } catch (e: Exception) {
                pending.add(u)
            }
        }
        when {
            pending.isEmpty() -> finishDelete()
            Build.VERSION.SDK_INT >= 30 -> {
                try {
                    val sender = MediaStore.createDeleteRequest(cr, pending).intentSender
                    launchGrant(sender, { opDone += pending.size; finishDelete() }, { finishDelete() })
                } catch (e: Exception) {
                    finishDelete()
                }
            }
            Build.VERSION.SDK_INT == 29 -> recoverDelete(pending, recoverable, 0)
            else -> finishDelete()
        }
    }

    /** Android 10: the system asks permission once per file. */
    private fun recoverDelete(list: List<Uri>, senders: Map<Uri, IntentSender>, i: Int) {
        if (i >= list.size) {
            finishDelete()
            return
        }
        val u = list[i]
        val sender = senders[u]
        if (sender == null) {
            recoverDelete(list, senders, i + 1)
            return
        }
        launchGrant(sender, {
            try {
                if (contentResolver.delete(u, null, null) > 0) opDone++
            } catch (e: Exception) {
            }
            recoverDelete(list, senders, i + 1)
        }, { recoverDelete(list, senders, i + 1) })
    }

    private fun finishDelete() {
        exitSelection()
        val msg = getString(R.string.delete_result, opDone, opTotal)
        Toast.makeText(
            this,
            if (opDone < opTotal) msg + "\n" + getString(R.string.delete_hint) else msg,
            Toast.LENGTH_LONG
        ).show()
        refresh()
    }

    // ---------------------------------------------------------------- system approval helpers
    /** Builds the system dialog request that lets the user approve changing/deleting files we don't own. */
    private fun grantSender(e: SecurityException, uris: List<Uri>, forDelete: Boolean): IntentSender? {
        return try {
            when {
                Build.VERSION.SDK_INT >= 30 ->
                    if (forDelete) MediaStore.createDeleteRequest(contentResolver, uris).intentSender
                    else MediaStore.createWriteRequest(contentResolver, uris).intentSender
                Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException ->
                    e.userAction.actionIntent.intentSender
                else -> null
            }
        } catch (t: Exception) {
            null
        }
    }

    private fun launchGrant(
        sender: IntentSender,
        onOk: () -> Unit,
        onCancel: () -> Unit = { toast(R.string.op_cancelled) }
    ) {
        afterGrant = onOk
        afterCancel = onCancel
        try {
            grantLauncher.launch(IntentSenderRequest.Builder(sender).build())
        } catch (e: Exception) {
            afterGrant = null
            afterCancel = null
            toast(R.string.rename_failed)
        }
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_LONG).show()
}
