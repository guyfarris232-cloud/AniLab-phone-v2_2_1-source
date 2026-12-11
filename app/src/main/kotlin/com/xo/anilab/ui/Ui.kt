package com.xo.anilab.ui

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.xo.anilab.R
import com.xo.anilab.data.Api
import com.xo.anilab.data.Post

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** Horizontal screen margin (dp) used by every screen. */
const val PAD = 16

object C {
    val BG = 0xFF0B0B0E.toInt()
    val SURFACE = 0xFF15151B.toInt()
    val SURFACE2 = 0xFF1F1F27.toInt()
    val ACCENT = 0xFFFF3B5C.toInt()
    val ACCENT2 = 0xFFFF7A3D.toInt()
    val TEXT = 0xFFF4F4F6.toInt()
    val SOFT = 0xFFCFCFD6.toInt()
    val MUTED = 0xFF9B9BA6.toInt()
}

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
fun Context.dpf(value: Float): Float = value * resources.displayMetrics.density

fun Context.openPost(id: Int) {
    startActivity(Intent(this, PostActivity::class.java).putExtra(PostActivity.EXTRA_ID, id))
}

fun View.show(visible: Boolean) {
    visibility = if (visible) View.VISIBLE else View.GONE
}

fun View.roundCorners(radiusPx: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
        }
    }
    clipToOutline = true
}

/** Smoothly enlarge a view while it has focus (the Netflix-style TV cursor). */
fun View.scaleOnFocus(scale: Float = 1.08f, onChange: ((Boolean) -> Unit)? = null) {
    setOnFocusChangeListener { v, focused ->
        v.animate()
            .scaleX(if (focused) scale else 1f)
            .scaleY(if (focused) scale else 1f)
            .translationZ(if (focused) v.context.dpf(12f) else 0f)
            .setDuration(120)
            .start()
        onChange?.invoke(focused)
    }
}

// ---------------------------------------------------------------- text & buttons

fun Context.bodyText(text: String, sizeSp: Float = 14f, color: Int = C.MUTED): TextView {
    val tv = TextView(this)
    tv.text = text
    tv.textSize = sizeSp
    tv.setTextColor(color)
    return tv
}

fun Context.sectionTitle(text: String): TextView {
    val tv = TextView(this)
    tv.text = text
    tv.textSize = 18f
    tv.typeface = Typeface.DEFAULT_BOLD
    tv.setTextColor(C.TEXT)
    tv.setPadding(dp(PAD), dp(20), dp(PAD), dp(8))
    return tv
}

fun Context.focusButton(label: String, primary: Boolean = false, onClick: () -> Unit): TextView {
    val tv = TextView(this)
    tv.text = label
    tv.textSize = 15f
    tv.typeface = Typeface.DEFAULT_BOLD
    tv.gravity = Gravity.CENTER
    tv.setPadding(dp(20), dp(10), dp(20), dp(10))
    tv.setBackgroundResource(if (primary) R.drawable.btn_primary else R.drawable.btn_ghost)
    tv.setTextColor(Color.WHITE)
    tv.isFocusable = true
    tv.isClickable = true
    tv.setOnFocusChangeListener { v, focused ->
        (v as TextView).setTextColor(if (focused) Color.BLACK else Color.WHITE)
    }
    tv.setOnClickListener { onClick() }
    return tv
}

private fun TextView.refreshChipColor() {
    setTextColor(if (isActivated || isFocused) Color.BLACK else Color.WHITE)
}

fun TextView.setChipSelected(selected: Boolean) {
    isActivated = selected
    refreshChipColor()
}

fun Context.chip(label: String, selected: Boolean = false, onClick: () -> Unit): TextView {
    val tv = TextView(this)
    tv.text = label
    tv.textSize = 14f
    tv.typeface = Typeface.DEFAULT_BOLD
    tv.gravity = Gravity.CENTER
    tv.setPadding(dp(18), dp(8), dp(18), dp(8))
    tv.setBackgroundResource(R.drawable.chip_bg)
    tv.isFocusable = true
    tv.isClickable = true
    tv.isActivated = selected
    tv.refreshChipColor()
    tv.setOnFocusChangeListener { v, _ -> (v as TextView).refreshChipColor() }
    tv.setOnClickListener { onClick() }
    return tv
}

fun TextView.gradientText(from: Int, to: Int) {
    val w = paint.measureText(text.toString())
    paint.shader = LinearGradient(0f, 0f, w, 0f, from, to, Shader.TileMode.CLAMP)
    invalidate()
}

// ---------------------------------------------------------------- skeletons

class ShimmerView(ctx: Context) : View(ctx) {
    private var anim: ValueAnimator? = null

    init {
        background = GradientDrawable().apply {
            setColor(C.SURFACE2)
            cornerRadius = ctx.dpf(8f)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim = ValueAnimator.ofFloat(0.35f, 0.9f).apply {
            duration = 750
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { this@ShimmerView.alpha = it.animatedValue as Float }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        super.onDetachedFromWindow()
    }
}

fun Context.skeletonRow(count: Int = 8, wDp: Int = 120, hDp: Int = 180): View {
    val row = LinearLayout(this)
    row.orientation = LinearLayout.HORIZONTAL
    row.setPadding(dp(PAD), dp(6), 0, dp(6))
    repeat(count) {
        val lp = LinearLayout.LayoutParams(dp(wDp), dp(hDp))
        lp.rightMargin = dp(12)
        row.addView(ShimmerView(this), lp)
    }
    return row
}

fun Context.skeletonBlock(hDp: Int): View {
    val v = ShimmerView(this)
    v.layoutParams = LinearLayout.LayoutParams(MATCH, dp(hDp)).apply { setMargins(dp(PAD), dp(8), dp(PAD), dp(8)) }
    return v
}

// ---------------------------------------------------------------- Top-10 number

class RankView(ctx: Context) : View(ctx) {
    var n: Int = 1
        set(value) {
            field = value
            invalidate()
        }

    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dpf(3f)
        strokeJoin = Paint.Join.ROUND
        color = 0xFF6B6B78.toInt()
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = C.BG
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    override fun onDraw(canvas: Canvas) {
        val size = height * (if (n >= 10) 0.3f else 0.6f)
        outline.textSize = size
        fill.textSize = size
        val x = width / 2f
        val y = height - context.dpf(10f)
        val s = n.toString()
        canvas.drawText(s, x, y, outline)
        canvas.drawText(s, x, y, fill)
    }
}

// ---------------------------------------------------------------- poster rows

class PosterAdapter(
    private val widthDp: Int,
    private val heightDp: Int,
    private val ranked: Boolean = false,
    private val onClick: (Post) -> Unit,
    private val onLong: ((Post) -> Unit)? = null
) : RecyclerView.Adapter<PosterAdapter.VH>() {

    private val items = ArrayList<Post>()

    class VH(root: View, val card: View, val image: ImageView, val badge: TextView, val rank: RankView?) :
        RecyclerView.ViewHolder(root) {
        var post: Post? = null
    }

    fun snapshot(): List<Post> = items

    fun set(list: List<Post>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun setPlaceholders(n: Int) {
        items.clear()
        repeat(n) { items.add(Post(-1, "", "")) }
        notifyDataSetChanged()
    }

    fun append(list: List<Post>) {
        val start = items.size
        items.addAll(list)
        notifyItemRangeInserted(start, list.size)
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        val card = FrameLayout(ctx)
        card.setBackgroundResource(R.drawable.focus_bg)
        card.isFocusable = true
        card.isClickable = true
        card.setPadding(ctx.dp(3), ctx.dp(3), ctx.dp(3), ctx.dp(3))

        val image = ImageView(ctx)
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        image.setBackgroundColor(C.SURFACE2)
        image.roundCorners(ctx.dpf(8f))
        card.addView(image, FrameLayout.LayoutParams(MATCH, MATCH))

        val badge = TextView(ctx)
        badge.textSize = 9f
        badge.typeface = Typeface.DEFAULT_BOLD
        badge.setTextColor(Color.WHITE)
        badge.setPadding(ctx.dp(5), ctx.dp(2), ctx.dp(5), ctx.dp(2))
        badge.background = GradientDrawable().apply {
            setColor(0xA6000000.toInt())
            cornerRadius = ctx.dpf(4f)
        }
        card.addView(badge, FrameLayout.LayoutParams(WRAP, WRAP).apply {
            gravity = Gravity.TOP or Gravity.START
            setMargins(ctx.dp(9), ctx.dp(9), 0, 0)
        })

        val root: View
        var rank: RankView? = null
        val margin = ctx.dp(6)
        if (ranked) {
            val row = LinearLayout(ctx)
            row.orientation = LinearLayout.HORIZONTAL
            row.clipChildren = false
            rank = RankView(ctx)
            row.addView(rank, LinearLayout.LayoutParams(ctx.dp(54), MATCH))
            row.addView(card, LinearLayout.LayoutParams(ctx.dp(widthDp), ctx.dp(heightDp)))
            val lp = RecyclerView.LayoutParams(WRAP, ctx.dp(heightDp))
            lp.setMargins(margin, margin, margin, margin)
            row.layoutParams = lp
            root = row
        } else {
            val lp = if (widthDp > 0) RecyclerView.LayoutParams(ctx.dp(widthDp), ctx.dp(heightDp))
            else RecyclerView.LayoutParams(MATCH, ctx.dp(heightDp))
            lp.setMargins(margin, margin, margin, margin)
            card.layoutParams = lp
            root = card
        }

        val vh = VH(root, card, image, badge, rank)
        // keyboard / D-pad focus (external keyboards, Chromebooks)
        card.scaleOnFocus { focused -> if (focused) vh.post?.let { Api.prefetchPost(it.id) } }
        // touch: small press-in animation; never consumes the event so tap / long-press / scroll still work
        card.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
        return vh
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val post = items[position]
        holder.post = post
        val placeholder = post.id < 0
        holder.card.isFocusable = !placeholder
        holder.card.isClickable = !placeholder
        holder.image.alpha = if (placeholder) 0.45f else 1f
        holder.rank?.n = position + 1
        holder.badge.text = post.age
        holder.badge.show(post.age.isNotEmpty() && !ranked)
        if (post.poster.isNotEmpty()) holder.image.load(post.poster) else holder.image.setImageDrawable(null)
        if (placeholder) {
            holder.card.setOnClickListener(null)
            holder.card.setOnLongClickListener(null)
        } else {
            holder.card.setOnClickListener { onClick(post) }
            holder.card.setOnLongClickListener {
                onLong?.invoke(post)
                onLong != null
            }
        }
    }
}

/** A horizontally scrolling row of posters. */
fun Context.posterRow(
    posts: List<Post>,
    ranked: Boolean = false,
    onLong: ((Post) -> Unit)? = null,
    onClick: (Post) -> Unit
): RecyclerView {
    val rv = RecyclerView(this)
    rv.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
    val adapter = PosterAdapter(120, 180, ranked, onClick, onLong)
    adapter.set(posts)
    rv.adapter = adapter
    rv.setHasFixedSize(true)
    rv.setItemViewCacheSize(6)
    rv.setPadding(dp(PAD - 6), dp(6), dp(PAD - 6), dp(6))
    rv.clipToPadding = false
    rv.clipChildren = false
    rv.layoutParams = LinearLayout.LayoutParams(MATCH, dp(204))
    return rv
}

// ---------------------------------------------------------------- hero banner

/**
 * Phone hero: the poster fills the width, fades into the page background at the bottom,
 * and [content] (title, meta, buttons) sits on top of that fade.
 */
fun Context.heroBanner(heightDp: Int, posterUrl: String, content: View): FrameLayout {
    val hero = FrameLayout(this)
    hero.clipChildren = false
    hero.layoutParams = LinearLayout.LayoutParams(MATCH, dp(heightDp))
    hero.setBackgroundColor(C.BG)

    val img = ImageView(this)
    img.scaleType = ImageView.ScaleType.CENTER_CROP
    img.setBackgroundColor(C.SURFACE2)
    if (posterUrl.isNotEmpty()) img.load(posterUrl)
    hero.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))

    val bottom = View(this)
    bottom.setBackgroundResource(R.drawable.grad_bottom)
    hero.addView(bottom, FrameLayout.LayoutParams(MATCH, dp(heightDp * 3 / 5), Gravity.BOTTOM))

    hero.addView(content, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply {
        setMargins(dp(PAD), 0, dp(PAD), dp(16))
    })
    return hero
}

fun Context.heroTitle(text: String): TextView {
    val tv = TextView(this)
    tv.text = text
    tv.textSize = 26f
    tv.typeface = Typeface.DEFAULT_BOLD
    tv.setTextColor(Color.WHITE)
    tv.maxLines = 2
    tv.ellipsize = TextUtils.TruncateAt.END
    tv.setShadowLayer(dpf(10f), 0f, dpf(2f), 0xCC000000.toInt())
    return tv
}

fun Context.kicker(text: String): TextView {
    val tv = bodyText(text.uppercase(), 12f, C.ACCENT)
    tv.typeface = Typeface.DEFAULT_BOLD
    tv.letterSpacing = 0.2f
    return tv
}

// ---------------------------------------------------------------- bottom sheet

data class SheetRow(
    val label: String,
    val sub: String = "",
    val danger: Boolean = false,
    val action: () -> Unit
)

fun Context.showSheet(title: String, rows: List<SheetRow>) {
    val d = Dialog(this)
    d.requestWindowFeature(Window.FEATURE_NO_TITLE)

    val wrap = FrameLayout(this)
    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.setBackgroundResource(R.drawable.sheet_bg)
    box.setPadding(dp(16), dp(16), dp(16), dp(24))

    if (title.isNotEmpty()) {
        val t = bodyText(title, 15f, C.MUTED)
        t.gravity = Gravity.CENTER
        t.setPadding(0, 0, 0, dp(10))
        box.addView(t, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    val rowsBox = LinearLayout(this)
    rowsBox.orientation = LinearLayout.VERTICAL
    val rowsScroll = ScrollView(this)
    rowsScroll.isVerticalScrollBarEnabled = false
    rowsScroll.addView(rowsBox)
    box.addView(rowsScroll, LinearLayout.LayoutParams(MATCH, WRAP))

    var first: View? = null
    for (r in rows) {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setBackgroundResource(R.drawable.focus_bg)
        col.setPadding(dp(18), dp(12), dp(18), dp(12))
        col.isFocusable = true
        col.isClickable = true
        val main = bodyText(r.label, 17f, if (r.danger) 0xFFFF6B6B.toInt() else Color.WHITE)
        main.typeface = Typeface.DEFAULT_BOLD
        col.addView(main)
        var subView: TextView? = null
        if (r.sub.isNotEmpty()) {
            subView = bodyText(r.sub, 13f, C.MUTED)
            col.addView(subView)
        }
        col.setOnFocusChangeListener { _, focused ->
            main.setTextColor(if (focused) Color.BLACK else if (r.danger) 0xFFFF6B6B.toInt() else Color.WHITE)
            subView?.setTextColor(if (focused) 0xFF444444.toInt() else C.MUTED)
        }
        col.setOnClickListener {
            d.dismiss()
            r.action()
        }
        rowsBox.addView(col, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        if (first == null) first = col
    }

    wrap.addView(box, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
    d.setContentView(wrap)
    d.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setGravity(Gravity.BOTTOM)
        setLayout(MATCH, WRAP)
        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(0.65f)
        attributes = attributes.also { it.windowAnimations = android.R.style.Animation_InputMethod }
    }
    d.setOnShowListener { first?.requestFocus() }
    d.show()
}
