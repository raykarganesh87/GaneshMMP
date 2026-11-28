package com.example.tvplayer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface

class ImageViewerActivity : AppCompatActivity() {

    private lateinit var img: ImageView
    private lateinit var caption: TextView
    private var items: List<MediaFile> = emptyList()
    private var index = 0
    private var slideshow = false
    private var gen = 0
    private val handler = Handler(Looper.getMainLooper())
    private val nextRunnable = Runnable { if (slideshow) move(1) }
    private lateinit var detector: GestureDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_image)
        img = findViewById(R.id.image)
        caption = findViewById(R.id.caption)

        items = Session.items
        if (items.isEmpty()) {
            finish()
            return
        }
        index = intent.getIntExtra("index", 0).coerceIn(0, items.size - 1)

        detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float
            ): Boolean {
                move(if (velocityX < 0) 1 else -1)
                return true
            }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                toggleSlideshow()
                return true
            }
        })
        show()
    }

    private fun move(d: Int) {
        if (items.isEmpty()) return
        index = (index + d + items.size) % items.size
        show()
    }

    private fun toggleSlideshow() {
        slideshow = !slideshow
        if (slideshow) show() else {
            handler.removeCallbacks(nextRunnable)
            updateCaption()
        }
    }

    private fun updateCaption() {
        val item = items[index]
        caption.text = "${index + 1}/${items.size}   ${item.title}" +
            if (slideshow) "   [Slideshow ON - OK to stop]" else "   [OK = start slideshow]"
    }

    private fun show() {
        handler.removeCallbacks(nextRunnable)
        val g = ++gen
        updateCaption()
        val uri = items[index].uri
        Thread {
            val bmp = decode(uri)
            runOnUiThread {
                if (g != gen || isFinishing || isDestroyed) return@runOnUiThread
                if (bmp != null) img.setImageBitmap(bmp) else caption.text = getString(R.string.cannot_open)
                if (slideshow) handler.postDelayed(nextRunnable, 4000)
            }
        }.start()
    }

    private fun decode(uri: Uri): Bitmap? {
        return try {
            val cr = contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val max = 2048
            var sample = 1
            while (bounds.outWidth / sample > max || bounds.outHeight / sample > max) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp: Bitmap = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null
            val orientation = try {
                cr.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (t: Throwable) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val m = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
                else -> return bmp
            }
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        } catch (t: Throwable) {
            null
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT -> { move(1); true }
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { move(-1); true }
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { toggleSlideshow(); true }
        else -> super.onKeyDown(keyCode, event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean =
        detector.onTouchEvent(event) || super.onTouchEvent(event)

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(nextRunnable)
    }
}
