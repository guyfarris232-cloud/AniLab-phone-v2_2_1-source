package com.xo.anilab.ui

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.TextViewCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.xo.anilab.R
import com.xo.anilab.data.Api
import com.xo.anilab.data.DownloadPrefs
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val labels = listOf("Home", "Explore", "For You", "My List", "Search", "Settings")
    private val tags = listOf("home", "explore", "foryou", "list", "search", "settings")
    private val icons = listOf(R.drawable.ic_home, R.drawable.ic_explore, R.drawable.ic_foryou, R.drawable.ic_list, R.drawable.ic_search, R.drawable.ic_settings)
    private val navButtons = ArrayList<TextView>()
    private var current = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)

        // ---- top: logo only (navigation lives at the bottom on a phone)
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(PAD), dp(10), dp(PAD), dp(6))

        val logo = TextView(this)
        logo.text = "ANILAB"
        logo.textSize = 18f
        logo.typeface = Typeface.DEFAULT_BOLD
        logo.letterSpacing = 0.18f
        logo.setTextColor(C.ACCENT)
        logo.gradientText(C.ACCENT, C.ACCENT2)
        bar.addView(logo, LinearLayout.LayoutParams(WRAP, WRAP))
        root.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))

        // ---- middle: the tab content
        val container = FrameLayout(this)
        container.id = R.id.container
        container.clipChildren = false
        root.addView(container, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // ---- bottom: navigation bar
        val divider = View(this)
        divider.setBackgroundColor(0x14FFFFFF)
        root.addView(divider, LinearLayout.LayoutParams(MATCH, dp(1)))

        val nav = LinearLayout(this)
        nav.orientation = LinearLayout.HORIZONTAL
        nav.setBackgroundColor(C.SURFACE)
        labels.forEachIndexed { i, label ->
            val b = navItem(label, icons[i]) { select(i) }
            navButtons.add(b)
            nav.addView(b, LinearLayout.LayoutParams(0, dp(58), 1f))
        }
        root.addView(nav, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root)

        current = savedInstanceState?.getInt("tab") ?: 0
        select(current)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (current != 0) {
                    select(0)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        checkMessages()
        if (savedInstanceState == null && DownloadPrefs(this).autoResume) DownloadService.resumeInterrupted(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", current)
    }

    private fun navItem(label: String, iconRes: Int, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.text = label
        tv.textSize = 11f
        tv.typeface = Typeface.DEFAULT_BOLD
        tv.gravity = Gravity.CENTER
        tv.compoundDrawablePadding = dp(2)
        tv.setPadding(0, dp(7), 0, dp(5))
        tv.setCompoundDrawablesWithIntrinsicBounds(0, iconRes, 0, 0)
        val tint = androidx.core.content.ContextCompat.getColorStateList(this, R.color.nav_item)
        tv.setTextColor(tint)
        TextViewCompat.setCompoundDrawableTintList(tv, tint)
        val ripple = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        tv.setBackgroundResource(ripple.resourceId)
        tv.isClickable = true
        tv.isFocusable = true
        tv.setOnClickListener { onClick() }
        return tv
    }

    private fun make(i: Int): Fragment = when (i) {
        0 -> HomeFragment()
        1 -> ExploreFragment()
        2 -> ForYouFragment()
        3 -> MyListFragment()
        4 -> SearchFragment()
        else -> SettingsFragment()
    }

    /** Tabs are created once and then only shown/hidden, so switching is instant and keeps scroll position. */
    private fun select(i: Int) {
        current = i
        val fm = supportFragmentManager
        val tx = fm.beginTransaction()
        for (j in tags.indices) {
            if (j != i) fm.findFragmentByTag(tags[j])?.let { tx.hide(it) }
        }
        val target = fm.findFragmentByTag(tags[i])
        if (target == null) tx.add(R.id.container, make(i), tags[i]) else tx.show(target)
        tx.commitNowAllowingStateLoss()
        navButtons.forEachIndexed { k, b -> b.isActivated = k == i }
    }

    /** Called from Home chips: jump to Explore with a category pre-selected. */
    fun openExplore(categoryId: Int) {
        select(1)
        (supportFragmentManager.findFragmentByTag("explore") as? ExploreFragment)?.selectCategory(categoryId)
    }

    private fun checkMessages() {
        lifecycleScope.launch {
            try {
                val msg = Api.config().firstOrNull { it.title.isNotEmpty() || it.message.isNotEmpty() } ?: return@launch
                val builder = AlertDialog.Builder(this@MainActivity)
                    .setTitle(msg.title)
                    .setMessage(msg.message)
                    .setCancelable(!msg.force)
                if (msg.url.isNotEmpty()) {
                    builder.setPositiveButton(if (msg.action.isNotEmpty()) msg.action else "Open") { _, _ ->
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(msg.url)))
                        } catch (_: Exception) {
                        }
                    }
                }
                if (!msg.force) builder.setNegativeButton("Close", null)
                builder.show()
            } catch (_: Exception) {
                // config is optional
            }
        }
    }
}
