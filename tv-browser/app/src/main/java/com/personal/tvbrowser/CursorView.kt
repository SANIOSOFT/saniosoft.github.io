package com.personal.tvbrowser

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.Choreographer
import android.view.KeyEvent
import android.view.View

/** Pointer moved by the arrow keys. It speeds up while a key is held and scrolls at the edges. */
class CursorView(c: Context, a: AttributeSet?) : View(c, a), Choreographer.FrameCallback {
    var px = 0f; private set
    var py = 0f; private set
    var onScroll: (dx: Float, dy: Float) -> Unit = { _, _ -> }
    var onMove: () -> Unit = {}

    private val d = resources.displayMetrics.density
    private val held = HashSet<Int>()
    private var speed = 0f
    private var lastFrame = 0L
    private var running = false
    private val hide = Runnable { alpha = 0f }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 2f * d; strokeJoin = Paint.Join.ROUND
    }
    private val arrow = Path().apply {
        moveTo(0f, 0f); lineTo(0f, 25f * d); lineTo(6f * d, 19f * d); lineTo(10.5f * d, 28f * d)
        lineTo(15f * d, 26f * d); lineTo(10.5f * d, 17.5f * d); lineTo(18f * d, 17f * d); close()
    }

    init { isFocusable = false; isClickable = false }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (ow == 0 || oh == 0) { px = w / 2f; py = h / 2f }
        else { px = px.coerceIn(0f, w - 1f); py = py.coerceIn(0f, h - 1f) }
    }

    fun press(key: Int) {
        if (!held.add(key)) return
        wake()
        if (!running) {
            running = true; speed = 130f; lastFrame = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun release(key: Int) { held.remove(key) }
    fun releaseAll() = held.clear()

    /** Shows the pointer, then hides it after a few quiet seconds. */
    fun wake() { alpha = 1f; removeCallbacks(hide); postDelayed(hide, 5000) }

    override fun doFrame(now: Long) {
        if (held.isEmpty() || width == 0) { running = false; return }
        val dt = if (lastFrame == 0L) 1f / 60 else ((now - lastFrame) / 1e9f).coerceAtMost(0.05f)
        lastFrame = now
        speed = (speed + 700f * dt).coerceAtMost(720f)
        val step = speed * d * dt
        val dx = axis(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT) * step
        val dy = axis(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN) * step
        val nx = px + dx; val ny = py + dy
        px = nx.coerceIn(0f, width - 1f); py = ny.coerceIn(0f, height - 1f)
        if (nx != px || ny != py) onScroll(nx - px, ny - py)
        wake(); invalidate(); onMove()
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun axis(minus: Int, plus: Int) = (if (plus in held) 1 else 0) - (if (minus in held) 1 else 0)

    override fun onDraw(c: Canvas) {
        c.translate(px, py); c.drawPath(arrow, fill); c.drawPath(arrow, edge)
    }

    override fun onDetachedFromWindow() { held.clear(); removeCallbacks(hide); super.onDetachedFromWindow() }
}
