package com.xo.anilab.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.xo.anilab.data.Api
import com.xo.anilab.data.HistoryStore
import com.xo.anilab.data.MyListStore
import com.xo.anilab.data.Post
import com.xo.anilab.data.PostDetail
import com.xo.anilab.data.Watched
import kotlinx.coroutines.launch
import com.xo.anilab.ui.DebugLog

class PostActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ID = "POST_ID"
    }

    private lateinit var content: LinearLayout
    private lateinit var store: MyListStore
    private var shown: PostDetail? = null
    private var playBtn: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = MyListStore(this)

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.clipChildren = false
        scroll.isVerticalScrollBarEnabled = false
        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.clipChildren = false
        content.setPadding(0, 0, 0, dp(32))
        content.addView(skeletonBlock(440))
        content.addView(sectionTitle(" "))
        content.addView(skeletonRow())
        scroll.addView(content)

        // phone: round back button floating over the poster
        val frame = FrameLayout(this)
        frame.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        val back = TextView(this).apply {
            text = "←"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x99000000.toInt())
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
        }
        frame.addView(back, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.START).apply {
            setMargins(dp(12), dp(12), 0, 0)
        })
        setContentView(frame)

        val id = intent.getIntExtra(EXTRA_ID, -1)
        if (id < 0) {
            finish()
            return
        }
        lifecycleScope.launch {
            try {
                Api.postCached(id)?.let { render(it) }
            } catch (_: Exception) {
            }
            try {
                val fresh = Api.post(id)
                if (fresh != shown) render(fresh)
            } catch (e: Exception) {
                if (shown == null) showError(id)
            }
        }
    }

    private fun showError(id: Int) {
        content.removeAllViews()
        val msg = bodyText("Could not load this title.", 16f)
        msg.setPadding(dp(PAD), dp(80), dp(PAD), dp(16))
        content.addView(msg)
        val retry = focusButton("Retry", primary = true) {
            content.removeAllViews()
            content.addView(skeletonBlock(440))
            lifecycleScope.launch {
                try {
                    render(Api.post(id))
                } catch (_: Exception) {
                    showError(id)
                }
            }
        }
        content.addView(retry, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(PAD) })
        retry.requestFocus()
    }

    private fun render(p: PostDetail) {
        val first = shown == null
        shown = p
        content.removeAllViews()

        // ---- hero
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.addView(kicker(p.type.ifEmpty { "Anime" }))
        col.addView(heroTitle(p.title).also { it.setPadding(0, dp(4), 0, dp(6)) })

        val metaRow = LinearLayout(this)
        metaRow.orientation = LinearLayout.HORIZONTAL
        metaRow.gravity = android.view.Gravity.CENTER_VERTICAL
        p.score?.let {
            val s = bodyText("★ $it", 15f, C.ACCENT2)
            s.typeface = Typeface.DEFAULT_BOLD
            s.setPadding(0, 0, dp(12), 0)
            metaRow.addView(s)
        }
        val meta = listOf(p.premiered, p.runtime, p.age, p.status).filter { it.isNotEmpty() }.joinToString("   •   ")
        if (meta.isNotEmpty()) metaRow.addView(bodyText(meta, 14f, C.SOFT))
        col.addView(metaRow)
        if (p.genres.isNotEmpty()) col.addView(bodyText(p.genres, 14f, C.MUTED).also { it.setPadding(0, dp(4), 0, 0) })

        val btns = LinearLayout(this)
        btns.orientation = LinearLayout.HORIZONTAL
        val play = focusButton("Play", primary = true) { play(p) }
        play.setOnLongClickListener { DebugLog.show(this); true }
        playBtn = play
        fun label() = if (store.contains(p.id)) "✓  My List" else "+  My List"
        val list = focusButton(label()) {}
        list.setOnClickListener {
            store.toggle(p.id, p.poster)
            list.text = label()
        }
        btns.addView(play, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(12) })
        btns.addView(list)
        col.addView(btns, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(18) })

        content.addView(heroBanner(440, p.poster, col))

        // ---- expandable description
        if (p.overview.isNotEmpty()) {
            val ov = bodyText(p.overview, 15f, C.SOFT)
            ov.maxLines = 3
            ov.ellipsize = TextUtils.TruncateAt.END
            ov.setLineSpacing(0f, 1.15f)
            ov.setPadding(dp(PAD), dp(6), dp(PAD), 0)
            content.addView(ov)
            if (p.overview.length > 180) {
                val more = bodyText("Show more", 14f, C.MUTED)
                more.typeface = Typeface.DEFAULT_BOLD
                more.setPadding(dp(PAD), dp(6), dp(PAD), dp(6))
                more.isFocusable = true
                more.isClickable = true
                more.setBackgroundResource(com.xo.anilab.R.drawable.focus_bg)
                more.setOnFocusChangeListener { v, f -> (v as TextView).setTextColor(if (f) android.graphics.Color.BLACK else C.MUTED) }
                more.setOnClickListener {
                    val expanded = ov.maxLines != 3
                    ov.maxLines = if (expanded) 3 else Int.MAX_VALUE
                    more.text = if (expanded) "Show more" else "Show less"
                }
                content.addView(more, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) })
            }
        }

        // ---- rows
        if (p.seasons.size > 1) addRow("Seasons", p.seasons.map { Post(it.id, it.poster, "") })
        if (p.related.isNotEmpty()) addRow("Related", p.related)
        if (p.similar.isNotEmpty()) addRow("More like this", p.similar)

        if (first || currentFocus == null) play.requestFocus()
    }

    private fun addRow(title: String, posts: List<Post>) {
        content.addView(sectionTitle(title))
        content.addView(posterRow(posts) { openPost(it.id) })
    }

    private fun play(p: PostDetail) {
        HistoryStore(this).record(Watched(p.id, p.poster, p.title, p.genres, System.currentTimeMillis()))

        // Integrated playback: use KYOTO API internally (no redirect to external player app).
        DebugLog.d("Post", "play id=${p.id} title=${p.title}")
        val intent = Intent(this, PlayerActivity::class.java)
        intent.putExtra(PlayerActivity.EXTRA_SERIES_ID, p.id.toString())
        intent.putExtra(PlayerActivity.EXTRA_TITLE, p.title)
        intent.putExtra(PlayerActivity.EXTRA_POSTER, p.poster)
        startActivity(intent)
    }
}
