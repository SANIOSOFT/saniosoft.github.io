package com.personal.tvbrowser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.*
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.view.WindowCompat
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import org.json.JSONTokener
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.personal.tvbrowser.databinding.ActivityMainBinding
import org.json.JSONArray

fun fullscreen(w: Window, on: Boolean) {
    WindowCompat.setDecorFitsSystemWindows(w, !on)
    WindowInsetsControllerCompat(w, w.decorView).apply {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
    }
}

class MainActivity : AppCompatActivity() {
    private lateinit var ui: ActivityMainBinding
    private val prefs by lazy { getSharedPreferences("browser", MODE_PRIVATE) }
    private var web: WebView? = null
    private var video: View? = null
    private var videoCallback: WebChromeClient.CustomViewCallback? = null
    private val script by lazy { assets.open("tv.js").bufferedReader().use { it.readText() } }
    private var film: JavaScriptReplyProxy? = null // the video that is playing, in whichever frame it is
    private var filmPosition = 0.0
    private var filmLength = 0.0
    private var filmPlaying = false
    private var filmPage = ""
    private var filmSavedAt = 0L
    private var filmPointer = false
    private var blockedPopup: String? = null
    private var chosenLink = "" // the link under the frame when OK was pressed
    private var chosenAt = 0L
    private var pressedAt = -10 * 60_000L
    private var okHeld = false
    private var menuOpened = false
    private var exitAt = 0L
    private val tiles = Tiles()
    private lateinit var normalAgent: String
    private val isTv by lazy {
        (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    private val voice = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { go(it) }
    }
    private val pickVideo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) play(uri)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui = ActivityMainBinding.inflate(layoutInflater)
        setContentView(ui.root)
        val columns = (resources.configuration.screenWidthDp / 190).coerceIn(2, 6)
        ui.tiles.layoutManager = GridLayoutManager(this, columns).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(i: Int) = if (tiles.isHeader(i)) columns else 1
            }
        }
        ui.tiles.adapter = tiles
        ui.searchBox.setOnClickListener { addressDialog("") }
        ui.cursor.onMove = { hover() }
        ui.cursor.onScroll = { dx, dy -> scroll(-dx, -dy) }
        buildToolbar()
        makeWebView()
        onBackPressedDispatcher.addCallback(this) { back() }
        showHome()
        open(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); open(i) }
    private fun open(i: Intent) {
        val url = i.dataString ?: return
        if (i.action == Intent.ACTION_VIEW && Address.isWeb(url)) go(url)
    }

    // ---- web page ----

    @SuppressLint("SetJavaScriptEnabled")
    private fun makeWebView() {
        val w = try { WebView(this) } catch (e: Exception) {
            AlertDialog.Builder(this).setMessage("Android System WebView is missing or being updated on this TV. Install or update it, then open TV Browser again.")
                .setPositiveButton("OK") { _, _ -> finish() }.show()
            return
        }
        web = w
        ui.page.addView(w, 0, FrameLayout.LayoutParams(-1, -1))
        w.setBackgroundColor(android.graphics.Color.WHITE)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false // adverts before a film start by themselves; without this the film waits forever
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            normalAgent = userAgentString
        }
        applyView()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
            WebViewCompat.addWebMessageListener(w, "tvHost", setOf("*")) { _, m, _, _, reply -> onFilm(m.data, reply) }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true) // players and sign-ins often run on a second address
        installScript()
        w.settings.setSupportMultipleWindows(true) // so that pop-ups reach onCreateWindow
        w.webViewClient = Client()
        w.webChromeClient = Chrome()
        w.setDownloadListener { url, agent, disposition, mime, _ ->
            if (mime != null && (mime.startsWith("video/") || mime.startsWith("audio/") || mime.contains("mpegurl", true)))
                play(Uri.parse(url))
            else download(url, agent, disposition, mime)
        }
    }

    // On by default on TVs: with an Android address some players mix up the advert and the film, and the film never starts.
    private val desktopSite get() = prefs.getBoolean("desktopSite", isTv)
    private val pageWidth get() = if (isTv) prefs.getInt("width", 1280) else 0
    private var installed: ScriptHandler? = null
    private fun fullScript() = "window.__tvWidth=$pageWidth;$script"
    private fun installScript() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        installed?.remove()
        installed = web?.let { WebViewCompat.addDocumentStartJavaScript(it, fullScript(), setOf("*")) }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            val url = r.url.toString()
            if (r.isForMainFrame && Address.isMedia(url) && r.hasGesture()) { play(r.url); return true }
            if (Address.isWeb(url) || url.startsWith("about:")) return false
            if (r.isForMainFrame && r.hasGesture()) toast("This link needs another app, so it was not opened.")
            return true // sites cannot start other apps by themselves
        }
        override fun onPageStarted(v: WebView, url: String, icon: android.graphics.Bitmap?) { saveFilm(); film = null; filmPage = ""; filmPlaying = false; updateToolbar() }
        override fun onPageFinished(v: WebView, url: String) {
            v.evaluateJavascript(fullScript(), null) // does nothing if it is already there
            applyMode()
        }
        override fun doUpdateVisitedHistory(v: WebView, url: String, reload: Boolean) { updateToolbar() }
        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
            closeVideo()
            val url = v.url
            ui.page.removeView(v); v.destroy(); web = null
            makeWebView()
            showHome()
            if (url != null) AlertDialog.Builder(this@MainActivity)
                .setMessage("The page used too much memory and was closed.")
                .setNegativeButton("Home", null)
                .setPositiveButton("Open again") { _, _ -> go(url) }.show()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(v: WebView, p: Int) {
            ui.progress.progress = p
            ui.progress.visibility = if (p < 100 && ui.home.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        }
        /** Same-site windows open in place. Others are pop-ups: they are blocked, and the menu can still open the last one. */
        override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, msg: android.os.Message): Boolean {
            if (!gesture) return false
            val temp = WebView(this@MainActivity)
            temp.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(t: WebView, r: WebResourceRequest): Boolean {
                    val url = r.url.toString()
                    if (Address.isWeb(url)) {
                        val wanted = chosenLink.isNotEmpty() && SystemClock.uptimeMillis() - chosenAt < 5000 && Address.sameSite(url, chosenLink)
                        if (wanted || Address.sameSite(url, web?.url.orEmpty())) web?.loadUrl(url)
                        else {
                            blockedPopup = url
                            // Stay quiet when the page did what was asked. Otherwise say how to open it.
                            val before = web?.url
                            ui.page.postDelayed({
                                if (web?.url == before && video == null && !filmPlaying && !Address.isAdvert(url))
                                    toast("This site wants to open ${Uri.parse(url).host}. To allow it: hold OK, then More.")
                            }, 2500)
                        }
                    }
                    t.post { t.destroy() }
                    return true
                }
            }
            (msg.obj as WebView.WebViewTransport).webView = temp
            msg.sendToTarget()
            return true
        }
        override fun onShowCustomView(v: View, cb: CustomViewCallback) {
            if (video != null) { cb.onCustomViewHidden(); return }
            video = v; videoCallback = cb
            v.setBackgroundColor(android.graphics.Color.BLACK)
            hideToolbar()
            ui.page.addView(v, FrameLayout.LayoutParams(-1, -1))
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            fullscreen(window, true)
            filmPointer = false
            applyMode()
            if (film != null) showBar()
        }
        override fun onHideCustomView() = closeVideo()
        override fun onPermissionRequest(r: PermissionRequest) {
            // Protected video only. Camera and microphone are always refused.
            val ok = r.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
            if (ok.isEmpty()) r.deny() else r.grant(ok.toTypedArray())
        }
        override fun getDefaultVideoPoster(): android.graphics.Bitmap =
            android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
    }

    private fun closeVideo() {
        val v = video ?: return
        video = null
        ui.page.removeView(v)
        videoCallback?.onCustomViewHidden(); videoCallback = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        fullscreen(window, false)
        saveFilm()
        ui.bar.removeCallbacks(hideBar); ui.bar.visibility = View.GONE
        applyMode()
        web?.requestFocus()
    }

    private fun go(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val url = Address.resolve(t)
        if (Address.isMedia(url)) return play(Uri.parse(url))
        ui.home.visibility = View.GONE
        if (isTv) hideToolbar() else showToolbar(false)
        web?.run { onResume(); loadUrl(url); requestFocus() }
        applyMode()
    }

    private fun play(uri: Uri) = startActivity(Intent(this, VideoActivity::class.java).setData(uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))

    private fun download(url: String, agent: String?, disposition: String?, mime: String?) {
        if (!Address.isWeb(url)) return toast("This file cannot be downloaded.")
        val name = URLUtil.guessFileName(url, disposition, mime)
        AlertDialog.Builder(this).setTitle("Download this file?").setMessage("$name\nfrom ${Uri.parse(url).host}")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ ->
                try {
                    val r = DownloadManager.Request(Uri.parse(url)).setMimeType(mime).setTitle(name)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    if (agent != null) r.addRequestHeader("User-Agent", agent)
                    CookieManager.getInstance().getCookie(url)?.let { r.addRequestHeader("Cookie", it) }
                    if (Build.VERSION.SDK_INT >= 29) r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                    else r.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, name)
                    (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(r)
                    toast("Download started")
                } catch (e: Exception) { toast("The download could not start.") }
            }.show()
    }

    // ---- remote control ----

    private val remoteMode get() = isTv && ui.home.visibility != View.VISIBLE && ui.toolbar.visibility != View.VISIBLE

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val key = e.keyCode
        if (ui.home.visibility != View.VISIBLE) {
            val media = when (key) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> "v.paused?v.play():v.pause()"
                KeyEvent.KEYCODE_MEDIA_PLAY -> "v.play()"
                KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> "v.pause()"
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "v.currentTime+=10"
                KeyEvent.KEYCODE_MEDIA_REWIND -> "v.currentTime-=10"
                else -> null
            }
            if (media != null) { if (down) pageVideo(media); return true }
        }
        if (key == KeyEvent.KEYCODE_MENU) {
            if (down && e.repeatCount == 0 && video == null)
                if (ui.toolbar.visibility == View.VISIBLE && isTv) hideToolbar() else showToolbar(true)
            return true
        }
        if (!remoteMode) return super.dispatchKeyEvent(e)
        if (key in OK) {
            if (down && e.repeatCount == 0) { okHeld = true; menuOpened = false }
            else if (down && okHeld && !menuOpened && e.eventTime - e.downTime > 600) {
                menuOpened = true
                if (video == null) showToolbar(true)
                else { filmPointer = !filmPointer; applyMode(); toast(if (filmPointer) "Pointer on. Hold OK to turn it off." else "Pointer off") }
            } else if (!down) {
                pressedAt = SystemClock.uptimeMillis()
                if (okHeld && !menuOpened) when {
                    pointerNow -> click()
                    video != null -> { film?.postMessage("toggle"); showBar() }
                    else -> pressTile()
                }
                okHeld = false
            }
            return true
        }
        val arrow = ARROWS[key]
        if (arrow != null && !pointerNow) {
            if (down) if (video != null) filmKey(arrow, e.repeatCount) else moveTile(arrow)
            return true
        }
        when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (down) ui.cursor.press(key) else ui.cursor.release(key)
                return true
            }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { if (down) pageBy(1); return true }
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { if (down) pageBy(-1); return true }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (!has) { ui.cursor.releaseAll(); okHeld = false }
    }

    // ---- tiles ----

    private val site get() = Uri.parse(web?.url.orEmpty()).host.orEmpty()
    private val pointerSites get() = prefs.getStringSet("pointer", emptySet())!!
    private val pointerNow get() = if (video != null) film == null || filmPointer else site in pointerSites

    /** Shows either the tile frame or the pointer. */
    private fun applyMode() {
        val on = remoteMode && pointerNow
        ui.cursor.visibility = if (on) View.VISIBLE else View.GONE
        if (on) ui.cursor.wake() else ui.cursor.releaseAll()
        web?.evaluateJavascript("window.__tv&&__tv.show&&__tv.show(${isTv && site !in pointerSites})", null)
    }

    private fun moveTile(dir: String) {
        web?.evaluateJavascript("window.__tv&&__tv.move?__tv.move('$dir'):'none'") {
            if (it == "\"top\"" && remoteMode && video == null) showToolbar(true)
        }
    }

    private fun pressTile() {
        val w = web ?: return
        w.evaluateJavascript("window.__tv&&__tv.target?__tv.target():''") { result ->
            val p = (JSONTokener(result).nextValue() as? String)?.split(",") ?: return@evaluateJavascript
            if (video != null) return@evaluateJavascript
            if (p[0] == "ad") { toast("Advert is playing. If it hangs: hold OK, then Reload."); return@evaluateJavascript }
            if (p[0] == "open" && p.size == 2) { val u = Uri.decode(p[1]); if (Address.isWeb(u)) go(u); return@evaluateJavascript }
            if (p.size != 4) return@evaluateJavascript
            chosenLink = Uri.decode(p[3]); chosenAt = SystemClock.uptimeMillis()
            val x = p[0].toFloatOrNull() ?: return@evaluateJavascript
            val y = p[1].toFloatOrNull() ?: return@evaluateJavascript
            // OK on a video that is already running puts it back to full screen.
            if (p[2] == "1") film?.postMessage("arm")
            w.requestFocus()
            tap(w, x.coerceIn(0f, 1f) * w.width, y.coerceIn(0f, 1f) * w.height)
        }
    }

    // ---- films on web pages ----

    private fun onFilm(data: String?, reply: JavaScriptReplyProxy) {
        // This comes from a web page, so read nothing but plain numbers from it.
        val o = try { JSONObject(data ?: return) } catch (e: org.json.JSONException) { return }
        val page = web?.url ?: return
        if (ui.home.visibility == View.VISIBLE || !Address.isWeb(page)) return
        if (o.has("want")) {
            // The film started after an advert. Only follows a key press of the viewer in the last minutes.
            val w = web ?: return
            val x = o.optDouble("x", -1.0); val y = o.optDouble("y", -1.0)
            if (remoteMode && video == null && x in 0.0..1.0 && y in 0.0..1.0 && SystemClock.uptimeMillis() - pressedAt < 5 * 60_000) {
                reply.postMessage("arm")
                w.postDelayed({ if (video == null) tap(w, x.toFloat() * w.width, y.toFloat() * w.height) }, 150)
            }
            return
        }
        val isNew = film == null || filmPage != page
        film = reply; filmPage = page
        filmPosition = o.optDouble("c", 0.0).takeIf { it.isFinite() } ?: 0.0
        filmLength = o.optDouble("d", 0.0).takeIf { it.isFinite() } ?: 0.0
        val was = filmPlaying
        filmPlaying = o.optBoolean("p")
        if (isNew) {
            val old = history().firstOrNull { it.url == page }
            if (old != null && filmPosition < 10 && old.at > 30) { reply.postMessage("to:${old.at}"); toast("Continuing from ${time(old.at)}"); filmPosition = old.at }
            if (video != null) { applyMode(); showBar() }
        }
        if (SystemClock.uptimeMillis() - filmSavedAt > 10000 || was && !filmPlaying) saveFilm()
        if (video != null && (!filmPlaying || ui.bar.visibility == View.VISIBLE)) {
            if (was != filmPlaying) showBar() else drawBar()
        }
    }

    private fun filmKey(dir: String, repeat: Int) {
        when (dir) {
            "left", "right" -> {
                // Holding the key moves faster.
                if (repeat % 3 == 0) film?.postMessage("by:" + (if (dir == "left") -1 else 1) * if (repeat < 6) 10 else 30)
            }
        }
        showBar()
    }

    private val hideBar = Runnable { if (filmPlaying) ui.bar.visibility = View.GONE }
    private fun showBar() {
        if (video == null || film == null) return
        drawBar()
        ui.bar.visibility = View.VISIBLE
        ui.bar.removeCallbacks(hideBar); ui.bar.postDelayed(hideBar, 4000)
    }
    private fun drawBar() {
        ui.barTitle.text = web?.title
        ui.barState.text = if (filmPlaying) "▶" else "❚❚"
        ui.barTime.text = if (filmLength > 0) "${time(filmPosition)} / ${time(filmLength)}" else "LIVE"
        ui.barLine.visibility = if (filmLength > 0) View.VISIBLE else View.INVISIBLE
        ui.barLine.progress = if (filmLength > 0) (filmPosition / filmLength * 1000).toInt() else 0
    }
    private fun time(sec: Double) = sec.toInt().let {
        if (it >= 3600) "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) else "%d:%02d".format(it / 60, it % 60)
    }

    private class Watched(val title: String, val url: String, val at: Double, val length: Double)

    private fun history(): List<Watched> = JSONArray(prefs.getString("history", "[]")).let { a ->
        List(a.length()) { a.getJSONArray(it).run { Watched(getString(0), getString(1), getDouble(2), getDouble(3)) } }
    }
    private fun saveHistory(l: List<Watched>) = prefs.edit().putString("history",
        JSONArray(l.map { JSONArray(listOf(it.title, it.url, it.at, it.length)) }).toString()).apply()

    /** Keeps films of 5 minutes or more until they are nearly finished. */
    private fun saveFilm() {
        if (film == null || filmPage.isEmpty() || filmLength < 300 || filmPosition < 30) return
        filmSavedAt = SystemClock.uptimeMillis()
        val rest = history()
        val old = rest.firstOrNull { it.url == filmPage }
        val title = web?.takeIf { it.url == filmPage }?.title?.ifBlank { null } ?: old?.title ?: Uri.parse(filmPage).host ?: filmPage
        val others = rest.filter { it.url != filmPage }
        saveHistory(if (filmPosition > filmLength * 0.95) others
            else (listOf(Watched(title, filmPage, filmPosition, filmLength)) + others).take(12))
    }

    private val target: View? get() = video ?: web

    private fun click() {
        ui.cursor.wake()
        target?.let { it.requestFocus(); tap(it, ui.cursor.px, ui.cursor.py) }
    }

    private fun tap(v: View, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        send(v, t, t, MotionEvent.ACTION_DOWN, x, y)
        v.postDelayed({ send(v, t, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y) }, 60)
    }

    private fun send(v: View, start: Long, now: Long, action: Int, x: Float, y: Float) {
        val m = MotionEvent.obtain(start, now, action, x, y, 0)
        m.source = InputDevice.SOURCE_TOUCHSCREEN
        v.dispatchTouchEvent(m); m.recycle()
    }

    private fun mouse(action: Int, hs: Float = 0f, vs: Float = 0f) {
        val v = target ?: return
        val now = SystemClock.uptimeMillis()
        val p = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val c = MotionEvent.PointerCoords().apply {
            x = ui.cursor.px; y = ui.cursor.py
            setAxisValue(MotionEvent.AXIS_HSCROLL, hs); setAxisValue(MotionEvent.AXIS_VSCROLL, vs)
        }
        val m = MotionEvent.obtain(now, now, action, 1, arrayOf(p), arrayOf(c), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        v.dispatchGenericMotionEvent(m); m.recycle()
    }

    private fun hover() = mouse(MotionEvent.ACTION_HOVER_MOVE)

    /** Scrolls whatever is under the pointer, like a mouse wheel. Distances are in pixels. */
    private fun scroll(dx: Float, dy: Float) {
        val notch = 64f * resources.displayMetrics.density
        mouse(MotionEvent.ACTION_SCROLL, -dx / notch, dy / notch)
    }

    private fun pageBy(dir: Int) = if (video == null && !pointerNow)
        web?.evaluateJavascript("window.__tv&&__tv.page&&__tv.page($dir)", null) ?: Unit else scroll(0f, -dir * ui.page.height * 0.8f)

    private fun pageVideo(action: String) {
        film?.let {
            it.postMessage(when { "+=" in action -> "by:10"; "-=" in action -> "by:-10"
                action == "v.play()" && filmPlaying || action == "v.pause()" && !filmPlaying -> return
                else -> "toggle" })
            showBar(); return
        }
        web?.evaluateJavascript("""(function(){var all=[];(function f(d){all.push.apply(all,d.querySelectorAll('video,audio'));
            d.querySelectorAll('iframe').forEach(function(i){try{f(i.contentDocument)}catch(e){}})})(document);
            var v=all.find(function(x){return !x.paused})||all.sort(function(a,b){return b.clientWidth-a.clientWidth})[0];
            if(v){$action}})()""", null)
    }

    private fun previousPage(w: WebView) = w.copyBackForwardList().let { it.getItemAtIndex(it.currentIndex - 1)?.url }

    private fun back() {
        val w = web
        when {
            video != null -> closeVideo()
            isTv && ui.toolbar.visibility == View.VISIBLE -> hideToolbar()
            ui.home.visibility != View.VISIBLE && w != null && w.canGoBack() && previousPage(w) != "about:blank" -> w.goBack()
            ui.home.visibility != View.VISIBLE -> showHome()
            SystemClock.uptimeMillis() - exitAt < 2500 -> finish()
            else -> { exitAt = SystemClock.uptimeMillis(); toast("Press Back again to exit") }
        }
    }

    // ---- home and toolbar ----

    private fun showHome() {
        saveFilm()
        closeVideo()
        film = null; filmPage = ""; filmPlaying = false
        ui.toolbar.visibility = View.GONE
        ui.progress.visibility = View.GONE
        ui.cursor.releaseAll(); ui.cursor.visibility = View.GONE
        ui.home.visibility = View.VISIBLE
        web?.run { stopLoading(); loadUrl("about:blank"); post { clearHistory() } }
        tiles.reload()
        if (tiles.itemCount > 1) ui.tiles.post { (ui.tiles.layoutManager?.findViewByPosition(1) ?: ui.searchBox).requestFocus() }
        else ui.searchBox.requestFocus()
    }

    private lateinit var addressButton: TextView
    private lateinit var starButton: TextView
    private lateinit var vpnButton: TextView
    private lateinit var modeButton: TextView

    private fun button(text: String, action: () -> Unit) =
        TextView(ContextThemeWrapper(this, R.style.AppTheme), null, 0, R.style.Btn).also {
            it.text = text
            it.setOnClickListener { action() }
            val d = resources.displayMetrics.density
            ui.buttons.addView(it, ViewGroup.MarginLayoutParams(-2, (44 * d).toInt()).apply { marginEnd = (8 * d).toInt() })
        }

    private fun buildToolbar() {
        addressButton = button("Search") { addressDialog(web?.url.orEmpty()) }
        addressButton.maxWidth = (300 * resources.displayMetrics.density).toInt()
        button("Back") { web?.goBack() }
        button("Forward") { web?.goForward() }
        button("Reload") { web?.reload() }
        button("Home") { showHome() }
        starButton = button("☆ Save") { toggleBookmark() }
        modeButton = button("Tiles") { toggleMode() }
        button("Smaller") { zoom(false) }
        button("Bigger") { zoom(true) }
        vpnButton = button("VPN") { vpnDialog() }
        button("More") { moreDialog() }
    }

    private fun toggleMode() {
        val h = site; if (h.isEmpty()) return
        val on = h !in pointerSites
        prefs.edit().putStringSet("pointer", if (on) pointerSites + h else pointerSites - h).apply()
        hideToolbar()
        toast(if (on) "Pointer is on for $h" else "Tiles are on for $h")
    }

    private fun showToolbar(focus: Boolean) {
        if (ui.home.visibility == View.VISIBLE) return
        ui.cursor.releaseAll(); ui.cursor.visibility = View.GONE
        ui.toolbar.visibility = View.VISIBLE
        updateToolbar()
        if (focus) { ui.toolbar.scrollTo(0, 0); addressButton.requestFocus() }
    }

    private fun hideToolbar() {
        if (!isTv) return
        ui.toolbar.visibility = View.GONE
        if (ui.home.visibility != View.VISIBLE) {
            applyMode()
            web?.requestFocus()
        }
    }

    private fun updateToolbar() {
        val url = web?.url.orEmpty()
        val secure = url.startsWith("https://")
        addressButton.text = (if (secure) "🔒 " else "⚠ ") + (Uri.parse(url).host ?: "Search")
        modeButton.text = if (site in pointerSites) "Mode: Pointer" else "Mode: Tiles"
        vpnButton.text = if (vpnOn()) "VPN: On" else "VPN: Off"
        starButton.text = if (bookmarks().any { it.second == url }) "★ Saved" else "☆ Save"
    }

    private fun addressDialog(current: String, then: (String) -> Unit = ::go) {
        val box = EditText(this).apply {
            hint = "Search or type a website"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            isSingleLine = true
            setText(current); selectAll()
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val frame = FrameLayout(this).apply { setPadding(pad, pad, pad, 0); addView(box) }
        val dialog = AlertDialog.Builder(this).setView(frame)
            .setPositiveButton("Go") { _, _ -> then(box.text.toString()) }
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Speak") { _, _ -> speak() }.create()
        box.setOnEditorActionListener { _, id, e ->
            if (id == EditorInfo.IME_ACTION_GO || e?.keyCode == KeyEvent.KEYCODE_ENTER && e.action == KeyEvent.ACTION_DOWN) {
                dialog.dismiss(); then(box.text.toString()); true
            } else false
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        box.requestFocus()
    }

    private fun speak() {
        try {
            voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
        } catch (e: ActivityNotFoundException) { toast("Voice typing is not available on this TV.") }
    }

    private fun zoom(bigger: Boolean) {
        if (isTv) { // a narrower page is drawn bigger
            val now = pageWidth
            val w = (if (bigger) WIDTHS.lastOrNull { it < now } else WIDTHS.firstOrNull { it > now }) ?: return toast("That is the limit")
            prefs.edit().putInt("width", w).apply()
            installScript()
            web?.evaluateJavascript("window.__tv&&__tv.size&&__tv.size($w)", null)
            toast("Page size ${WIDTHS[2] * 100 / w}%")
        } else {
            val z = (prefs.getInt("zoom", 100) + if (bigger) 15 else -15).coerceIn(55, 250)
            prefs.edit().putInt("zoom", z).apply()
            applyView()
            toast("Text size $z%")
        }
    }

    private fun applyView() = web?.settings?.run {
        textZoom = if (isTv) 100 else prefs.getInt("zoom", 100)
        userAgentString = if (desktopSite)
            normalAgent.replace(Regex("\\(.*?\\)(?= AppleWebKit)"), "(X11; Linux x86_64)").replace(" Mobile", "")
        else normalAgent
    }

    // ---- VPN ----

    /** True when this app's traffic goes through a VPN on the device. */
    private fun vpnOn(): Boolean {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    private fun vpnDialog() {
        val app = packageManager.getLeanbackLaunchIntentForPackage(VPN_APP) ?: packageManager.getLaunchIntentForPackage(VPN_APP)
        AlertDialog.Builder(this).setTitle(if (vpnOn()) "VPN is on" else "VPN is off")
            .setMessage(if (vpnOn()) "The browser and video player are using your VPN."
                else "Connect in a VPN app, then come back. It covers the browser and the video player.")
            .setPositiveButton(if (app != null) "Open Proton VPN" else "Get Proton VPN") { _, _ ->
                start(app ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$VPN_APP")),
                    "Google Play is not available on this device.")
            }
            .setNeutralButton("VPN settings") { _, _ ->
                start(Intent(Settings.ACTION_VPN_SETTINGS), "This TV has no VPN settings page. Open your VPN app instead.")
            }
            .setNegativeButton("Close", null).show()
    }

    private fun start(i: Intent, missing: String) =
        try { startActivity(i) } catch (e: ActivityNotFoundException) { toast(missing) }

    private fun moreDialog() {
        val desktop = desktopSite
        AlertDialog.Builder(this).setItems(arrayOf("Desktop site: ${if (desktop) "On" else "Off"}",
            "Play a video file", "Clear history, cookies and sign-ins") +
            listOfNotNull(blockedPopup?.let { "Open blocked page: ${Uri.parse(it).host}" })) { _, i ->
            when (i) {
                0 -> { prefs.edit().putBoolean("desktopSite", !desktop).apply(); applyView(); web?.reload() }
                1 -> pickFile()
                2 -> clearData()
                3 -> blockedPopup?.let { go(it) }
            }
        }.show()
    }

    private fun pickFile() = try { pickVideo.launch(arrayOf("video/*", "audio/*")) }
        catch (e: ActivityNotFoundException) { toast("This TV has no file picker.") }

    private fun clearData() {
        AlertDialog.Builder(this).setMessage("Clear history, cookies and sign-ins? Saved pages stay.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ ->
                CookieManager.getInstance().removeAllCookies(null)
                film = null; saveHistory(emptyList())
                WebStorage.getInstance().deleteAllData()
                web?.run { clearCache(true); clearFormData() }
                showHome(); toast("Cleared")
            }.show()
    }

    // ---- bookmarks ----

    private fun bookmarks(): List<Pair<String, String>> = JSONArray(prefs.getString("bookmarks", "[]")).let { a ->
        List(a.length()) { a.getJSONArray(it).run { getString(0) to getString(1) } }
    }
    private fun save(l: List<Pair<String, String>>) = prefs.edit()
        .putString("bookmarks", JSONArray(l.map { JSONArray(listOf(it.first, it.second)) }).toString()).apply()

    private fun toggleBookmark() {
        val url = web?.url ?: return
        val all = bookmarks()
        if (all.any { it.second == url }) save(all.filter { it.second != url })
        else save(all + ((web?.title?.ifBlank { null } ?: Uri.parse(url).host ?: url) to url))
        updateToolbar()
    }

    private class Tile(val name: String, val url: String = "", val note: String = "", val hold: (() -> Unit)? = null)

    private inner class Tiles : RecyclerView.Adapter<Tiles.VH>() {
        inner class VH(val t: TextView) : RecyclerView.ViewHolder(t)
        private var items = emptyList<Tile>()
        fun isHeader(i: Int) = items[i].url.isEmpty()
        val vpnIndex get() = items.indexOfFirst { it.url == VPN }

        fun reload() {
            val watched = history()
            items = buildList {
                if (watched.isNotEmpty()) {
                    add(Tile("Continue watching"))
                    watched.forEach { w -> add(Tile(w.title, w.url, "${time(w.length - w.at)} left") {
                        confirmRemove(w.title) { saveHistory(history().filter { it.url != w.url }) }
                    }) }
                }
                add(Tile("My websites"))
                bookmarks().forEach { (n, u) -> add(Tile(n, u, Uri.parse(u).host.orEmpty()) {
                    confirmRemove(n) { save(bookmarks().filter { it.second != u }) }
                }) }
                add(Tile("+ Add website", ADD))
                add(Tile("Movies and TV"))
                add(Tile("YouTube", "https://www.youtube.com"))
                add(Tile("Tamasha", "https://www.tamashaweb.com"))
                add(Tile("ARY Plus", "https://aryplus.tv"))
                add(Tile("tapmad", "https://www.tapmad.com"))
                add(Tile("Internet Archive films", "https://archive.org/details/feature_films"))
                add(Tile("▶ Play a video file", PLAY_FILE))
                add(Tile("More"))
                add(Tile("Google", "https://www.google.com"))
                add(Tile("Geo News", "https://www.geo.tv"))
                add(Tile("Cricinfo", "https://www.espncricinfo.com"))
                add(Tile("Daraz", "https://www.daraz.pk"))
                add(Tile("VPN", VPN))
            }
            notifyDataSetChanged()
        }

        private fun confirmRemove(name: String, remove: () -> Unit) {
            AlertDialog.Builder(this@MainActivity).setMessage("Remove \"$name\"?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove") { _, _ -> remove(); reload(); ui.searchBox.requestFocus() }.show()
        }

        override fun getItemCount() = items.size
        override fun getItemViewType(i: Int) = if (isHeader(i)) 0 else 1
        override fun onCreateViewHolder(p: ViewGroup, type: Int): VH {
            val d = resources.displayMetrics.density
            val themed = ContextThemeWrapper(p.context, R.style.AppTheme)
            if (type == 0) return VH(TextView(themed).apply {
                layoutParams = RecyclerView.LayoutParams(-1, -2)
                setPadding((6 * d).toInt(), (12 * d).toInt(), 0, (4 * d).toInt())
                textSize = 18f; setTextColor(getColor(R.color.text)); setTypeface(null, android.graphics.Typeface.BOLD)
            })
            return VH(TextView(themed, null, 0, R.style.Btn).apply {
                layoutParams = RecyclerView.LayoutParams(-1, (92 * d).toInt()).apply { val m = (6 * d).toInt(); setMargins(m, m, m, m) }
                isSingleLine = false; maxLines = 3; textSize = 17f
                setOnFocusChangeListener { v, on -> v.animate().scaleX(if (on) 1.06f else 1f).scaleY(if (on) 1.06f else 1f).setDuration(120).start() }
            })
        }
        override fun onBindViewHolder(h: VH, i: Int) {
            val t = items[i]
            if (isHeader(i)) { h.t.text = t.name; return }
            val name = if (t.url == VPN) (if (vpnOn()) "VPN: On" else "VPN: Off") else t.name
            h.t.text = if (t.note.isEmpty()) name else android.text.SpannableString("$name\n${t.note}").apply {
                setSpan(android.text.style.RelativeSizeSpan(0.75f), name.length + 1, length, 0)
                setSpan(android.text.style.ForegroundColorSpan(getColor(R.color.muted)), name.length + 1, length, 0)
            }
            h.t.setOnClickListener {
                when (t.url) {
                    PLAY_FILE -> pickFile()
                    VPN -> vpnDialog()
                    ADD -> addressDialog("") { addWebsite(it) }
                    else -> go(t.url)
                }
            }
            h.t.setOnLongClickListener { t.hold?.invoke(); true }
        }
    }

    private fun addWebsite(text: String) {
        val url = Address.resolve(text)
        val host = Uri.parse(url).host
        if (text.isBlank() || host == null || " " in text.trim() || "." !in text) return toast("Type a website address, like example.com")
        if (bookmarks().none { it.second == url }) save(bookmarks() + (host.removePrefix("www.") to url))
        go(url)
    }

    private companion object {
        const val VPN_APP = "ch.protonvpn.android"
        val WIDTHS = listOf(960, 1120, 1280, 1440, 1600, 1920)
        const val ADD = "app:add"
        val OK = intArrayOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A)
        val ARROWS = mapOf(KeyEvent.KEYCODE_DPAD_LEFT to "left", KeyEvent.KEYCODE_DPAD_RIGHT to "right",
            KeyEvent.KEYCODE_DPAD_UP to "up", KeyEvent.KEYCODE_DPAD_DOWN to "down")
        const val PLAY_FILE = "app:file"
        const val VPN = "app:vpn"
    }

    override fun onResume() {
        super.onResume()
        updateToolbar()
        tiles.notifyItemChanged(tiles.vpnIndex, 0)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onStart() { super.onStart(); web?.onResume() }
    override fun onStop() { film?.postMessage("pause"); saveFilm(); web?.onPause(); CookieManager.getInstance().flush(); super.onStop() }
    override fun onDestroy() { web?.let { ui.page.removeView(it); it.destroy() }; web = null; super.onDestroy() }
}
