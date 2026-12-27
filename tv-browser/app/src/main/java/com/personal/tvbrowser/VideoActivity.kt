package com.personal.tvbrowser

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import androidx.activity.addCallback
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.personal.tvbrowser.databinding.ActivityVideoBinding

/** Built-in player for direct media links and for files on the device or a USB drive. */
@OptIn(UnstableApi::class)
class VideoActivity : AppCompatActivity() {
    private lateinit var ui: ActivityVideoBinding
    private var player: ExoPlayer? = null
    private var position = 0L

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui = ActivityVideoBinding.inflate(layoutInflater)
        setContentView(ui.root)
        fullscreen(window, true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        position = state?.getLong("position") ?: 0L
        ui.player.controllerAutoShow = false
        ui.player.setShowNextButton(false)
        ui.player.setShowPreviousButton(false)
        onBackPressedDispatcher.addCallback(this) {
            if (ui.player.isControllerFullyVisible) ui.player.hideController() else finish()
        }
    }

    override fun onStart() {
        super.onStart()
        val uri = intent.data ?: return finish()
        // Same sign-in cookie as the page, only for the site it belongs to.
        val cookie = if (Address.isWeb(uri.toString())) CookieManager.getInstance().getCookie(uri.toString()) else null
        val http = DefaultHttpDataSource.Factory()
        if (cookie != null) http.setDefaultRequestProperties(mapOf("Cookie" to cookie))
        else http.setAllowCrossProtocolRedirects(true)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setSeekBackIncrementMs(10000).setSeekForwardIncrementMs(10000).build().also {
                ui.player.player = it
                it.addListener(object : Player.Listener {
                    override fun onPlayerError(e: PlaybackException) {
                        ui.message.text = "This video could not be played.\n${e.errorCodeName}\nPress OK to try again."
                        ui.message.visibility = View.VISIBLE
                    }
                    override fun onPlaybackStateChanged(s: Int) {
                        if (s == Player.STATE_READY) ui.message.visibility = View.GONE
                    }
                })
                it.setMediaItem(MediaItem.fromUri(uri))
                if (position > 0) it.seekTo(position)
                it.prepare(); it.playWhenReady = true
            }
    }

    override fun onStop() {
        super.onStop()
        player?.run { position = if (isCurrentMediaItemLive) 0L else currentPosition; release() }
        ui.player.player = null
        player = null
    }

    override fun onSaveInstanceState(out: Bundle) { out.putLong("position", position); super.onSaveInstanceState(out) }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val p = player ?: return super.dispatchKeyEvent(e)
        val down = e.action == KeyEvent.ACTION_DOWN
        val open = ui.player.isControllerFullyVisible
        when (e.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND ->
                return ui.player.dispatchMediaKeyEvent(e)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (!open) {
                if (down) if (e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) p.seekBack() else p.seekForward()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN ->
                if (!open) {
                    if (down && e.repeatCount == 0) {
                        if (p.playerError != null) p.prepare()
                        ui.player.showController()
                        ui.player.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)?.requestFocus()
                    }
                    return true
                }
        }
        if (open && down && e.keyCode != KeyEvent.KEYCODE_BACK) ui.player.showController()
        return super.dispatchKeyEvent(e)
    }
}
