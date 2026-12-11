package com.xo.anilab.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.xo.anilab.data.Api
import com.xo.anilab.data.Category
import com.xo.anilab.data.MyListStore
import com.xo.anilab.data.Post
import kotlinx.coroutines.launch

class ExploreFragment : Fragment() {

    private var catId = 0
    private lateinit var chipRow: LinearLayout
    private lateinit var grid: PosterGrid
    private val chips = HashMap<Int, TextView>()
    private var catsLoaded = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.clipChildren = false

        chipRow = LinearLayout(ctx)
        chipRow.orientation = LinearLayout.HORIZONTAL
        chipRow.setPadding(ctx.dp(PAD), ctx.dp(10), ctx.dp(PAD), ctx.dp(6))
        val sc = HorizontalScrollView(ctx)
        sc.isHorizontalScrollBarEnabled = false
        sc.addView(chipRow)
        root.addView(sc, LinearLayout.LayoutParams(MATCH, WRAP))

        grid = PosterGrid(
            ctx, viewLifecycleOwner.lifecycleScope,
            loader = { page -> if (catId == 0) Api.latest(page) else Api.category(catId, page) },
            cachedFirst = { if (catId == 0) Api.latestCached(1) else Api.categoryCached(catId, 1) },
            onLong = { sheet(it) }
        )
        root.addView(grid.view, LinearLayout.LayoutParams(MATCH, 0, 1f))
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        addChip(0, "Latest")
        updateChips()
        grid.reset()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                Api.categoriesCached()?.let { fillChips(it) }
            } catch (_: Exception) {
            }
            try {
                fillChips(Api.categories())
            } catch (_: Exception) {
            }
        }
    }

    private fun addChip(id: Int, name: String) {
        val ctx = requireContext()
        val c = ctx.chip(name, id == catId) { selectCategory(id) }
        chips[id] = c
        chipRow.addView(c, LinearLayout.LayoutParams(WRAP, ctx.dp(38)).apply { rightMargin = ctx.dp(8) })
    }

    private fun fillChips(cats: List<Category>) {
        if (catsLoaded && chips.size == cats.size + 1) return
        // keep "Latest", rebuild the rest
        val latest = chips[0]
        chipRow.removeAllViews()
        chips.clear()
        if (latest != null) {
            chips[0] = latest
            chipRow.addView(latest, LinearLayout.LayoutParams(WRAP, requireContext().dp(38)).apply { rightMargin = requireContext().dp(8) })
        }
        cats.forEach { addChip(it.id, it.name) }
        catsLoaded = true
        updateChips()
    }

    private fun updateChips() {
        chips.forEach { (id, tv) -> tv.setChipSelected(id == catId) }
    }

    fun selectCategory(id: Int) {
        if (!isAdded || view == null) {
            catId = id
            return
        }
        if (id == catId && chips.isNotEmpty()) return
        catId = id
        updateChips()
        grid.reset()
    }

    private fun sheet(p: Post) {
        val ctx = requireContext()
        val store = MyListStore(ctx)
        ctx.showSheet(
            "Options", listOf(
                SheetRow("Open details") { ctx.openPost(p.id) },
                SheetRow(if (store.contains(p.id)) "Remove from My List" else "Add to My List") { store.toggle(p.id, p.poster) }
            )
        )
    }
}
