package com.xo.anilab.ui

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.xo.anilab.data.Api
import com.xo.anilab.data.Category
import com.xo.anilab.data.HistoryStore
import com.xo.anilab.data.MyListStore
import com.xo.anilab.data.Post
import kotlinx.coroutines.launch

/** Recommendations built from what the user pressed Play on: "because you watched X" + their favourite genres. */
class ForYouFragment : Fragment() {

    private lateinit var content: LinearLayout
    private var sig: String? = null
    private var cats: List<Category> = emptyList()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val scroll = ScrollView(ctx)
        scroll.isFillViewport = true
        scroll.clipChildren = false
        scroll.isVerticalScrollBarEnabled = false
        content = LinearLayout(ctx)
        content.orientation = LinearLayout.VERTICAL
        content.clipChildren = false
        content.setPadding(0, ctx.dp(8), 0, ctx.dp(32))
        scroll.addView(content)
        return scroll
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden) refresh()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) refresh()
    }

    private fun surprise(): View {
        val ctx = requireContext()
        return ctx.focusButton("Surprise me") {
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val pick = Api.latest((1..4).random()).randomOrNull() ?: return@launch
                    ctx.openPost(pick.id)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun refresh() {
        if (!isAdded || view == null) return
        val ctx = requireContext()
        val history = HistoryStore(ctx).all()
        val s = history.joinToString(",") { it.id.toString() }
        if (s == sig) return
        sig = s

        content.removeAllViews()
        val head = ctx.bodyText("For You", 26f, C.TEXT)
        head.typeface = Typeface.DEFAULT_BOLD
        head.setPadding(ctx.dp(PAD), ctx.dp(8), ctx.dp(PAD), ctx.dp(4))
        content.addView(head)

        if (history.isEmpty()) {
            val msg = ctx.bodyText("Watch something and we'll build recommendations from it.", 16f)
            msg.setPadding(ctx.dp(PAD), ctx.dp(12), ctx.dp(PAD), ctx.dp(18))
            content.addView(msg)
            content.addView(surprise(), LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = ctx.dp(PAD) })
            return
        }

        val bar = LinearLayout(ctx)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setPadding(ctx.dp(PAD), ctx.dp(8), ctx.dp(PAD), ctx.dp(4))
        bar.addView(surprise())
        content.addView(bar)

        val skip = (history.map { it.id } + MyListStore(ctx).ids()).toSet()

        val last = history.first()
        addRow("Because you watched ${last.title}", skip) {
            val d = Api.post(last.id)
            d.similar + d.related
        }

        val counts = HashMap<String, Int>()
        history.forEach { h ->
            h.genres.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        val top = counts.entries.sortedByDescending { it.value }.take(2).map { it.key }
        for (g in top) {
            addRow("More $g", skip) {
                if (cats.isEmpty()) cats = Api.categories()
                val cat = cats.firstOrNull { it.name.equals(g, ignoreCase = true) }
                if (cat == null) emptyList() else Api.category(cat.id, 1)
            }
        }
    }

    private fun addRow(title: String, skip: Set<Int>, loader: suspend () -> List<Post>) {
        val ctx = requireContext()
        val titleView = ctx.sectionTitle(title)
        val holder = FrameLayout(ctx)
        holder.clipChildren = false
        holder.addView(ctx.skeletonRow())
        content.addView(titleView)
        content.addView(holder)
        viewLifecycleOwner.lifecycleScope.launch {
            val posts = try {
                loader().filter { it.id !in skip && it.poster.isNotEmpty() }.distinctBy { it.id }
            } catch (_: Exception) {
                emptyList()
            }
            holder.removeAllViews()
            if (posts.isEmpty()) {
                titleView.show(false)
                holder.show(false)
            } else {
                holder.addView(ctx.posterRow(posts) { ctx.openPost(it.id) })
            }
        }
    }
}
