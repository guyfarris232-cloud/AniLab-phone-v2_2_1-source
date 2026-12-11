package com.xo.anilab.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.xo.anilab.data.DownloadStore
import com.xo.anilab.data.EpState
import com.xo.anilab.data.JobRec
import com.xo.anilab.data.JobStatus
import java.util.concurrent.atomic.AtomicBoolean

/** Settings > Downloads: every download with its progress, plus Pause / Resume / Cancel and cache usage. */
class DownloadsActivity : AppCompatActivity() {

    private class Card(val job: JobRec, val status: TextView, val bar: ProgressBar, val detail: TextView)

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var list: LinearLayout
    private lateinit var summary: TextView
    private val cards = ArrayList<Card>()
    private var sig = "?"
    private var tickCount = 0
    private val busy = AtomicBoolean(false)
    @Volatile private var sizes: Map<String, Long> = emptyMap()
    @Volatile private var totalCache = 0L

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DownloadStore.init(this)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(C.BG)

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(8), dp(10), dp(PAD), dp(6))
        val back = TextView(this).apply {
            text = "‹"
            textSize = 30f
            setTextColor(C.TEXT)
            setPadding(dp(12), 0, dp(14), dp(4))
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
        }
        bar.addView(back)
        bar.addView(TextView(this).apply {
            text = "Downloads"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(C.TEXT)
        })
        root.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))

        summary = bodyText("", 13f, C.MUTED)
        summary.setPadding(dp(PAD), 0, dp(PAD), dp(6))
        root.addView(summary)

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.setPadding(dp(PAD), 0, dp(PAD), dp(8))
        actions.addView(small(focusButton("Clear finished") { clearFinished() }), weight())
        actions.addView(small(focusButton("Clear all cache") { confirmClearCache() }), weight())
        root.addView(actions, LinearLayout.LayoutParams(MATCH, WRAP))

        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(PAD), dp(4), dp(PAD), dp(24))
        val scroll = ScrollView(this)
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        sig = "?"
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    private fun weight() = LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(8) }

    private fun small(t: TextView): TextView {
        t.textSize = 13f
        t.setPadding(dp(10), dp(8), dp(10), dp(8))
        return t
    }

    // ------------------------------------------------------------ refresh

    private fun refresh() {
        val jobs = DownloadStore.all().sortedByDescending { it.createdAt }
        val newSig = jobs.joinToString("|") { j -> j.id + j.status + j.eps.joinToString("") { it.state.take(1) } }
        if (newSig != sig) {
            sig = newSig
            rebuild(jobs)
        }
        cards.forEach { update(it) }

        val unfinished = jobs.count { it.status != JobStatus.DONE }
        summary.text = "$unfinished unfinished  •  cache ${formatBytes(totalCache)}  •  parts you already downloaded are kept, so a dead connection or a closed app never costs you progress"

        if (tickCount++ % 3 == 0 && busy.compareAndSet(false, true)) {
            Thread {
                try {
                    val snapshot = DownloadStore.all()
                    val m = HashMap<String, Long>()
                    snapshot.forEach { m[it.id] = DownloadStore.cacheBytes(it) }
                    sizes = m
                    totalCache = DownloadStore.totalCacheBytes()
                } finally {
                    busy.set(false)
                }
            }.start()
        }
    }

    private fun rebuild(jobs: List<JobRec>) {
        list.removeAllViews()
        cards.clear()
        if (jobs.isEmpty()) {
            val t = bodyText("Nothing here yet. Open an episode list in the player and tap ⬇ Download.", 14f, C.MUTED)
            t.setPadding(dp(4), dp(16), dp(4), 0)
            list.addView(t)
            return
        }
        for (j in jobs) list.addView(buildCard(j))
    }

    private fun buildCard(j: JobRec): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundColor(C.SURFACE)
        box.setPadding(dp(14), dp(12), dp(14), dp(12))
        box.layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) }

        val title = TextView(this).apply {
            text = j.title + if (j.zip) "  (ZIP)" else ""
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(C.TEXT)
        }
        box.addView(title)

        val status = bodyText("", 13f, C.SOFT)
        status.setPadding(0, dp(4), 0, dp(6))
        box.addView(status)

        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 1000
        bar.progressTintList = ColorStateList.valueOf(C.ACCENT)
        bar.progressBackgroundTintList = ColorStateList.valueOf(C.SURFACE2)
        box.addView(bar, LinearLayout.LayoutParams(MATCH, dp(6)))

        val detail = bodyText("", 12f, C.MUTED)
        detail.setPadding(0, dp(6), 0, dp(8))
        box.addView(detail)

        val buttons = LinearLayout(this)
        buttons.orientation = LinearLayout.HORIZONTAL
        fun add(label: String, primary: Boolean = false, action: () -> Unit) {
            buttons.addView(small(focusButton(label, primary) { action() }),
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
        }
        when (j.status) {
            JobStatus.RUNNING, JobStatus.QUEUED -> {
                add("Pause") { DownloadService.pause(this, j.id) }
                add("Cancel") { confirmCancel(j) }
            }
            JobStatus.PAUSED, JobStatus.FAILED -> {
                add("Resume", true) { DownloadService.resume(this, j.id); toastStarted() }
                if (j.zip && j.count(EpState.READY) > 0 && j.count(EpState.READY) < j.eps.size) {
                    add("ZIP what's done") { DownloadService.resume(this, j.id, zipPartial = true); toastStarted() }
                }
                add("Cancel") { confirmCancel(j) }
            }
            else -> add("Remove") { DownloadStore.remove(j.id) }
        }
        box.addView(buttons)
        cards.add(Card(j, status, bar, detail))
        return box
    }

    private fun toastStarted() = Toast.makeText(this, "Resuming...", Toast.LENGTH_SHORT).show()

    private fun update(c: Card) {
        val j = c.job
        val lv = DownloadService.live[j.id]
        val speed = if (lv != null && lv.speed > 0) "  •  ${formatBytes(lv.speed)}/s" else ""
        c.status.text = when (j.status) {
            JobStatus.RUNNING -> if (lv != null) (lv.waiting ?: lv.text.ifBlank { "Starting..." }) + (if (lv.waiting == null) speed else "") else "Starting..."
            JobStatus.QUEUED -> "Queued"
            JobStatus.PAUSED -> j.note ?: "Paused"
            JobStatus.FAILED -> j.note ?: "Failed"
            else -> j.note ?: "Saved to Downloads/AniLab"
        }
        val frac = when {
            j.status == JobStatus.DONE -> 1f
            lv != null -> lv.frac
            else -> j.finishedCount.toFloat() / j.eps.size.coerceAtLeast(1)
        }
        c.bar.progress = (frac * 1000).toInt()

        val bytes = sizes[j.id] ?: 0L
        val failed = j.eps.withIndex().filter { it.value.state == EpState.FAILED }.joinToString(", ") { it.value.label(it.index) }
        c.detail.text = buildString {
            append("${j.eps.size} episode${if (j.eps.size == 1) "" else "s"}")
            if (j.count(EpState.DONE) > 0) append("  •  ${j.count(EpState.DONE)} saved")
            if (j.count(EpState.READY) > 0) append("  •  ${j.count(EpState.READY)} ready for ZIP")
            if (failed.isNotEmpty()) append("  •  failed: $failed")
            if (bytes > 0 && j.status != JobStatus.DONE) append("  •  ${formatBytes(bytes)} cached")
        }
    }

    // ------------------------------------------------------------ actions

    private fun confirmCancel(j: JobRec) {
        AlertDialog.Builder(this)
            .setTitle("Cancel this download?")
            .setMessage("The parts already downloaded will be deleted.")
            .setPositiveButton("Cancel download") { _, _ -> DownloadService.cancel(this, j.id) }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun clearFinished() {
        DownloadStore.all().filter { it.status == JobStatus.DONE }.forEach { DownloadStore.remove(it.id) }
    }

    private fun confirmClearCache() {
        if (DownloadService.runningId != null) {
            Toast.makeText(this, "Pause the running download first", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Clear all cached parts?")
            .setMessage("Unfinished downloads will start over from the beginning. Finished files in Downloads/AniLab are not touched.")
            .setPositiveButton("Clear") { _, _ ->
                DownloadStore.clearAllCache()
                DownloadStore.all().forEach { j ->
                    j.eps.filter { it.state == EpState.READY }.forEach { it.state = EpState.PENDING }
                }
                DownloadStore.save()
                totalCache = 0
                sizes = emptyMap()
                sig = "?"
            }
            .setNegativeButton("Keep", null)
            .show()
    }
}
