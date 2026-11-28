package com.example.tvplayer

import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private var isVideo = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)
        playerView = findViewById(R.id.playerView)
        isVideo = intent.getBooleanExtra("video", true)
        if (!isVideo) playerView.controllerShowTimeoutMs = 0 // keep controls visible for music
    }

    override fun onStart() {
        super.onStart()
        val files = Session.items
        if (files.isEmpty()) {
            finish()
            return
        }
        val index = intent.getIntExtra("index", 0).coerceIn(0, files.size - 1)

        val items = files.map { f ->
            MediaItem.Builder()
                .setUri(f.uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(f.title).build())
                .build()
        }
        val p = ExoPlayer.Builder(this).build()
        player = p
        playerView.player = p
        if (!isVideo) {
            p.addListener(object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    showArt(p.currentMediaItemIndex)
                }
            })
            showArt(index)
        }
        p.setMediaItems(items, index, 0L)
        p.prepare()
        p.playWhenReady = true
    }

    private fun showArt(i: Int) {
        val files = Session.items
        if (i < 0 || i >= files.size) return
        Thumbs.loadAsync(this, files[i]) { bmp ->
            if (!isDestroyed) playerView.defaultArtwork = BitmapDrawable(resources, bmp)
        }
    }

    // Lets the remote's D-pad and media keys control the player
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        playerView.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)

    override fun onStop() {
        super.onStop()
        playerView.player = null
        player?.release()
        player = null
    }
}
