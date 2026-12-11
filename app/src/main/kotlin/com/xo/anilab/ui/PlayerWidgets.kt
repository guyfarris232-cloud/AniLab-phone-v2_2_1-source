package com.xo.anilab.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Round translucent icon button drawn by hand (no drawable files needed). */
class IconButton(ctx: Context, kind: Kind, private val circle: Boolean = true) : View(ctx) {

    enum class Kind { BACK, PLAY, PAUSE, REPLAY, FORWARD, CC, EXTERNAL, DOWNLOAD }

    var kind: Kind = kind
        set(v) { if (field != v) { field = v; invalidate() } }

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66555555 }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
    }
    private val path = Path()

    init { isClickable = true; isFocusable = true }

    override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f
        val dim = if (isPressed) 0.6f else 1f
        stroke.alpha = (255 * dim).toInt(); fill.alpha = (255 * dim).toInt(); text.alpha = (255 * dim).toInt()
        if (circle) c.drawCircle(cx, cy, r, bg)
        if (isFocused) {
            ring.strokeWidth = r * 0.07f
            c.drawCircle(cx, cy, r - ring.strokeWidth, ring)
        }
        val m = r * (if (kind == Kind.PLAY || kind == Kind.PAUSE) 0.42f else 0.40f)
        stroke.strokeWidth = max(2f, r * 0.085f)
        c.save()
        c.translate(cx, cy)
        when (kind) {
            Kind.BACK -> {
                path.reset(); path.moveTo(0.35f * m, -0.95f * m); path.lineTo(-0.45f * m, 0f); path.lineTo(0.35f * m, 0.95f * m)
                c.drawPath(path, stroke)
            }
            Kind.PLAY -> {
                path.reset(); path.moveTo(-0.55f * m, -1f * m); path.lineTo(-0.55f * m, 1f * m); path.lineTo(0.95f * m, 0f); path.close()
                c.drawPath(path, fill)
            }
            Kind.PAUSE -> {
                c.drawRoundRect(RectF(-0.8f * m, -m, -0.2f * m, m), m * 0.12f, m * 0.12f, fill)
                c.drawRoundRect(RectF(0.2f * m, -m, 0.8f * m, m), m * 0.12f, m * 0.12f, fill)
            }
            Kind.REPLAY, Kind.FORWARD -> drawSeekIcon(c, r * 0.78f, kind == Kind.REPLAY)
            Kind.CC -> {
                c.drawRoundRect(RectF(-1.15f * m, -0.85f * m, 1.15f * m, 0.85f * m), m * 0.3f, m * 0.3f, stroke)
                text.textSize = m * 0.95f
                c.drawText("CC", 0f, m * 0.33f, text)
            }
            Kind.EXTERNAL -> {
                path.reset()
                path.moveTo(-0.1f * m, -0.8f * m); path.lineTo(-0.8f * m, -0.8f * m); path.lineTo(-0.8f * m, 0.8f * m)
                path.lineTo(0.8f * m, 0.8f * m); path.lineTo(0.8f * m, 0.1f * m)
                path.moveTo(0f, 0f); path.lineTo(0.85f * m, -0.85f * m)
                path.moveTo(0.1f * m, -0.85f * m); path.lineTo(0.85f * m, -0.85f * m); path.lineTo(0.85f * m, -0.1f * m)
                c.drawPath(path, stroke)
            }
            Kind.DOWNLOAD -> {
                path.reset()
                path.moveTo(0f, -0.9f * m); path.lineTo(0f, 0.45f * m)
                path.moveTo(-0.55f * m, -0.1f * m); path.lineTo(0f, 0.5f * m); path.lineTo(0.55f * m, -0.1f * m)
                path.moveTo(-0.8f * m, 0.35f * m); path.lineTo(-0.8f * m, 0.9f * m); path.lineTo(0.8f * m, 0.9f * m); path.lineTo(0.8f * m, 0.35f * m)
                c.drawPath(path, stroke)
            }
        }
        c.restore()
    }

    /** Circular arrow with "10" inside; [mirror] flips it for rewind. Canvas origin is the center. */
    private fun drawSeekIcon(c: Canvas, R: Float, mirror: Boolean) {
        val oval = RectF(-R, -R, R, R)
        val start = -60f
        val sweep = 285f
        c.save()
        if (mirror) c.scale(-1f, 1f)
        c.drawArc(oval, start, sweep, false, stroke)
        val endRad = Math.toRadians((start + sweep).toDouble())
        val px = (R * cos(endRad)).toFloat()
        val py = (R * sin(endRad)).toFloat()
        val dx = (-sin(endRad)).toFloat()      // direction of travel (clockwise)
        val dy = cos(endRad).toFloat()
        val a = R * 0.42f
        path.reset()
        path.moveTo(px + dx * a, py + dy * a)
        path.lineTo(px - dy * a * 0.9f, py + dx * a * 0.9f)
        path.lineTo(px + dy * a * 0.9f, py - dx * a * 0.9f)
        path.close()
        c.drawPath(path, fill)
        c.restore()
        text.textSize = R * 0.82f
        c.drawText("10", 0f, R * 0.29f, text)
    }
}

/** Thin seek bar with a red thumb, like the reference screenshot. */
class SeekView(ctx: Context) : View(ctx) {
    var duration = 0L
    var position = 0L
    var buffered = 0L
    var dragging = false
        private set
    var onSeek: ((Long) -> Unit)? = null
    var onPreview: ((Long) -> Unit)? = null
    var onScrub: ((Boolean) -> Unit)? = null

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF; strokeCap = Paint.Cap.ROUND }
    private val buf = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); strokeCap = Paint.Cap.ROUND }
    private val prog = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.ACCENT; strokeCap = Paint.Cap.ROUND }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (C.ACCENT and 0x00FFFFFF) or 0x55000000 }
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.ACCENT }
    private val pad get() = context.dpf(12f)

    fun set(pos: Long, dur: Long, buf: Long) {
        if (dragging) return
        position = pos; duration = dur; buffered = buf
        invalidate()
    }

    private fun frac(v: Long) = if (duration > 0) (v.toFloat() / duration).coerceIn(0f, 1f) else 0f

    override fun onDraw(c: Canvas) {
        val y = height / 2f
        val l = pad
        val r = width - pad
        val w = r - l
        val th = context.dpf(4f)
        track.strokeWidth = th; buf.strokeWidth = th; prog.strokeWidth = th
        c.drawLine(l, y, r, y, track)
        c.drawLine(l, y, l + w * frac(buffered), y, buf)
        val x = l + w * frac(position)
        c.drawLine(l, y, x, y, prog)
        c.drawCircle(x, y, context.dpf(if (dragging) 15f else 12f), halo)
        c.drawCircle(x, y, context.dpf(if (dragging) 9f else 7f), thumb)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (duration <= 0) return true
        val l = pad
        val w = width - 2 * pad
        fun at(x: Float) = (((x - l) / w).coerceIn(0f, 1f) * duration).toLong()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true; onScrub?.invoke(true)
                position = at(e.x); onPreview?.invoke(position); invalidate()
            }
            MotionEvent.ACTION_MOVE -> { position = at(e.x); onPreview?.invoke(position); invalidate() }
            MotionEvent.ACTION_UP -> {
                position = at(e.x); dragging = false
                onSeek?.invoke(position); onScrub?.invoke(false); invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false; onScrub?.invoke(false); invalidate() }
        }
        return true
    }
}
