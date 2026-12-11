package com.xo.anilab.ui

import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.xo.anilab.data.Api
import com.xo.anilab.data.Category
import com.xo.anilab.data.Featured
import com.xo.anilab.data.HistoryStore
import com.xo.anilab.data.HomeData
import com.xo.anilab.data.MyListStore
import com.xo.anilab.data.Post
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {

    private lateinit var heroBox: LinearLayout
    private lateinit var chipsBox: LinearLayout
    private lateinit var localBox: LinearLayout
    private lateinit var rowsBox: LinearLayout
    private var shown: HomeData? = null
    private var shownCats: List<Category>? = null
    private var localSig = ""
    private var watchBtn: View? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val scroll = ScrollView(ctx)
        scroll.isFillViewport = true
        scroll.clipChildren = false
        scroll.isVerticalScrollBarEnabled = false

        val content = LinearLayout(ctx)
        content.orientation = LinearLayout.VERTICAL
        content.clipChildren = false
        content.setPadding(0, 0, 0, ctx.dp(32))

        heroBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        chipsBox = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dp(PAD), ctx.dp(10), ctx.dp(PAD), ctx.dp(4)) }
        localBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        rowsBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }

        // skeleton until data arrives
        heroBox.addView(ctx.skeletonBlock(400))
        rowsBox.addView(ctx.sectionTitle(" "))
        rowsBox.addView(ctx.skeletonRow())
        rowsBox.addView(ctx.sectionTitle(" "))
        rowsBox.addView(ctx.skeletonRow())

        val chipScroll = HorizontalScrollView(ctx)
        chipScroll.isHorizontalScrollBarEnabled = false
        chipScroll.clipChildren = false
        chipScroll.addView(chipsBox)

        content.addView(heroBox)
        content.addView(chipScroll)
        content.addView(localBox)
        content.addView(rowsBox)
        scroll.addView(content)
        return scroll
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                Api.homeCached()?.let { render(it) }
            } catch (_: Exception) {
            }
            try {
                val fresh = Api.home()
                if (fresh != shown) render(fresh)
            } catch (e: Exception) {
                if (shown == null) showRetry()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                Api.categoriesCached()?.let { renderChips(it) }
            } catch (_: Exception) {
            }
            try {
                val fresh = Api.categories()
                if (fresh != shownCats) renderChips(fresh)
            } catch (_: Exception) {
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden) refreshLocal()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) refreshLocal()
    }

    private fun showRetry() {
        val ctx = requireContext()
        heroBox.removeAllViews()
        rowsBox.removeAllViews()
        val msg = ctx.bodyText("Could not load. Check your connection.", 16f)
        msg.gravity = android.view.Gravity.CENTER
        msg.setPadding(0, ctx.dp(60), 0, ctx.dp(16))
        rowsBox.addView(msg)
        val btn = ctx.focusButton("Retry", primary = true) {
            rowsBox.removeAllViews()
            rowsBox.addView(ctx.skeletonRow())
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    render(Api.home())
                } catch (_: Exception) {
                    showRetry()
                }
            }
        }
        rowsBox.addView(btn, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL })
        btn.requestFocus()
    }

    // ------------------------------------------------------------ rendering

    private fun render(home: HomeData) {
        val ctx = requireContext()
        val first = shown == null
        shown = home

        heroBox.removeAllViews()
        home.featured?.let { heroBox.addView(buildHero(it)) }

        rowsBox.removeAllViews()
        val top = home.sections.firstOrNull {
            it.posts.size >= 5 && Regex("top|trend|popular", RegexOption.IGNORE_CASE).containsMatchIn(it.name)
        } ?: home.sections.firstOrNull { it.posts.size >= 5 }
        if (top != null) {
            rowsBox.addView(ctx.sectionTitle("Top 10 Today"))
            rowsBox.addView(ctx.posterRow(top.posts.take(10), ranked = true, onLong = { cardSheet(it, false) }) { ctx.openPost(it.id) })
        }
        for (s in home.sections) {
            if (s.posts.isEmpty()) continue
            if (s === top && s.posts.size <= 12) continue
            rowsBox.addView(ctx.sectionTitle(s.name))
            rowsBox.addView(ctx.posterRow(s.posts, onLong = { cardSheet(it, false) }) { ctx.openPost(it.id) })
        }
        if (rowsBox.childCount == 0 && home.featured == null) showRetry()
        if (first || activity?.currentFocus == null) watchBtn?.requestFocus()
    }

    private fun buildHero(f: Featured): View {
        val ctx = requireContext()
        val col = LinearLayout(ctx)
        col.orientation = LinearLayout.VERTICAL

        col.addView(ctx.kicker("Featured"))
        col.addView(ctx.heroTitle(f.title).also { it.setPadding(0, ctx.dp(4), 0, ctx.dp(6)) })
        val meta = listOf(f.type, f.premiered, f.runtime, f.age, f.status).filter { it.isNotEmpty() }.joinToString("   •   ")
        if (meta.isNotEmpty()) col.addView(ctx.bodyText(meta, 14f, C.SOFT))
        if (f.genres.isNotEmpty()) col.addView(ctx.bodyText(f.genres, 14f, C.MUTED).also { it.setPadding(0, ctx.dp(4), 0, 0) })

        val store = MyListStore(ctx)
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        val watch = ctx.focusButton("Watch", primary = true) { ctx.openPost(f.id) }
        watchBtn = watch
        fun label() = if (store.contains(f.id)) "✓  My List" else "+  My List"
        val list = ctx.focusButton(label()) {}
        list.setOnClickListener {
            store.toggle(f.id, f.poster)
            list.text = label()
            localSig = ""
            refreshLocal()
        }
        row.addView(watch, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = ctx.dp(12) })
        row.addView(list)
        col.addView(row, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ctx.dp(18) })

        return ctx.heroBanner(400, f.poster, col)
    }

    private fun renderChips(cats: List<Category>) {
        val ctx = requireContext()
        shownCats = cats
        chipsBox.removeAllViews()
        for (c in cats.take(18)) {
            val chip = ctx.chip(c.name) { (activity as? MainActivity)?.openExplore(c.id) }
            chipsBox.addView(chip, LinearLayout.LayoutParams(WRAP, ctx.dp(38)).apply { rightMargin = ctx.dp(8) })
        }
    }

    /** Continue Watching + My List rows come from local storage, so they appear instantly and refresh on return. */
    private fun refreshLocal() {
        if (!isAdded || view == null) return
        val ctx = requireContext()
        val history = HistoryStore(ctx).all()
        val list = MyListStore(ctx).posts().filter { it.poster.isNotEmpty() }
        val sig = history.joinToString(",") { it.id.toString() } + "|" + list.joinToString(",") { it.id.toString() }
        if (sig == localSig) return
        localSig = sig

        localBox.removeAllViews()
        if (history.isNotEmpty()) {
            localBox.addView(ctx.sectionTitle("Continue Watching"))
            localBox.addView(
                ctx.posterRow(history.map { Post(it.id, it.poster, "") }, onLong = { cardSheet(it, true) }) { post ->
                    val w = history.firstOrNull { it.id == post.id }
                    ctx.startActivity(
                        android.content.Intent(ctx, PlayerActivity::class.java)
                            .putExtra(PlayerActivity.EXTRA_SERIES_ID, post.id.toString())
                            .putExtra(PlayerActivity.EXTRA_TITLE, w?.title.orEmpty())
                            .putExtra(PlayerActivity.EXTRA_POSTER, post.poster)
                            .putExtra(PlayerActivity.EXTRA_RESUME, true)
                    )
                }
            )
        }
        if (list.isNotEmpty()) {
            localBox.addView(ctx.sectionTitle("My List"))
            localBox.addView(ctx.posterRow(list.take(20), onLong = { cardSheet(it, false) }) { ctx.openPost(it.id) })
        }
    }

    private fun cardSheet(p: Post, fromHistory: Boolean) {
        val ctx = requireContext()
        val store = MyListStore(ctx)
        val rows = mutableListOf(
            SheetRow("Open details") { ctx.openPost(p.id) },
            SheetRow(if (store.contains(p.id)) "Remove from My List" else "Add to My List") {
                store.toggle(p.id, p.poster)
                localSig = ""
                refreshLocal()
            }
        )
        if (fromHistory) {
            rows.add(SheetRow("Remove from Continue Watching", danger = true) {
                HistoryStore(ctx).remove(p.id)
                localSig = ""
                refreshLocal()
            })
        }
        ctx.showSheet("Options", rows)
    }
}
