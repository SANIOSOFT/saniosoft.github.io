package com.personal.myplayer

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.addCallback
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.personal.myplayer.databinding.ActivityPlayerBinding

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {
    private lateinit var ui: ActivityPlayerBinding
    private lateinit var store: Store
    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var tries = 0
    private var triedHls = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (index !in queue.indices) { finish(); return } // app was restarted by the system
        ui = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(ui.root)
        store = Store(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, ui.root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        ui.playerView.controllerAutoShow = false
        ui.playerView.setShowNextButton(false)
        ui.playerView.setShowPreviousButton(false)
        ui.playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { v -> ui.bar.visibility = v })
        ui.next.setOnClickListener { zap(1) }
        ui.prev.setOnClickListener { zap(-1) }
        ui.fav.setOnClickListener { store.toggleFavorite(queue[index]); showFavorite() }
        ui.retry.setOnClickListener { tries = 0; play() }
        onBackPressedDispatcher.addCallback(this) {
            if (ui.playerView.isControllerFullyVisible && ui.errorBox.visibility != View.VISIBLE)
                ui.playerView.hideController() else finish()
        }
    }

    override fun onStart() {
        super.onStart()
        if (!::ui.isInitialized) return
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000).setReadTimeoutMs(15000)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).build().also {
                it.addListener(listener)
                ui.playerView.player = it
            }
        tries = 0; triedHls = false
        play()
        showTitle()
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacksAndMessages(null)
        if (::ui.isInitialized) ui.playerView.player = null
        player?.release()
        player = null
    }

    private fun zap(step: Int) {
        index = Math.floorMod(index + step, queue.size)
        tries = 0; triedHls = false
        play()
        showTitle()
    }

    /** Shows the channel name for a moment without opening the controls. */
    private fun showTitle() {
        ui.bar.visibility = View.VISIBLE
        handler.postDelayed({
            if (!ui.playerView.isControllerFullyVisible) ui.bar.visibility = View.GONE
        }, 3000)
    }

    private fun play(asHls: Boolean = triedHls) {
        val c = queue[index]
        handler.removeCallbacksAndMessages(null)
        ui.errorBox.visibility = View.GONE
        ui.title.text = c.name
        showFavorite()
        store.setLast(c)
        val item = MediaItem.Builder().setUri(c.url)
        if (asHls) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        player?.run { setMediaItem(item.build()); prepare(); playWhenReady = true }
    }

    private fun showFavorite() { ui.fav.text = if (store.isFavorite(queue[index])) "★ Favorite" else "☆ Favorite" }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY) { tries = 0; ui.errorBox.visibility = View.GONE }
        }

        override fun onPlayerError(e: PlaybackException) {
            if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                player?.run { seekToDefaultPosition(); prepare() }
                return
            }
            // Links without a file extension may be HLS: try that once.
            if (e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && !triedHls) {
                triedHls = true
                play()
                return
            }
            val network = e.errorCode in 2000..2999 && e.errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
            ui.errorBox.visibility = View.VISIBLE
            if (network && tries < 6) {
                val wait = minOf(2L shl tries, 20L)
                tries++
                ui.retry.visibility = View.GONE
                ui.errorText.text = "Connection lost. Reconnecting ($tries of 6)…"
                handler.postDelayed({ play() }, wait * 1000)
            } else {
                ui.retry.visibility = View.VISIBLE
                ui.errorText.text = "This channel is not playing.\n${e.errorCodeName}"
                ui.retry.requestFocus()
            }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (!::ui.isInitialized) return super.dispatchKeyEvent(e)
        val hidden = !ui.playerView.isControllerFullyVisible
        val step = when (e.keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP -> 1
            KeyEvent.KEYCODE_CHANNEL_DOWN -> -1
            KeyEvent.KEYCODE_DPAD_UP -> if (hidden) 1 else 0
            KeyEvent.KEYCODE_DPAD_DOWN -> if (hidden) -1 else 0
            else -> 0
        }
        if (step != 0) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) zap(step)
            return true
        }
        val down = e.action == KeyEvent.ACTION_DOWN
        val opens = e.keyCode in intArrayOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
        val retryShown = ui.errorBox.visibility == View.VISIBLE && ui.retry.visibility == View.VISIBLE
        if (hidden && opens && !retryShown) {
            if (down) {
                ui.playerView.showController()
                ui.playerView.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)?.requestFocus()
            }
            return true
        }
        // Keep the controls open while the remote is moving through them.
        if (!hidden && down && e.keyCode != KeyEvent.KEYCODE_BACK) ui.playerView.showController()
        return super.dispatchKeyEvent(e)
    }

    companion object {
        var queue: List<Channel> = emptyList()
        var index = 0
    }
}
