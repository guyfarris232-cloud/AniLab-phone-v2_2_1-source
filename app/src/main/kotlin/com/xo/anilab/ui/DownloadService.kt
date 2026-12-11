package com.xo.anilab.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.xo.anilab.data.DownloadPrefs
import com.xo.anilab.data.DownloadStore
import com.xo.anilab.data.Downloader
import com.xo.anilab.data.EpRec
import com.xo.anilab.data.EpState
import com.xo.anilab.data.JobRec
import com.xo.anilab.data.JobStatus
import com.xo.anilab.data.kyoto.KyotoEpisode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Live numbers for a running job (the Downloads screen polls these). */
class LiveJob {
    @Volatile var text: String = ""
    @Volatile var frac: Float = 0f          // 0..1 of the whole job
    @Volatile var speed: Long = 0L          // bytes per second
    @Volatile var waiting: String? = null   // "Waiting for network" / "Waiting for Wi-Fi"
    val bytes = AtomicLong(0)
}

/**
 * Foreground service. Every job lives in [DownloadStore] and every byte lands in an on-disk cache first,
 * so the app being closed/killed or the connection dying only pauses a download - Resume picks up
 * exactly where it stopped.
 */
class DownloadService : Service() {

    companion object {
        private const val CHANNEL = "downloads"
        private const val ACTION_PAUSE = "com.xo.anilab.PAUSE_DOWNLOAD"
        private const val ACTION_CANCEL = "com.xo.anilab.CANCEL_DOWNLOAD"
        private const val EXTRA_ID = "job_id"
        private const val NOTIF_ID = 4101

        val live = ConcurrentHashMap<String, LiveJob>()
        @Volatile var runningId: String? = null

        /** Returns true if an existing unfinished job for the same episodes was resumed instead of adding a new one. */
        fun enqueue(
            ctx: Context, seriesId: String, title: String, episodes: List<KyotoEpisode>,
            zip: Boolean, lang: String, ordinal: Int, height: Int
        ): Boolean {
            DownloadStore.init(ctx)
            val dup = DownloadStore.findDuplicate(seriesId, zip, episodes.map { it.id }.toSet())
            if (dup != null) { resume(ctx, dup.id); return true }
            val job = JobRec(
                id = java.lang.Long.toString(System.currentTimeMillis(), 36) + (0..999).random(),
                seriesId = seriesId, title = title, zip = zip, lang = lang, ordinal = ordinal, height = height,
                createdAt = System.currentTimeMillis(), status = JobStatus.QUEUED,
                eps = episodes.map { EpRec(it.id, it.name, it.number) }
            )
            DownloadStore.add(job)
            kick(ctx)
            return false
        }

        fun resume(ctx: Context, id: String, zipPartial: Boolean = false) {
            DownloadStore.init(ctx)
            val j = DownloadStore.get(id) ?: return
            if (j.status == JobStatus.RUNNING || j.status == JobStatus.QUEUED) return
            j.eps.filter { it.state == EpState.FAILED }.forEach { it.state = EpState.PENDING; it.error = null }
            j.zipPartial = zipPartial
            j.note = null
            j.status = JobStatus.QUEUED
            DownloadStore.save()
            kick(ctx)
        }

        /** Continue everything that was cut off (used by the "auto-resume on app open" setting). */
        fun resumeInterrupted(ctx: Context) {
            DownloadStore.init(ctx)
            DownloadStore.all().filter { it.status == JobStatus.PAUSED && it.note?.startsWith("Interrupted") == true }
                .forEach { resume(ctx, it.id) }
        }

        fun pause(ctx: Context, id: String) {
            if (runningId == id) {
                ctx.startService(Intent(ctx, DownloadService::class.java).setAction(ACTION_PAUSE).putExtra(EXTRA_ID, id))
            } else {
                DownloadStore.get(id)?.let {
                    if (it.status == JobStatus.QUEUED) { it.status = JobStatus.PAUSED; it.note = "Paused"; DownloadStore.save() }
                }
            }
        }

        /** Stops the job and deletes whatever was cached for it. */
        fun cancel(ctx: Context, id: String) {
            if (runningId == id) {
                ctx.startService(Intent(ctx, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, id))
            } else {
                DownloadStore.get(id)?.let { DownloadStore.clearJobCache(it); DownloadStore.remove(id) }
            }
        }

        private fun kick(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java))
        }
    }

    private class Sink(val out: OutputStream, private val onCommit: () -> Unit, private val onAbort: () -> Unit) {
        fun commit() = onCommit()
        fun abort() = onAbort()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    private var current: Job? = null
    @Volatile private var stopReason = ""       // "pause" | "cancel" while a stop is in flight
    private var curTitle = "Download"
    private var lastNotify = 0L
    private var doneId = 5000

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        DownloadStore.init(this)
        val action = intent?.action
        if (action == ACTION_PAUSE || action == ACTION_CANCEL) {
            if (worker?.isActive == true) {
                val id = intent.getStringExtra(EXTRA_ID)
                if (id == null || id == runningId) {
                    stopReason = if (action == ACTION_CANCEL) "cancel" else "pause"
                    current?.cancel()
                }
            } else stopSelf()
            return START_NOT_STICKY
        }
        ensureChannel()
        startFg(buildNotif("Preparing...", 0, true, null))
        if (worker?.isActive != true) {
            worker = scope.launch {
                while (true) {
                    val job = DownloadStore.nextQueued() ?: break
                    job.status = JobStatus.RUNNING
                    DownloadStore.save()
                    runningId = job.id
                    stopReason = ""
                    val j = launch { runJob(job) }
                    current = j
                    j.join()
                    runningId = null
                }
                ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.coroutineContext[Job]?.cancel()
        runningId = null
    }

    // ------------------------------------------------------------ network gate

    @Suppress("DEPRECATION")
    private fun online(wifiOnly: Boolean): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (Build.VERSION.SDK_INT >= 23) {
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
            if (wifiOnly && !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) return false
            return true
        }
        val info = cm.activeNetworkInfo ?: return false
        return info.isConnected &&
            (!wifiOnly || info.type == ConnectivityManager.TYPE_WIFI || info.type == ConnectivityManager.TYPE_ETHERNET)
    }

    private fun gateFor(lv: LiveJob): Downloader.NetGate = object : Downloader.NetGate {
        override fun allowed(): Boolean = online(DownloadPrefs(this@DownloadService).wifiOnly)
        override suspend fun await() {
            while (!allowed()) {
                lv.waiting = if (online(false)) "Waiting for Wi-Fi" else "Waiting for network"
                delay(1500)
            }
            lv.waiting = null
        }
    }

    // ------------------------------------------------------------ work

    private suspend fun runJob(job: JobRec) {
        curTitle = job.title
        val lv = LiveJob().also { live[job.id] = it }
        val dl = Downloader()
        val total = job.eps.size
        val prefs = DownloadPrefs(this)
        val gate = gateFor(lv)
        var sink: Sink? = null
        var zip: ZipOutputStream? = null
        try {
            // ---- 1) fetch every episode into the cache
            for ((i, ep) in job.eps.withIndex()) {
                if (ep.state == EpState.DONE || ep.state == EpState.READY) continue
                if (job.zip && job.zipPartial) continue
                val label = ep.label(i)
                val head = "Ep $label  (${i + 1}/$total)"
                val doneBefore = job.finishedCount
                lv.text = head
                tick(job, lv, head, doneBefore, 0f, total)
                val dir = DownloadStore.epDir(job, ep)
                try {
                    val meta = dl.fetchEpisode(
                        job.seriesId, ep.toEpisode(), job.lang, job.ordinal, job.height, dir, prefs.connections, gate,
                        onFrac = { f -> tick(job, lv, head, doneBefore, f, total) },
                        onBytes = { n -> lv.bytes.addAndGet(n) }
                    )
                    if (job.zip) {
                        dl.packToFile(meta, dir)
                        ep.state = EpState.READY
                    } else {
                        exportEpisode(dl, meta, dir, "${safe(job.title)} - Ep $label", head, lv)
                        dir.deleteRecursively()
                        ep.state = EpState.DONE
                    }
                    ep.error = null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DebugLog.e("Download", "episode $label failed", e)
                    ep.state = EpState.FAILED
                    ep.error = e.message ?: e.javaClass.simpleName
                }
                DownloadStore.save()
            }

            // ---- 2) ZIP jobs: build the archive from the cached episodes
            if (job.zip) {
                val ready = job.eps.withIndex().filter { it.value.state == EpState.READY }
                val missing = job.eps.size - ready.size
                if (ready.isNotEmpty() && (missing == 0 || job.zipPartial)) {
                    lv.text = "Building ZIP..."
                    postProgress(job, "Building ZIP...", 100, force = true)
                    val s = createSink("${safe(job.title)} - Season.zip", "application/zip")
                    sink = s
                    val z = ZipOutputStream(BufferedOutputStream(s.out, 128 * 1024)).apply { setLevel(Deflater.NO_COMPRESSION) }
                    zip = z
                    val buf = ByteArray(128 * 1024)
                    for ((n, iv) in ready.withIndex()) {
                        val i = iv.index
                        val ep = iv.value
                        val dir = DownloadStore.epDir(job, ep)
                        val meta = dl.metaOf(dir) ?: throw java.io.IOException("Cache for episode ${ep.label(i)} is missing")
                        val f = dl.mediaFile(meta, dir)
                        z.putNextEntry(ZipEntry("${safe(job.title)} - Ep ${ep.label(i)}.${meta.ext}"))
                        f.inputStream().use { inp ->
                            while (true) {
                                val k = inp.read(buf)
                                if (k < 0) break
                                z.write(buf, 0, k)
                            }
                        }
                        z.closeEntry()
                        lv.frac = (n + 1f) / ready.size
                    }
                    z.finish()
                    z.close()
                    zip = null
                    s.commit()
                    sink = null
                    ready.forEach { DownloadStore.epDir(job, it.value).deleteRecursively(); it.value.state = EpState.DONE }
                }
            }

            // ---- 3) outcome
            val done = job.count(EpState.DONE)
            val failed = job.count(EpState.FAILED)
            val stuck = job.eps.size - done - failed
            val where = "Saved to Downloads/AniLab"
            if (failed == 0 && stuck == 0) {
                job.status = JobStatus.DONE
                job.note = where
                finish(job, where)
            } else {
                job.status = JobStatus.FAILED
                job.note = if (failed > 0) "$done done, $failed failed - progress is saved, tap Resume to retry"
                else "$done of ${job.eps.size} saved - tap Resume to continue"
                finish(job, job.note ?: "Download incomplete")
            }
            DownloadStore.save()
        } catch (e: CancellationException) {
            runCatching { zip?.close() }
            sink?.abort()
            if (stopReason == "cancel") {
                DownloadStore.clearJobCache(job)
                DownloadStore.remove(job.id)
                finish(job, "Download cancelled")
            } else {
                job.status = JobStatus.PAUSED
                job.note = "Paused - ${formatBytes(DownloadStore.cacheBytes(job))} saved, tap Resume to continue"
                DownloadStore.save()
                finish(job, "Paused - progress saved")
            }
            // not rethrown on purpose: the service loop moves on to the next queued job
        } catch (e: Exception) {
            DebugLog.e("Download", "job failed", e)
            runCatching { zip?.close() }
            sink?.abort()
            job.status = JobStatus.FAILED
            job.note = "Failed: ${e.message ?: "error"} - progress is saved, tap Resume to retry"
            DownloadStore.save()
            finish(job, job.note ?: "Download failed")
        } finally {
            live.remove(job.id)
        }
    }

    /** Copies a finished cached episode into Downloads/AniLab. */
    private fun exportEpisode(dl: Downloader, meta: Downloader.EpMeta, dir: File, base: String, head: String, lv: LiveJob) {
        val s = createSink("$base.${meta.ext}", mimeOf(meta.ext))
        val out = BufferedOutputStream(s.out, 128 * 1024)
        try {
            lv.text = "$head - saving"
            dl.assemble(meta, dir, out)
            out.close()
            s.commit()
        } catch (e: Exception) {
            runCatching { out.close() }
            s.abort()
            throw e
        }
    }

    private fun safe(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "Anime" }

    private fun mimeOf(ext: String) = when (ext) {
        "ts" -> "video/mp2t"
        "mp4" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        else -> "application/octet-stream"
    }

    private fun createSink(name: String, mime: String): Sink {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/AniLab")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw java.io.IOException("Cannot create file in Downloads")
            val out = resolver.openOutputStream(uri) ?: throw java.io.IOException("Cannot open file")
            return Sink(out,
                onCommit = { resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) },
                onAbort = { runCatching { resolver.delete(uri, null, null) } })
        }
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "AniLab").apply { mkdirs() }
        val f = File(dir, name)
        return Sink(f.outputStream(), onCommit = {}, onAbort = { f.delete() })
    }

    // ------------------------------------------------------------ progress + notifications

    private var lastBytes = 0L
    private var lastTime = 0L

    private fun tick(job: JobRec, lv: LiveJob, head: String, doneBefore: Int, epFrac: Float, total: Int) {
        lv.frac = ((doneBefore + epFrac.coerceIn(0f, 1f)) / total).coerceIn(0f, 1f)
        val now = System.currentTimeMillis()
        if (now - lastNotify < 900) return
        val dt = now - lastTime
        if (lastTime != 0L && dt > 0) {
            val inst = (lv.bytes.get() - lastBytes) * 1000 / dt
            lv.speed = if (lv.speed == 0L) inst else (lv.speed * 6 + inst * 4) / 10   // smoothed
        }
        lastBytes = lv.bytes.get()
        lastTime = now
        val speed = if (lv.speed > 0) "  •  ${formatBytes(lv.speed)}/s" else ""
        val wait = lv.waiting
        lv.text = wait ?: head
        postProgress(job, wait ?: "$head$speed", (lv.frac * 100).toInt())
    }

    private fun postProgress(job: JobRec, text: String, pct: Int, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotify < 900) return
        lastNotify = now
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, buildNotif(text, pct, false, job.id))
    }

    private fun finish(job: JobRec, text: String) {
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(job.title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(doneId++, n)
    }

    private fun buildNotif(text: String, pct: Int, indeterminate: Boolean, jobId: String?): Notification {
        val pauseIntent = Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE)
        if (jobId != null) pauseIntent.putExtra(EXTRA_ID, jobId)
        val pause = PendingIntent.getService(this, 1, pauseIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, DownloadsActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(curTitle)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(open)
            .setProgress(100, pct, indeterminate)
            .addAction(0, "Pause", pause)
            .build()
    }

    private fun startFg(n: Notification) {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTIF_ID, n, type)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        }
    }
}

fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> String.format(java.util.Locale.US, "%.2f GB", b / 1073741824.0)
    b >= 1L shl 20 -> String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)
    b >= 1L shl 10 -> String.format(java.util.Locale.US, "%.0f KB", b / 1024.0)
    else -> "$b B"
}
