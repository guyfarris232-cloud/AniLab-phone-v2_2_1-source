package com.xo.anilab.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.xo.anilab.data.StreamPick
import com.xo.anilab.data.kyoto.TrackItem
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.C as MediaC
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.xo.anilab.data.kyoto.KyotoEpisode
import com.xo.anilab.data.kyoto.KyotoRepository
import com.xo.anilab.data.PlayerPrefs
import com.xo.anilab.data.ResumeStore
import com.xo.anilab.data.kyoto.KyotoServer
import com.xo.anilab.data.kyoto.StreamSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.xo.anilab.ui.DebugLog

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SERIES_ID = "SERIES_ID"
        const val EXTRA_TITLE = "POST_TITLE"
        const val EXTRA_POSTER = "POST_POSTER"
        const val EXTRA_RESUME = "RESUME"
    }

    private val repo = KyotoRepository()
    private var player: ExoPlayer? = null

    private lateinit var titleView: TextView
    private lateinit var statusView: TextView
    private lateinit var loading: ProgressBar
    private lateinit var playerView: PlayerView
    private lateinit var controls: FrameLayout
    private lateinit var playBtn: IconButton
    private lateinit var seek: SeekView
    private lateinit var timeView: TextView
    private lateinit var episodesBtn: TextView
    private lateinit var serverBtn: TextView
    private lateinit var speedBtn: TextView
    private lateinit var qualityBtn: TextView
    private val ui = Handler(Looper.getMainLooper())
    private var controlsOn = true
    private var tickCount = 0
    private var currentSubs: List<TrackItem> = emptyList()
    private lateinit var episodeOverlay: FrameLayout
    private lateinit var episodePanel: LinearLayout
    private lateinit var episodeTitle: TextView
    private lateinit var episodeHint: TextView
    private lateinit var episodeList: RecyclerView
    private lateinit var episodeAdapter: EpisodePickAdapter

    private var seriesId: String = ""
    private var seriesTitle: String = ""
    private var episodes: List<KyotoEpisode> = emptyList()
    private var currentIndex: Int = 0

    /** False until the user has chosen an episode (the list is then shown full-screen as a picker). */
    private var started = false
    private var playJob: Job? = null
    private var resumeRequested = false

    // server / quality choice
    private var currentServers: List<KyotoServer> = emptyList()
    private var currentServer: KyotoServer? = null
    private var prefLang: String? = null      // e.g. "sub" / "dub" - remembered for the next episodes
    private var prefOrdinal = 0               // 0 = server #1 of that language, 1 = server #2 ...
    private var currentSources: List<StreamSource> = emptyList()
    private var currentSourceUrl: String? = null
    private var prefHeight = 0                // 0 = Auto, otherwise e.g. 720

    /** Back closes the episode list, but only once something is playing; before that Back leaves the player. */
    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { hideEpisodes() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        seriesId = intent.getStringExtra(EXTRA_SERIES_ID) ?: ""
        seriesTitle = intent.getStringExtra(EXTRA_TITLE) ?: ""
        resumeRequested = intent.getBooleanExtra(EXTRA_RESUME, false)
        // Defaults from Settings, then this title's own remembered server (dub/sub #n) wins over them.
        val defaults = PlayerPrefs(this)
        prefLang = defaults.defaultLang
        prefOrdinal = defaults.defaultOrdinal
        prefHeight = defaults.defaultHeight
        ResumeStore(this).get(seriesId)?.let { r ->
            if (!r.lang.isNullOrBlank()) { prefLang = r.lang; prefOrdinal = r.ordinal }
            if (r.height >= 0) prefHeight = r.height
        }
        onBackPressedDispatcher.addCallback(this, backCallback)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        playerView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
            useController = false          // we draw our own controls below
            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
        }
        root.addView(playerView)

        // tap anywhere on the video to show / hide the controls
        val tap = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
            setOnClickListener { setControls(!controlsOn) }
        }
        root.addView(tap)

        // ---- controls (layout follows the reference screenshot)
        controls = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
            setBackgroundColor(0x33000000)
        }
        controls.addView(scrim(true, 120))
        controls.addView(scrim(false, 150))

        // top row: back + title/quality on the left, download / CC / external on the right
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
            layoutParams = FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP)
        }
        val backBtn = IconButton(this, IconButton.Kind.BACK).apply { setOnClickListener { finish() } }
        topRow.addView(backBtn, LinearLayout.LayoutParams(dp(46), dp(46)))
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(14) }
        }
        titleView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        statusView = TextView(this).apply {
            setTextColor(0xFFBDBDBD.toInt())
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "Loading episodes..."
        }
        info.addView(titleView)
        info.addView(statusView)
        topRow.addView(info)
        fun topIcon(kind: IconButton.Kind, onClick: () -> Unit) {
            val b = IconButton(this, kind).apply { setOnClickListener { setControls(true); onClick() } }
            topRow.addView(b, LinearLayout.LayoutParams(dp(46), dp(46)).apply { leftMargin = dp(12) })
        }
        topIcon(IconButton.Kind.DOWNLOAD) { showDownloadSheet(if (started) currentIndex else -1) }
        topIcon(IconButton.Kind.CC) { showSubtitleSheet() }
        topIcon(IconButton.Kind.EXTERNAL) { openExternal() }
        controls.addView(topRow)

        // center: rewind 10 / play-pause / forward 10
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER)
        }
        val rew = IconButton(this, IconButton.Kind.REPLAY, false).apply { setOnClickListener { seekBy(-10_000L) } }
        playBtn = IconButton(this, IconButton.Kind.PLAY).apply { setOnClickListener { togglePlay() } }
        val fwd = IconButton(this, IconButton.Kind.FORWARD, false).apply { setOnClickListener { seekBy(10_000L) } }
        center.addView(rew, LinearLayout.LayoutParams(dp(60), dp(60)))
        center.addView(playBtn, LinearLayout.LayoutParams(dp(72), dp(72)).apply { leftMargin = dp(46); rightMargin = dp(46) })
        center.addView(fwd, LinearLayout.LayoutParams(dp(60), dp(60)))
        controls.addView(center)

        // bottom: seek bar, then time on the left and Episodes / Server / speed / quality pills on the right
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(12))
            layoutParams = FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM)
        }
        seek = SeekView(this).apply {
            onPreview = { ms -> timeView.text = "${fmt(ms)}  /  ${fmt(duration)}" }
            onScrub = { on -> if (on) ui.removeCallbacks(hideRunnable) else setControls(true) }
            onSeek = { ms -> player?.seekTo(ms) }
        }
        bottom.addView(seek, LinearLayout.LayoutParams(MATCH, dp(34)))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        timeView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(dp(12), 0, 0, 0)
            text = "0:00  /  0:00"
        }
        row.addView(timeView, LinearLayout.LayoutParams(0, WRAP, 1f))
        episodesBtn = pill("☰  Episodes") { showEpisodes() }
        serverBtn = pill("Server") { showServerSheet() }
        speedBtn = pill("1×") { showSpeedSheet() }
        qualityBtn = pill("Quality") { showQualitySheet() }
        listOf(episodesBtn, serverBtn, speedBtn, qualityBtn).forEach {
            row.addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(10) })
        }
        bottom.addView(row)
        controls.addView(bottom)
        root.addView(controls)

        // ---- episode list overlay.
        // Before anything plays it fills the screen as an episode picker; during playback it is a
        // right-hand side panel. Tapping the dimmed area outside the panel closes it.
        episodeOverlay = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
            visibility = View.GONE
            isClickable = true   // swallow touches so they don't reach the video underneath
            setOnClickListener { if (started) hideEpisodes() }
        }
        episodePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(dp(340), MATCH, Gravity.END)
        }
        episodeTitle = TextView(this).apply {
            setTextColor(C.TEXT)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(6), dp(4), dp(6), dp(10))
        }
        val epHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        epHeader.addView(episodeTitle, LinearLayout.LayoutParams(0, WRAP, 1f))
        val epDl = pill("⬇  Download") { showDownloadSheet(-1) }.apply { visibility = View.VISIBLE }
        epHeader.addView(epDl, LinearLayout.LayoutParams(WRAP, WRAP))
        episodePanel.addView(epHeader)
        episodeList = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@PlayerActivity, 1)
            layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f)
        }
        episodeAdapter = EpisodePickAdapter({ index -> playIndex(index) }, { index -> showDownloadSheet(index) })
        episodeList.adapter = episodeAdapter
        episodePanel.addView(episodeList)
        episodeHint = TextView(this).apply {
            setTextColor(C.MUTED)
            textSize = 11f
            setPadding(dp(6), dp(8), dp(6), 0)
        }
        episodePanel.addView(episodeHint)
        episodeOverlay.addView(episodePanel)
        root.addView(episodeOverlay)

        loading = ProgressBar(this).apply {
            layoutParams = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER)
        }
        root.addView(loading)

        setContentView(root)
        hideSystemBars()

        titleView.text = seriesTitle.ifBlank { "Player" }
        DebugLog.d("Player", "open seriesId=$seriesId title=$seriesTitle")
        titleView.setOnLongClickListener { DebugLog.show(this); true }
        statusView.setOnLongClickListener { DebugLog.show(this); true }
        initPlayer()
        loadEpisodes()
    }

    private val hideRunnable = Runnable {
        if (player?.isPlaying == true && !episodesVisible()) setControls(false, schedule = false)
    }

    private val tick = object : Runnable {
        override fun run() { updateProgress(); ui.postDelayed(this, 500) }
    }

    /** Shows / hides the overlay. While playing it fades away on its own after a few seconds. */
    private fun setControls(on: Boolean, schedule: Boolean = true) {
        controlsOn = on
        controls.visibility = if (on) View.VISIBLE else View.GONE
        ui.removeCallbacks(hideRunnable)
        if (on && schedule) ui.postDelayed(hideRunnable, 4000)
    }

    private fun scrim(top: Boolean, heightDp: Int): View = View(this).apply {
        background = GradientDrawable(
            if (top) GradientDrawable.Orientation.TOP_BOTTOM else GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xB3000000.toInt(), 0)
        )
        layoutParams = FrameLayout.LayoutParams(MATCH, dp(heightDp), if (top) Gravity.TOP else Gravity.BOTTOM)
    }

    private fun pillBg(focused: Boolean) = GradientDrawable().apply {
        cornerRadius = dpf(22f)
        setColor(if (focused) Color.WHITE else 0x66555555)
    }

    private fun pill(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(9), dp(16), dp(9))
        background = pillBg(false)
        isClickable = true
        isFocusable = true
        setOnFocusChangeListener { v, f -> v.background = pillBg(f); (v as TextView).setTextColor(if (f) Color.BLACK else Color.WHITE) }
        setOnClickListener { setControls(true); onClick() }
        visibility = View.GONE   // shown once there is something to pick
    }

    private fun fmt(ms: Long): String {
        val t = (ms.coerceAtLeast(0) / 1000).toInt()
        val h = t / 3600; val m = (t % 3600) / 60; val sec = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    private fun togglePlay() {
        val e = player ?: return
        if (e.playWhenReady && e.playbackState != Player.STATE_ENDED) e.pause()
        else { if (e.playbackState == Player.STATE_ENDED) e.seekTo(0L); e.play() }
        setControls(true)
        updateProgress()
    }

    private fun seekBy(deltaMs: Long) {
        val e = player ?: return
        val dur = if (e.duration == MediaC.TIME_UNSET) Long.MAX_VALUE else e.duration
        e.seekTo((e.currentPosition + deltaMs).coerceIn(0L, dur))
        setControls(true)
        updateProgress()
    }

    private fun updateProgress() {
        val e = player ?: return
        val dur = if (e.duration == MediaC.TIME_UNSET) 0L else e.duration
        if (!seek.dragging) {
            seek.set(e.currentPosition, dur, e.bufferedPosition)
            timeView.text = "${fmt(e.currentPosition)}  /  ${fmt(dur)}"
        }
        playBtn.kind = if (e.playWhenReady && e.playbackState != Player.STATE_ENDED) IconButton.Kind.PAUSE else IconButton.Kind.PLAY
        playBtn.visibility = if (loading.visibility == View.VISIBLE) View.INVISIBLE else View.VISIBLE
        if (++tickCount % 20 == 0) saveResume()   // every ~10 s, so a crash never loses your place
    }

    private fun showSpeedSheet() {
        val exo = player ?: return
        val cur = exo.playbackParameters.speed
        val rows = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).map { sp ->
            val label = (if (sp == 1f) "1" else sp.toString().trimEnd('0').trimEnd('.')) + "×"
            SheetRow((if (cur == sp) "✓  " else "") + label) { exo.setPlaybackSpeed(sp); speedBtn.text = label }
        }
        showSheet("Playback speed", rows)
    }

    private fun showSubtitleSheet() {
        val exo = player ?: return
        val items = ArrayList<Triple<Tracks.Group, Int, String>>()
        for (g in exo.currentTracks.groups) {
            if (g.type != MediaC.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val f = g.getTrackFormat(i)
                val name = f.label ?: f.language?.let { java.util.Locale(it).displayLanguage }?.takeIf { it.isNotBlank() }
                    ?: "Subtitle ${items.size + 1}"
                items += Triple(g, i, name)
            }
        }
        if (items.isEmpty()) {
            showSheet("No subtitles available for this stream", listOf(SheetRow("Close") {}))
            return
        }
        val anySelected = items.any { (g, i, _) -> g.isTrackSelected(i) }
        val rows = ArrayList<SheetRow>()
        rows += SheetRow((if (!anySelected) "✓  " else "") + "Off") {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(MediaC.TRACK_TYPE_TEXT).setTrackTypeDisabled(MediaC.TRACK_TYPE_TEXT, true).build()
        }
        items.forEach { (g, i, name) ->
            rows += SheetRow((if (g.isTrackSelected(i)) "✓  " else "") + name) {
                exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(MediaC.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
            }
        }
        showSheet("Subtitles", rows)
    }

    private fun openExternal() {
        val url = currentSourceUrl
        if (url == null) { Toast.makeText(this, "Nothing is playing yet", Toast.LENGTH_SHORT).show(); return }
        try {
            player?.pause()
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*"), "Open with"))
        } catch (e: Exception) {
            Toast.makeText(this, "No external player found", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------------------- downloads

    private fun dlSummary(): String {
        val lang = (prefLang ?: "dub").replaceFirstChar { it.uppercase() }
        return "$lang ${prefOrdinal + 1}  •  " + if (prefHeight == 0) "best quality" else "${prefHeight}p"
    }

    private fun showDownloadSheet(index: Int) {
        if (episodes.isEmpty()) { Toast.makeText(this, "Episodes are still loading", Toast.LENGTH_SHORT).show(); return }
        val rows = ArrayList<SheetRow>()
        val ep = episodes.getOrNull(index)
        if (ep != null) rows += SheetRow("Download this episode", "Ep ${ep.number.ifBlank { "${index + 1}" }}  •  ${dlSummary()}") { startDownload(false, listOf(index)) }
        rows += SheetRow("Select episodes...", "Type e.g. 1,3,6, 8-10  •  ${dlSummary()}") {
            showEpisodePicker(episodes) { indices, zip -> startDownload(zip, indices) }
        }
        rows += SheetRow("Download whole season (ZIP)", "${episodes.size} episodes  •  ${dlSummary()}") { startDownload(true, episodes.indices.toList()) }
        rows += SheetRow("Downloads & cache", "Pause, resume or clear unfinished downloads") {
            startActivity(Intent(this, DownloadsActivity::class.java))
        }
        showSheet("Download", rows)
    }

    private fun startDownload(zip: Boolean, indices: List<Int>) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
        }
        val list = indices.distinct().sorted().mapNotNull { episodes.getOrNull(it) }
        if (list.isEmpty()) return
        val resumed = DownloadService.enqueue(
            this, seriesId, seriesTitle.ifBlank { "Anime" }, list, zip, prefLang ?: "dub", prefOrdinal, prefHeight)
        val what = if (list.size == 1) "Episode" else "${list.size} episodes"
        Toast.makeText(this,
            if (resumed) "Already in your downloads - continuing where it stopped"
            else "$what queued${if (zip) " as ZIP" else ""} - see Settings > Downloads",
            Toast.LENGTH_LONG).show()
    }

    private fun initPlayer() {
        val exo = ExoPlayer.Builder(this).build()
        // The controller talks to this wrapper, so its previous/next buttons switch episodes.
        playerView.player = EpisodePlayer(exo)
        playerView.keepScreenOn = true
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> { loading.visibility = View.VISIBLE; statusView.text = "Buffering..." }
                    Player.STATE_READY -> { loading.visibility = View.GONE; refreshQualityLabel(); statusView.text = qualityBtn.text }
                    Player.STATE_ENDED -> { statusView.text = "Playback ended" ; setControls(true, schedule = false); playNext() }
                    Player.STATE_IDLE -> {}
                }
                updateProgress()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { setControls(controlsOn); updateProgress() }
            override fun onTracksChanged(tracks: Tracks) { applyPreferredQuality(tracks); refreshQualityLabel() }
        })
        player = exo
        ui.post(tick)
    }

    private fun refreshQualityLabel() {
        val h = player?.currentTracks?.let { selectedHeight(it) } ?: 0
        val src = currentSources.firstOrNull { it.url == currentSourceUrl }
        qualityBtn.text = when {
            h > 0 -> "${h}p"
            src != null && currentSources.size > 1 -> src.label ?: src.quality ?: "Quality"
            prefHeight > 0 -> "${prefHeight}p"
            else -> "Auto"
        }
    }

    /**
     * Only one episode is loaded into ExoPlayer at a time, so out of the box its previous/next
     * buttons have nothing to go to. This wrapper makes them move through the episode list instead.
     */
    private inner class EpisodePlayer(wrapped: Player) : ForwardingPlayer(wrapped) {
        private fun hasPrevEp() = currentIndex > 0
        private fun hasNextEp() = currentIndex + 1 < episodes.size

        override fun getAvailableCommands(): Player.Commands {
            val b = super.getAvailableCommands().buildUpon()
            if (hasNextEp()) {
                b.add(Player.COMMAND_SEEK_TO_NEXT)
                b.add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            } else {
                b.remove(Player.COMMAND_SEEK_TO_NEXT)
                b.remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            }
            if (hasPrevEp()) {
                b.add(Player.COMMAND_SEEK_TO_PREVIOUS)
                b.add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            }
            return b.build()
        }

        override fun isCommandAvailable(command: Int): Boolean = getAvailableCommands().contains(command)
        override fun hasNextMediaItem(): Boolean = hasNextEp()
        override fun hasPreviousMediaItem(): Boolean = hasPrevEp()

        override fun seekToNext() { if (hasNextEp()) playIndex(currentIndex + 1) }
        override fun seekToNextMediaItem() { seekToNext() }

        // Like most players: within the first 3s go to the previous episode, later just restart this one.
        override fun seekToPrevious() {
            if (hasPrevEp() && currentPosition <= 3000L) playIndex(currentIndex - 1) else seekTo(0L)
        }
        override fun seekToPreviousMediaItem() { if (hasPrevEp()) playIndex(currentIndex - 1) }
    }

    private fun loadEpisodes() {
        if (seriesId.isBlank()) { fail("Missing series ID."); return }
        loading.visibility = View.VISIBLE
        statusView.text = "Loading episodes..."
        lifecycleScope.launch {
            try {
                val list = repo.getEpisodes(seriesId).sortedBy { it.number.toDoubleOrNull() ?: Double.MAX_VALUE }
                episodes = list
                episodeAdapter.setItems(list)
                if (list.isEmpty()) {
                    fail("No episodes found for this title on KYOTO source.") { loadEpisodes() }
                    return@launch
                }
                episodesBtn.visibility = View.VISIBLE
                val wantResume = resumeRequested
                val saved = if (wantResume) ResumeStore(this@PlayerActivity).get(seriesId) else null
                resumeRequested = false
                if (list.size == 1) {
                    playIndex(0, saved?.takeIf { it.epId == list[0].id }?.posMs ?: 0L)   // a movie / single episode
                } else if (saved != null && list.indexOfFirst { it.id == saved.epId } >= 0) {
                    playIndex(list.indexOfFirst { it.id == saved.epId }, saved.posMs)   // Continue Watching
                } else if (wantResume) {
                    playIndex(0)   // nothing saved yet: start from the first episode
                } else {
                    loading.visibility = View.GONE
                    statusView.text = "${list.size} episodes"
                    showEpisodes()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.e("Player", "loadEpisodes failed seriesId=$seriesId", e)
                fail("Failed to load episodes: ${e.message ?: "unknown error"}") { loadEpisodes() }
            }
        }
    }

    private fun playIndex(index: Int, startMs: Long = 0L) {
        if (index !in episodes.indices) return
        saveResume()
        started = true
        hideEpisodes()
        currentIndex = index
        val ep = episodes[index]
        episodeAdapter.setSelected(index)
        titleView.text = buildString {
            append(seriesTitle.ifBlank { "Anime" })
            if (ep.number.isNotBlank()) append("  •  Ep ").append(ep.number)
            if (ep.name.isNotBlank()) append(" - ").append(ep.name)
        }
        statusView.text = "Resolving server..."
        loading.visibility = View.VISIBLE
        serverBtn.visibility = View.VISIBLE
        qualityBtn.visibility = View.VISIBLE
        speedBtn.visibility = View.VISIBLE
        setControls(true)
        currentServers = emptyList(); currentServer = null; currentSources = emptyList()
        // Stop the previous episode right away and ignore any still-pending lookup for another one.
        player?.run { stop(); clearMediaItems() }
        playJob?.cancel()
        playJob = lifecycleScope.launch {
            try {
                // Prefer servers embedded in episode payload (Kyoto episodes response includes them),
                // then fall back to /servers endpoint.
                val servers = ep.servers?.takeIf { it.isNotEmpty() } ?: repo.getServers(seriesId, ep.id)
                currentServers = servers
                val server = chooseServer(servers) ?: throw IllegalStateException("No server found")
                loadStream(server, startMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.e("Player", "playIndex failed seriesId=$seriesId episodeId=${ep.id}", e)
                fail("Playback failed: ${e.message ?: "unknown error"}") { playIndex(index, startMs) }
            }
        }
    }

    private fun playNext() {
        val next = currentIndex + 1
        if (next in episodes.indices) {
            statusView.text = "Loading next episode..."
            playIndex(next)
        }
    }

    /** Same language + same server number as the user last picked, otherwise the default choice. */
    private fun chooseServer(servers: List<KyotoServer>): KyotoServer? {
        val lang = prefLang
        if (lang != null) {
            val group = servers.filter { it.lang.equals(lang, true) }
            if (group.isNotEmpty()) return group.getOrElse(prefOrdinal) { group.first() }
        }
        return repo.pickServer(servers)
    }

    private fun ordinalOf(s: KyotoServer, all: List<KyotoServer>): Int =
        all.filter { it.lang.equals(s.lang, true) }.indexOfFirst { it === s }.coerceAtLeast(0)

    private fun serverLabel(s: KyotoServer, all: List<KyotoServer>): String {
        val lang = s.lang.ifBlank { "Server" }.replaceFirstChar { it.uppercase() }
        return "$lang  •  Server ${ordinalOf(s, all) + 1}"
    }

    private suspend fun loadStream(server: KyotoServer, startMs: Long) {
        currentServer = server
        // remember this title's server (dub/sub #n) right away, not only when leaving the player
        ResumeStore(this).putServer(seriesId, server.lang, ordinalOf(server, currentServers))
        serverBtn.text = "${server.lang.ifBlank { "Server" }.replaceFirstChar { it.uppercase() }} ${ordinalOf(server, currentServers) + 1}"
        statusView.text = "Loading stream (${serverLabel(server, currentServers)})..."
        val stream = repo.getStream(seriesId, server.id)
        currentSources = stream.sources.orEmpty().filter { !it.url.isNullOrBlank() }
        currentSubs = stream.subtitles.orEmpty().filter { !it.resolvedUrl().isNullOrBlank() } +
            stream.tracks.orEmpty().filter {
                val u = it.resolvedUrl().orEmpty().substringBefore('?').lowercase()
                (u.endsWith(".vtt") || u.endsWith(".srt") || u.endsWith(".ass")) && !(it.label ?: "").contains("thumb", true)
            }
        val url = StreamPick.sourceForHeight(currentSources, prefHeight) ?: stream.bestUrl()
            ?: throw IllegalStateException("No stream URL returned")
        playUrl(url, startMs)
    }

    private fun showServerSheet() {
        if (currentServers.isEmpty()) { statusView.text = "Servers not loaded yet"; return }
        val rows = currentServers.map { s ->
            val mark = if (s === currentServer) "✓  " else ""
            SheetRow(mark + serverLabel(s, currentServers), s.name) { switchServer(s) }
        }
        showSheet("Choose server", rows)
    }

    private fun switchServer(s: KyotoServer) {
        prefLang = s.lang
        prefOrdinal = ordinalOf(s, currentServers)
        val pos = player?.currentPosition ?: 0L
        loading.visibility = View.VISIBLE
        statusView.text = "Switching server..."
        playJob?.cancel()
        playJob = lifecycleScope.launch {
            try {
                loadStream(s, pos)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.e("Player", "switchServer failed server=${s.id}", e)
                fail("Server failed: ${e.message ?: "unknown error"}") { switchServer(s) }
            }
        }
    }

    // ---------------------------------------------------------------- quality

    private fun videoHeights(tracks: Tracks): List<Int> =
        tracks.groups.filter { it.type == MediaC.TRACK_TYPE_VIDEO }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g.getTrackFormat(it).height } }
            .filter { it > 0 }.distinct().sortedDescending()

    private fun selectedHeight(tracks: Tracks): Int =
        tracks.groups.filter { it.type == MediaC.TRACK_TYPE_VIDEO }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSelected(it) }.map { g.getTrackFormat(it).height } }
            .maxOrNull() ?: 0

    private fun showQualitySheet() {
        val exo = player ?: return
        // Some servers return several separate files (e.g. 1080p / 720p): let the user pick one of those.
        if (currentSources.size > 1) {
            val rows = currentSources.mapIndexed { i, src ->
                val name = src.label ?: src.quality ?: "Source ${i + 1}"
                val mark = if (src.url == currentSourceUrl) "✓  " else ""
                SheetRow(mark + name) { switchSource(src.url!!) }
            }
            showSheet("Choose quality", rows)
            return
        }
        // Otherwise (HLS stream) use the qualities inside the stream itself.
        val tracks = exo.currentTracks
        val heights = videoHeights(tracks)
        if (heights.isEmpty()) {
            showSheet("Quality options are not available for this stream (yet).", listOf(SheetRow("Close") {}))
            return
        }
        val now = selectedHeight(tracks)
        val rows = mutableListOf(
            SheetRow((if (prefHeight == 0) "✓  " else "") + "Auto", if (now > 0) "Now playing ${now}p" else "") { setQuality(0) }
        )
        heights.forEach { h -> rows += SheetRow((if (prefHeight == h) "✓  " else "") + "${h}p") { setQuality(h) } }
        showSheet("Choose quality", rows)
    }

    private fun setQuality(h: Int) {
        prefHeight = h
        ResumeStore(this).putHeight(seriesId, h)
        refreshQualityLabel()
        val exo = player ?: return
        if (h == 0) {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(MediaC.TRACK_TYPE_VIDEO).build()
        } else {
            applyPreferredQuality(exo.currentTracks)
        }
    }

    /** Forces the best available track at (or just below) the chosen height; re-applied for each new episode. */
    private fun applyPreferredQuality(tracks: Tracks) {
        val exo = player ?: return
        if (prefHeight <= 0) return
        val available = videoHeights(tracks)
        if (available.isEmpty()) return
        val target = available.firstOrNull { it <= prefHeight } ?: available.last()
        if (selectedHeight(tracks) == target) return
        for (g in tracks.groups) {
            if (g.type != MediaC.TRACK_TYPE_VIDEO) continue
            val idx = (0 until g.length)
                .filter { g.isTrackSupported(it) && g.getTrackFormat(it).height == target }
                .maxByOrNull { g.getTrackFormat(it).bitrate } ?: continue
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, idx)).build()
            return
        }
    }

    private fun switchSource(url: String) {
        currentSources.firstOrNull { it.url == url }?.let { src ->
            StreamPick.heightOf(src.label ?: src.quality)?.let { prefHeight = it; ResumeStore(this).putHeight(seriesId, it) }
        }
        val pos = player?.currentPosition ?: 0L
        playUrl(url, pos)
    }

    private fun playUrl(url: String, startMs: Long = 0L) {
        val exo = player ?: return
        currentSourceUrl = url
        val mime = when {
            url.contains(".m3u8", true) -> MimeTypes.APPLICATION_M3U8
            url.contains(".mpd", true) -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        val subs = currentSubs.mapNotNull { t ->
            val u = t.resolvedUrl() ?: return@mapNotNull null
            val low = u.substringBefore('?').lowercase()
            val sm = when {
                low.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
                low.endsWith(".ass") || low.endsWith(".ssa") -> MimeTypes.TEXT_SSA
                else -> MimeTypes.TEXT_VTT
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(u)).setMimeType(sm)
                .setLanguage(t.lang).setLabel(t.displayLabel()).setSelectionFlags(0).build()
        }
        val item = MediaItem.Builder().setUri(Uri.parse(url)).setSubtitleConfigurations(subs)
            .apply { if (mime != null) setMimeType(mime) }.build()
        refreshQualityLabel()
        exo.setMediaItem(item, startMs)
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun fail(msg: String, retry: (() -> Unit)? = null) {
        loading.visibility = View.GONE
        statusView.text = msg
        DebugLog.e("Player", "fail: $msg")
        val rows = mutableListOf<SheetRow>()
        if (retry != null) rows += SheetRow("Retry") { retry() }
        if (currentServers.size > 1) rows += SheetRow("Try another server") { showServerSheet() }
        if (episodes.isNotEmpty()) rows += SheetRow("Choose another episode") { showEpisodes() }
        rows += SheetRow("Debug log") { DebugLog.show(this) }
        rows += SheetRow("Close") { finish() }
        showSheet(msg, rows)
    }

    // ---------------------------------------------------------------- episode list

    private fun episodesVisible() = episodeOverlay.visibility == View.VISIBLE

    private fun showEpisodes() {
        if (episodes.isEmpty()) return
        val picker = !started   // nothing chosen yet -> full-screen picker, otherwise side panel
        episodeOverlay.setBackgroundColor(if (picker) Color.TRANSPARENT else 0x66000000)
        episodePanel.layoutParams = FrameLayout.LayoutParams(if (picker) MATCH else dp(340), MATCH, Gravity.END)
        episodePanel.setBackgroundColor(if (picker) 0xFF101010.toInt() else 0xEE101010.toInt())
        if (picker) episodePanel.setPadding(dp(32), dp(20), dp(32), dp(12))
        else episodePanel.setPadding(dp(12), dp(12), dp(12), dp(12))
        episodeTitle.text = if (picker) "${seriesTitle.ifBlank { "Anime" }}  •  Choose an episode" else "Episodes"
        episodeHint.text = if (picker) "Tap to play  •  Long-press an episode to download it"
        else "Tap to play  •  Long-press to download  •  Tap outside to close"
        (episodeList.layoutManager as GridLayoutManager).spanCount = if (picker) 2 else 1
        episodeOverlay.visibility = View.VISIBLE
        backCallback.isEnabled = started
        episodeList.scrollToPosition(currentIndex.coerceIn(0, episodes.size - 1))
        episodeList.post { focusCurrentRow() }   // D-pad / TV only; no effect in touch mode
    }

    private fun hideEpisodes() {
        episodeOverlay.visibility = View.GONE
        backCallback.isEnabled = false
        playerView.requestFocus()
    }

    private fun focusCurrentRow() {
        val row = episodeList.findViewHolderForAdapterPosition(currentIndex)?.itemView
        (row ?: episodeList).requestFocus()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP -> {
                if (!episodesVisible() && episodes.isNotEmpty()) {
                    showEpisodes(); return true
                }
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                if (episodesVisible()) { if (started) hideEpisodes() } else showEpisodes()
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!episodesVisible()) { player?.seekForward(); return true }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (!episodesVisible()) { player?.seekBack(); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Immersive landscape playback: bars hidden, a swipe from the edge shows them briefly. */
    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun saveResume() {
        val exo = player ?: return
        val ep = episodes.getOrNull(currentIndex) ?: return
        if (!started || seriesId.isBlank() || exo.mediaItemCount == 0) return
        val pos = exo.currentPosition
        val dur = exo.duration
        // near the end: resume at the start of the next episode instead
        val finished = dur > 0 && pos > dur - 30_000L
        val next = episodes.getOrNull(currentIndex + 1)
        val srv = currentServer
        val lang = srv?.lang
        val ord = if (srv != null) ordinalOf(srv, currentServers) else 0
        if (finished && next != null) ResumeStore(this).put(seriesId, next.id, 0L, lang, ord)
        else ResumeStore(this).put(seriesId, ep.id, if (finished) 0L else pos, lang, ord)
    }

    override fun onStop() { super.onStop(); saveResume(); player?.pause() }
    override fun onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null); player?.release(); player = null }
}

private class EpisodePickAdapter(private val onClick: (Int) -> Unit, private val onLong: (Int) -> Unit) : RecyclerView.Adapter<EpisodePickAdapter.VH>() {
    private val items = mutableListOf<KyotoEpisode>()
    private var selected = -1

    class VH(val root: LinearLayout, val num: TextView, val name: TextView) : RecyclerView.ViewHolder(root)

    fun setItems(list: List<KyotoEpisode>) { items.clear(); items.addAll(list); notifyDataSetChanged() }
    fun setSelected(i: Int) { val old = selected; selected = i; if (old>=0) notifyItemChanged(old); if (i>=0) notifyItemChanged(i) }

    override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(12), ctx.dp(12), ctx.dp(12), ctx.dp(12))
            isFocusable = true   // D-pad focus for TV. NOT focusable-in-touch-mode: that made touch need two taps.
            setBackgroundResource(com.xo.anilab.R.drawable.focus_bg)
            layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply {
                setMargins(ctx.dp(4), ctx.dp(3), ctx.dp(4), ctx.dp(3))
            }
        }
        val num = TextView(ctx).apply {
            setTextColor(C.ACCENT2); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; width = ctx.dp(44)
        }
        val name = TextView(ctx).apply {
            setTextColor(C.TEXT); textSize = 14f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        root.addView(num); root.addView(name)
        return VH(root, num, name)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ep = items[position]
        holder.num.text = ep.number.ifBlank { "${position + 1}" }
        holder.name.text = ep.name.ifBlank { "Episode ${ep.number.ifBlank { "${position + 1}" }}" }
        val isSel = position == selected
        holder.root.alpha = if (isSel) 1f else 0.85f
        holder.num.setTextColor(if (isSel) C.ACCENT2 else C.MUTED)
        holder.name.typeface = if (isSel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        holder.root.setOnClickListener { onClick(position) }
        holder.root.setOnLongClickListener { onLong(position); true }
        holder.root.setOnFocusChangeListener { _, hasFocus -> holder.name.setTextColor(if (hasFocus) Color.BLACK else C.TEXT) }
    }
}
