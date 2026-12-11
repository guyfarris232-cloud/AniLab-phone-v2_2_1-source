package com.xo.anilab.data

import android.content.Context
import com.xo.anilab.data.kyoto.KyotoEpisode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

// ------------------------------------------------------------------ models

object JobStatus {
    const val QUEUED = "QUEUED"
    const val RUNNING = "RUNNING"
    const val PAUSED = "PAUSED"
    const val DONE = "DONE"
    const val FAILED = "FAILED"
}

object EpState {
    const val PENDING = "PENDING"
    /** ZIP mode only: fully downloaded and parked in the cache, waiting for the ZIP to be built. */
    const val READY = "READY"
    const val DONE = "DONE"
    const val FAILED = "FAILED"
}

class EpRec(
    val id: String,
    val name: String,
    val number: String,
    @Volatile var state: String = EpState.PENDING,
    @Volatile var error: String? = null
) {
    fun toEpisode() = KyotoEpisode(id = id, name = name, number = number)
    fun label(index: Int): String {
        val n = number.ifBlank { "${index + 1}" }
        return if (n.all { it.isDigit() }) n.padStart(2, '0') else n
    }
}

class JobRec(
    val id: String,
    val seriesId: String,
    val title: String,
    val zip: Boolean,
    val lang: String,
    val ordinal: Int,
    val height: Int,
    val createdAt: Long,
    @Volatile var status: String,
    val eps: List<EpRec>,
    @Volatile var note: String? = null,
    /** ZIP mode: build the ZIP from the finished episodes even though some failed. */
    @Volatile var zipPartial: Boolean = false
) {
    fun count(state: String) = eps.count { it.state == state }
    val finishedCount: Int get() = eps.count { it.state == EpState.DONE || it.state == EpState.READY }
}

// ------------------------------------------------------------------ store

/** Persistent queue of download jobs (survives the app being killed) + the on-disk cache layout. */
object DownloadStore {
    private val lock = Any()
    private val jobs = ArrayList<JobRec>()
    private var app: Context? = null

    fun init(ctx: Context) {
        synchronized(lock) {
            if (app != null) return
            app = ctx.applicationContext
            load()
        }
    }

    private fun ctx(): Context = app ?: throw IllegalStateException("DownloadStore not initialised")

    fun all(): List<JobRec> = synchronized(lock) { jobs.toList() }

    fun get(id: String): JobRec? = synchronized(lock) { jobs.firstOrNull { it.id == id } }

    fun add(job: JobRec) = synchronized(lock) { jobs.add(job); saveLocked() }

    fun remove(id: String) = synchronized(lock) { jobs.removeAll { it.id == id }; saveLocked() }

    fun save() = synchronized(lock) { saveLocked() }

    fun nextQueued(): JobRec? = synchronized(lock) { jobs.firstOrNull { it.status == JobStatus.QUEUED } }

    /** Anything still marked RUNNING when the process starts was cut off (app killed, crash, reboot). */
    fun normalizeInterrupted() = synchronized(lock) {
        var changed = false
        jobs.filter { it.status == JobStatus.RUNNING }.forEach {
            it.status = JobStatus.PAUSED
            it.note = "Interrupted - your progress is saved, tap Resume"
            changed = true
        }
        if (changed) saveLocked()
    }

    /** An unfinished job for the same title + same episodes, so tapping "download" again resumes instead of duplicating. */
    fun findDuplicate(seriesId: String, zip: Boolean, epIds: Set<String>): JobRec? = synchronized(lock) {
        jobs.firstOrNull {
            it.seriesId == seriesId && it.zip == zip && it.status != JobStatus.DONE &&
                it.eps.map { e -> e.id }.toSet() == epIds
        }
    }

    // ---- cache layout: <externalFiles>/dl_cache/<hash of series+episode+server+quality>/

    fun cacheRoot(): File {
        val c = ctx()
        val base = c.getExternalFilesDir(null) ?: c.filesDir
        return File(base, "dl_cache").apply { mkdirs() }
    }

    fun epDir(job: JobRec, ep: EpRec): File = epDir(job.seriesId, ep.id, job.lang, job.ordinal, job.height)

    fun epDir(seriesId: String, epId: String, lang: String, ordinal: Int, height: Int): File {
        val key = "$seriesId|$epId|$lang|$ordinal|$height"
        val h = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        return File(cacheRoot(), h.take(20))
    }

    fun cacheBytes(job: JobRec): Long = job.eps.sumOf { dirSize(epDir(job, it)) }

    fun totalCacheBytes(): Long = dirSize(cacheRoot())

    fun clearJobCache(job: JobRec) = job.eps.forEach { epDir(job, it).deleteRecursively() }

    fun clearAllCache() { cacheRoot().deleteRecursively(); cacheRoot() }

    fun dirSize(f: File): Long {
        if (!f.exists()) return 0
        if (f.isFile) return f.length()
        var n = 0L
        f.listFiles()?.forEach { n += dirSize(it) }
        return n
    }

    // ---- persistence (org.json so release-build minification can never break old files)

    private fun file() = File(ctx().filesDir, "downloads.json")

    private fun load() {
        try {
            val f = file()
            if (!f.exists()) return
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val eps = o.getJSONArray("eps")
                val list = (0 until eps.length()).map { k ->
                    val e = eps.getJSONObject(k)
                    EpRec(e.getString("id"), e.optString("name"), e.optString("number"),
                        e.optString("state", EpState.PENDING), e.optString("error").ifBlank { null })
                }
                jobs.add(JobRec(
                    o.getString("id"), o.getString("seriesId"), o.optString("title", "Anime"),
                    o.optBoolean("zip"), o.optString("lang", "dub"), o.optInt("ordinal", 1), o.optInt("height", 0),
                    o.optLong("createdAt"), o.optString("status", JobStatus.PAUSED), list,
                    o.optString("note").ifBlank { null }, o.optBoolean("zipPartial")
                ))
            }
        } catch (_: Exception) {
            // a corrupt file must never crash the app
        }
    }

    private fun saveLocked() {
        try {
            val arr = JSONArray()
            for (j in jobs) {
                val eps = JSONArray()
                j.eps.forEach { e ->
                    eps.put(JSONObject().put("id", e.id).put("name", e.name).put("number", e.number)
                        .put("state", e.state).put("error", e.error ?: ""))
                }
                arr.put(JSONObject().put("id", j.id).put("seriesId", j.seriesId).put("title", j.title)
                    .put("zip", j.zip).put("lang", j.lang).put("ordinal", j.ordinal).put("height", j.height)
                    .put("createdAt", j.createdAt).put("status", j.status).put("note", j.note ?: "")
                    .put("zipPartial", j.zipPartial).put("eps", eps))
            }
            val f = file()
            val tmp = File(f.path + ".tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (_: Exception) {
        }
    }
}

// ------------------------------------------------------------------ prefs

class DownloadPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("download_prefs", Context.MODE_PRIVATE)

    /** Parallel connections per episode (HLS segments / file ranges). */
    var connections: Int
        get() = prefs.getInt("connections", 8).coerceIn(1, 16)
        set(v) { prefs.edit().putInt("connections", v).apply() }

    var wifiOnly: Boolean
        get() = prefs.getBoolean("wifi_only", false)
        set(v) { prefs.edit().putBoolean("wifi_only", v).apply() }

    var autoResume: Boolean
        get() = prefs.getBoolean("auto_resume", false)
        set(v) { prefs.edit().putBoolean("auto_resume", v).apply() }
}

// ------------------------------------------------------------------ "1,3,6, 8-10"

object EpisodeRange {

    class Result(
        val indices: List<Int>,      // positions in the episode list, ascending
        val labels: List<String>,    // what was matched, for the preview
        val notFound: List<String>,  // tokens that matched nothing
        val invalid: List<String>,   // tokens that could not be understood
        val error: String?
    ) {
        val ok: Boolean get() = error == null && indices.isNotEmpty()
    }

    private fun normalize(s: String): String {
        val sb = StringBuilder()
        for (c in s.trim().lowercase()) {
            sb.append(when (c) {
                in '\u0660'..'\u0669' -> '0' + (c - '\u0660')   // Arabic-Indic digits
                in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')   // Persian digits
                '\u060C', '\u061B', ';' -> ','                  // Arabic comma / semicolon
                '\u2013', '\u2014', '\u2212', '\u2010', '\u2011', '~' -> '-'
                else -> c
            })
        }
        return sb.toString().replace(Regex("\\s*-\\s*"), "-")
    }

    fun parse(input: String, eps: List<KyotoEpisode>): Result {
        val text = normalize(input)
        if (text.isEmpty()) return Result(emptyList(), emptyList(), emptyList(), emptyList(), "Type episode numbers, e.g. 1,3,6, 8-10")
        if (eps.isEmpty()) return Result(emptyList(), emptyList(), emptyList(), emptyList(), "Episodes are still loading")

        // Match by the episode's own number when most episodes have one, otherwise by position.
        val nums = eps.map { e -> e.number.trim().toDoubleOrNull()?.takeIf { it == Math.floor(it) }?.toInt() }
        val byNumber = nums.count { it != null } * 2 >= eps.size
        val numOf = { i: Int -> if (byNumber) nums[i] else i + 1 }

        if (text == "all" || text == "*") {
            val all = eps.indices.toList()
            return Result(all, listOf("all ${all.size}"), emptyList(), emptyList(), null)
        }

        val picked = sortedSetOf<Int>()
        val labels = ArrayList<String>()
        val notFound = ArrayList<String>()
        val invalid = ArrayList<String>()
        val single = Regex("^(\\d+)$")
        val range = Regex("^(\\d+)-(\\d*)$")

        for (tok in text.split(Regex("[,\\s]+")).filter { it.isNotEmpty() }) {
            var lo: Int
            var hi: Int
            val m1 = single.find(tok)
            val m2 = range.find(tok)
            when {
                m1 != null -> { lo = m1.groupValues[1].toIntOrNull() ?: Int.MAX_VALUE; hi = lo }
                m2 != null -> {
                    lo = m2.groupValues[1].toIntOrNull() ?: Int.MAX_VALUE
                    hi = if (m2.groupValues[2].isEmpty()) Int.MAX_VALUE else (m2.groupValues[2].toIntOrNull() ?: Int.MAX_VALUE)
                    if (lo > hi) { val t = lo; lo = hi; hi = t }
                }
                else -> { invalid += tok; continue }
            }
            val hits = eps.indices.filter { i -> numOf(i)?.let { it in lo..hi } == true }
            if (hits.isEmpty()) notFound += tok else {
                picked.addAll(hits)
                labels += tok
            }
        }
        val idx = picked.toList()
        val err = when {
            idx.isEmpty() && invalid.isNotEmpty() -> "Can't read: ${invalid.joinToString(", ")}"
            idx.isEmpty() -> "No such episode: ${notFound.joinToString(", ")}"
            else -> null
        }
        return Result(idx, labels, notFound, invalid, err)
    }
}
