package com.xo.anilab.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.xo.anilab.data.Api

class SearchFragment : Fragment() {

    private var query = ""
    private lateinit var grid: PosterGrid

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.clipChildren = false

        val input = EditText(ctx)
        input.hint = "Search anime…"
        input.setTextColor(Color.WHITE)
        input.setHintTextColor(C.MUTED)
        input.textSize = 18f
        input.isSingleLine = true
        input.imeOptions = EditorInfo.IME_ACTION_SEARCH
        input.setPadding(ctx.dp(20), ctx.dp(12), ctx.dp(20), ctx.dp(12))
        input.background = GradientDrawable().apply {
            setColor(C.SURFACE2)
            cornerRadius = ctx.dpf(12f)
        }
        input.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                query = v.text.toString().trim()
                if (query.isEmpty()) grid.message("Search for any anime title.") else grid.reset()
                true
            } else false
        }
        root.addView(input, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(ctx.dp(PAD), ctx.dp(10), ctx.dp(PAD), ctx.dp(6)) })

        grid = PosterGrid(
            ctx, viewLifecycleOwner.lifecycleScope,
            loader = { page -> if (query.isEmpty()) emptyList() else Api.search(query, page) }
        )
        grid.message("Search for any anime title.")
        root.addView(grid.view, LinearLayout.LayoutParams(MATCH, 0, 1f))
        return root
    }
}
