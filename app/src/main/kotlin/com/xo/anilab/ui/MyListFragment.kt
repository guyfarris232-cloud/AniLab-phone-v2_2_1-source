package com.xo.anilab.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.xo.anilab.data.Api
import com.xo.anilab.data.MyListStore
import com.xo.anilab.data.Post

class MyListFragment : Fragment() {

    private lateinit var grid: PosterGrid
    private var sig: String? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.clipChildren = false
        root.addView(ctx.sectionTitle("My List"))

        grid = PosterGrid(
            ctx, viewLifecycleOwner.lifecycleScope,
            loader = { page -> if (page > 1) emptyList() else loadAll() },
            onLong = { sheet(it) },
            emptyText = "Your list is empty.\nPress and hold any title to add it."
        )
        root.addView(grid.view, LinearLayout.LayoutParams(MATCH, 0, 1f))
        return root
    }

    /** Posters are remembered locally; only titles saved by an older version need a network lookup. */
    private suspend fun loadAll(): List<Post> {
        val store = MyListStore(requireContext())
        val missing = store.missing()
        if (missing.isNotEmpty()) {
            try {
                var p = 1
                while (p <= 10) {
                    val r = Api.myList(missing, p)
                    if (r.isEmpty()) break
                    r.forEach { store.remember(it.id, it.poster) }
                    p++
                }
            } catch (_: Exception) {
            }
        }
        return store.posts().filter { it.poster.isNotEmpty() }
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden) refresh()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) refresh()
    }

    private fun refresh() {
        if (!isAdded || view == null) return
        val s = MyListStore(requireContext()).ids().joinToString(",")
        if (s == sig) return
        sig = s
        grid.reset()
    }

    private fun sheet(p: Post) {
        val ctx = requireContext()
        ctx.showSheet(
            "Options", listOf(
                SheetRow("Open details") { ctx.openPost(p.id) },
                SheetRow("Remove from My List", danger = true) {
                    MyListStore(ctx).toggle(p.id)
                    sig = null
                    refresh()
                }
            )
        )
    }
}
