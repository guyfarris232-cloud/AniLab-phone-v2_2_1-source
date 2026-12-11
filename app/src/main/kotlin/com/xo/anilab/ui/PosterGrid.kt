package com.xo.anilab.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.xo.anilab.data.Post
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Infinite poster grid. Page 1 paints from cache first (if [cachedFirst] gives something),
 * then swaps in fresh data only when it actually differs.
 */
class PosterGrid(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val loader: suspend (Int) -> List<Post>,
    private val cachedFirst: (suspend () -> List<Post>?)? = null,
    onLong: ((Post) -> Unit)? = null,
    private val emptyText: String = "No results."
) {
    val view = FrameLayout(ctx)
    private val status: TextView = ctx.bodyText("", 16f)
    private val rv = RecyclerView(ctx)
    /** Columns: at least 3 on a phone, more on wide screens. */
    private val span: Int = run {
        val dm = ctx.resources.displayMetrics
        maxOf(3, ((dm.widthPixels / dm.density - 20f) / 120f).toInt())
    }

    /** Posters keep a 2:3 shape whatever the column width turns out to be. */
    private val cellHeightDp: Int = run {
        val dm = ctx.resources.displayMetrics
        val colW = (dm.widthPixels / dm.density - 20f) / span - 12f
        (colW * 1.5f).toInt()
    }
    private val adapter = PosterAdapter(0, cellHeightDp, false, { ctx.openPost(it.id) }, onLong)
    private var page = 1
    private var loading = false
    private var finished = false
    private var gen = 0

    init {
        val lm = GridLayoutManager(ctx, span)
        rv.layoutManager = lm
        rv.adapter = adapter
        rv.setHasFixedSize(true)
        rv.setPadding(ctx.dp(PAD - 6), ctx.dp(8), ctx.dp(PAD - 6), ctx.dp(24))
        rv.clipToPadding = false
        rv.clipChildren = false
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (lm.findLastVisibleItemPosition() >= adapter.itemCount - span * 2) loadMore()
            }
        })
        view.clipChildren = false
        view.addView(rv, FrameLayout.LayoutParams(MATCH, MATCH))
        status.gravity = Gravity.CENTER
        status.show(false)
        view.addView(status, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
    }

    fun message(text: String) {
        gen++
        loading = false
        finished = true
        adapter.set(emptyList())
        status.text = text
        status.show(true)
    }

    fun reset() {
        gen++
        page = 1
        finished = false
        loading = false
        status.show(false)
        adapter.setPlaceholders(span * 2)
        loadMore()
    }

    private fun loadMore() {
        if (loading || finished) return
        loading = true
        val g = gen
        val p = page
        scope.launch {
            try {
                if (p == 1 && cachedFirst != null) {
                    val c = try {
                        cachedFirst.invoke()
                    } catch (_: Exception) {
                        null
                    }
                    if (g == gen && !c.isNullOrEmpty()) adapter.set(c)
                }
                val r = loader(p)
                if (g != gen) return@launch
                if (r.isEmpty()) {
                    finished = true
                    if (p == 1) {
                        adapter.set(emptyList())
                        status.text = emptyText
                        status.show(true)
                    }
                } else if (p == 1) {
                    if (r != adapter.snapshot()) adapter.set(r)
                    page = 2
                } else {
                    adapter.append(r)
                    page = p + 1
                }
            } catch (e: Exception) {
                if (g == gen && adapter.snapshot().none { it.id >= 0 }) {
                    adapter.set(emptyList())
                    status.text = "Could not load. Check your connection."
                    status.show(true)
                }
            } finally {
                if (g == gen) loading = false
            }
        }
    }
}
