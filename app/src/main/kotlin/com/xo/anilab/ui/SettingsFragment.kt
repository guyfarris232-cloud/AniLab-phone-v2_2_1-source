package com.xo.anilab.ui

import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import android.content.Intent
import com.xo.anilab.data.DownloadPrefs
import com.xo.anilab.data.DownloadStore
import com.xo.anilab.data.JobStatus
import com.xo.anilab.data.PlayerPrefs

class SettingsFragment : Fragment() {

    private lateinit var list: LinearLayout

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.addView(ctx.sectionTitle("Settings"))
        list = LinearLayout(ctx)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(ctx.dp(PAD), 0, ctx.dp(PAD), ctx.dp(24))
        val scroll = ScrollView(ctx)
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        render()
        return root
    }

    private fun render() {
        val ctx = requireContext()
        val p = PlayerPrefs(ctx)
        list.removeAllViews()
        list.addView(header("Playback defaults"))
        list.addView(row("Default server", p.serverLabel()) { ctx.pickDefaultServer { render() } })
        list.addView(row("Default quality", p.qualityLabel()) { ctx.pickDefaultQuality { render() } })
        list.addView(note("Every title remembers the server (dub/sub #1 or #2) and quality you last used. These defaults only apply to titles you haven't watched yet, and to downloads."))
        list.addView(header("Downloads"))
        DownloadStore.init(ctx)
        val dprefs = DownloadPrefs(ctx)
        val unfinished = DownloadStore.all().count { it.status != JobStatus.DONE }
        list.addView(row("Downloads & cache", if (unfinished == 0) "Open" else "$unfinished unfinished") {
            startActivity(Intent(ctx, DownloadsActivity::class.java))
        })
        list.addView(row("Parallel connections", "${dprefs.connections}") { pickConnections(dprefs) })
        list.addView(row("Wi-Fi only", if (dprefs.wifiOnly) "On" else "Off") { dprefs.wifiOnly = !dprefs.wifiOnly; render() })
        list.addView(row("Auto-resume on app open", if (dprefs.autoResume) "On" else "Off") { dprefs.autoResume = !dprefs.autoResume; render() })
        list.addView(row("Save location", "Downloads/AniLab") {})
        list.addView(note("Built for slow or unreliable internet: every download uses several connections at once (and backs off by itself when the line struggles), and everything is kept in a cache as it arrives. If the app is closed or the connection dies, open Downloads & cache and tap Resume - only what is missing is fetched again. Downloads also wait for the network to come back on their own. Long-press an episode, or use ⬇ Download > Select episodes to type 1,3,6, 8-10."))
        list.addView(header("About"))
        val version = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "?" }
        list.addView(row("Version", version ?: "?") {})
    }

    override fun onResume() {
        super.onResume()
        if (::list.isInitialized) render()
    }

    private fun pickConnections(dprefs: DownloadPrefs) {
        val hints = mapOf(1 to "Gentlest", 4 to "Light", 8 to "Recommended", 16 to "Maximum - best on slow, lossy lines")
        val rows = listOf(1, 2, 4, 6, 8, 12, 16).map { n ->
            SheetRow((if (dprefs.connections == n) "✓  " else "") + "$n connections", hints[n] ?: "") {
                dprefs.connections = n
                render()
            }
        }
        requireContext().showSheet("Parallel connections", rows)
    }

    private fun header(t: String) = TextView(requireContext()).apply {
        text = t
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(C.ACCENT2)
        setPadding(0, requireContext().dp(18), 0, requireContext().dp(8))
    }

    private fun note(t: String) = TextView(requireContext()).apply {
        text = t
        textSize = 12f
        setTextColor(C.MUTED)
        setPadding(requireContext().dp(4), requireContext().dp(8), requireContext().dp(4), 0)
    }

    private fun row(label: String, value: String, onClick: () -> Unit): View {
        val ctx = requireContext()
        val r = LinearLayout(ctx)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = android.view.Gravity.CENTER_VERTICAL
        r.setPadding(ctx.dp(16), ctx.dp(14), ctx.dp(16), ctx.dp(14))
        r.setBackgroundColor(C.SURFACE)
        r.isClickable = true
        r.isFocusable = true
        r.setOnClickListener { onClick() }
        val l = TextView(ctx).apply { text = label; textSize = 15f; setTextColor(C.TEXT) }
        val v = TextView(ctx).apply { text = value; textSize = 14f; setTextColor(C.SOFT) }
        r.addView(l, LinearLayout.LayoutParams(0, WRAP, 1f))
        r.addView(v)
        r.layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = ctx.dp(6) }
        return r
    }
}
