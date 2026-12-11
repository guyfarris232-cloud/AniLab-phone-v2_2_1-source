package com.xo.anilab.data

import com.xo.anilab.data.kyoto.KyotoEpisode
import com.xo.anilab.data.kyoto.KyotoRepository
import com.xo.anilab.data.kyoto.StreamSource
import com.xo.anilab.ui.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.URI
import java.nio.ByteBuffer
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val BLOCK = 512L * 1024   // size of one resumable piece of a plain (non-HLS) file

/** Shared helper: which of several separate quality files to use. */
object StreamPick {
    fun heightOf(label: String?): Int? = Regex("(\\d{3,4})").find(label ?: "")?.value?.toIntOrNull()

    /** Best file at or below [height]; null = leave the choice to the server's default. */
    fun sourceForHeight(sources: List<StreamSource>, height: Int): String? {
        if (height <= 0 || sources.size < 2) return null
        val withH = sources.mapNotNull { src ->
            val h = heightOf(src.label ?: src.quality)
            val u = src.url
            if (h != null && !u.isNullOrBlank()) h to u else null
        }
        if (withH.isEmpty()) return null
        return (withH.filter { it.first <= height }.maxByOrNull { it.first } ?: withH.minByOrNull { it.first })?.second
    }
}

/** Downloads one episode (direct file or HLS playlist) into any OutputStream. */
class Downloader(private val repo: KyotoRepository = KyotoRepository()) {

    class Resolved(val url: String, val headers: Map<String, String>)

    class Seg(val url: String, val seq: Long, val keyUri: String?, val iv: ByteArray?)

    sealed class Plan {
        abstract val ext: String
        class Direct(val url: String, override val ext: String) : Plan()
        class Hls(val segments: List<Seg>, val initUrl: String?, override val ext: String) : Plan()
    }

    // HTTP/1.1 on purpose: every parallel request gets its own TCP connection, which is what beats
    // per-connection throttling and packet loss on slow links (HTTP/2 would multiplex them onto one).
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(24, 2, TimeUnit.MINUTES))
        .build()

    suspend fun resolve(seriesId: String, ep: KyotoEpisode, lang: String, ordinal: Int, height: Int): Resolved {
        val servers = ep.servers?.takeIf { it.isNotEmpty() } ?: repo.getServers(seriesId, ep.id)
        val group = servers.filter { it.lang.equals(lang, true) }
        val server = (if (group.isNotEmpty()) group.getOrElse(ordinal) { group.first() } else repo.pickServer(servers))
            ?: throw IllegalStateException("No server found")
        val stream = repo.getStream(seriesId, server.id)
        val sources = stream.sources.orEmpty().filter { !it.url.isNullOrBlank() }
        val url = StreamPick.sourceForHeight(sources, height) ?: stream.bestUrl()
            ?: throw IllegalStateException("No stream URL returned")
        return Resolved(url, stream.headers.orEmpty())
    }

    suspend fun prepare(r: Resolved, height: Int): Plan = withContext(Dispatchers.IO) {
        if (!r.url.contains(".m3u8", true)) return@withContext Plan.Direct(r.url, extOf(r.url))
        var base = r.url
        var text = fetchText(base, r.headers)
        if (text.contains("#EXT-X-STREAM-INF")) {
            val variants = ArrayList<Triple<Int, Long, String>>()   // height, bandwidth, url
            val lines = text.lines().map { it.trim() }
            for ((i, l) in lines.withIndex()) {
                if (!l.startsWith("#EXT-X-STREAM-INF:")) continue
                val h = Regex("RESOLUTION=\\d+x(\\d+)").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val bw = Regex("BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val uri = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: continue
                variants += Triple(h, bw, resolveUrl(base, uri))
            }
            if (variants.isEmpty()) throw IOException("Empty master playlist")
            val withH = variants.filter { it.first > 0 }
            val pick = if (withH.isNotEmpty()) {
                if (height > 0) (withH.filter { it.first <= height }.maxByOrNull { it.first } ?: withH.minByOrNull { it.first })!!
                else withH.maxByOrNull { it.first }!!
            } else variants.maxByOrNull { it.second }!!
            base = pick.third
            text = fetchText(base, r.headers)
        }
        parseMedia(base, text)
    }

    private fun parseMedia(base: String, text: String): Plan.Hls {
        var seq = 0L
        var method = "NONE"
        var keyUri: String? = null
        var iv: ByteArray? = null
        var map: String? = null
        val segs = ArrayList<Seg>()
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> seq = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                line.startsWith("#EXT-X-KEY:") -> {
                    val a = attrs(line.substringAfter(':'))
                    method = a["METHOD"] ?: "NONE"
                    keyUri = a["URI"]?.let { resolveUrl(base, it) }
                    iv = a["IV"]?.let { hexToBytes(it) }
                }
                line.startsWith("#EXT-X-MAP:") -> map = attrs(line.substringAfter(':'))["URI"]?.let { resolveUrl(base, it) }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    segs += Seg(resolveUrl(base, line), seq, if (method == "AES-128") keyUri else null, if (method == "AES-128") iv else null)
                    seq++
                }
            }
        }
        if (segs.isEmpty()) throw IOException("Playlist has no segments")
        return Plan.Hls(segs, map, if (map != null) "mp4" else "ts")
    }

    // ================================================================ resumable, parallel, cached download
    //
    // Everything that is downloaded lands in a cache folder first (one folder per episode):
    //   HLS    -> s00000.seg, s00001.seg ...   (each one is renamed into place only when complete)
    //   file   -> media.part + media.state     (fixed-size blocks, a bitmap remembers which are done)
    // so after a crash, a dead network or a pause, only what is missing is fetched again.

    class ExpiredException(code: Int) : IOException("HTTP $code (download link expired?)")

    interface NetGate {
        fun allowed(): Boolean
        /** Suspends until downloading is allowed again (network back / Wi-Fi available). */
        suspend fun await()
    }

    /** kind: "hls" (segments in the cache), "direct" (partial file), "file" (one finished media.<ext>). */
    class EpMeta(val kind: String, val count: Long, val ext: String, val hasInit: Boolean, var complete: Boolean)

    fun metaOf(dir: File): EpMeta? = try {
        val o = JSONObject(File(dir, "meta.json").readText())
        EpMeta(o.getString("kind"), o.getLong("count"), o.getString("ext"), o.optBoolean("hasInit"), o.optBoolean("complete"))
    } catch (_: Exception) { null }

    private fun writeMeta(dir: File, m: EpMeta) {
        dir.mkdirs()
        val f = File(dir, "meta.json")
        val tmp = File(dir, "meta.json.tmp")
        tmp.writeText(JSONObject().put("kind", m.kind).put("count", m.count).put("ext", m.ext)
            .put("hasInit", m.hasInit).put("complete", m.complete).toString())
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    private fun wipeExceptMeta(dir: File) {
        dir.listFiles()?.forEach { if (!it.name.startsWith("meta.json")) it.deleteRecursively() }
    }

    private fun segFile(dir: File, i: Int) = File(dir, "s" + i.toString().padStart(5, '0') + ".seg")

    private fun checkCode(code: Int) {
        if (code in 200..299) return
        if (code == 401 || code == 403 || code == 410) throw ExpiredException(code)
        throw IOException("HTTP $code")
    }

    /** Runs a blocking OkHttp call off the main thread and cancels the socket the moment the coroutine is cancelled. */
    private suspend fun <T> withCall(call: Call, block: () -> T): T = coroutineScope {
        val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
        try { withContext(Dispatchers.IO) { block() } } finally { watcher.cancel() }
    }

    private suspend fun <T> retrying(gate: NetGate, attempts: Int = 8, block: suspend () -> T): T {
        var last: Exception? = null
        var a = 0
        while (a < attempts) {
            gate.await()
            try {
                return block()
            } catch (e: CancellationException) { throw e
            } catch (e: ExpiredException) { throw e
            } catch (e: Exception) {
                last = e
                if (gate.allowed()) { a++; delay(minOf(600L * (1L shl a), 8000L)) }   // offline failures don't count
            }
        }
        throw last ?: IOException("Download failed")
    }

    /**
     * Downloads (or finishes downloading) one episode into [dir]. Safe to call again after any interruption.
     * Returns once everything is in the cache; the result tells [assemble] how to read it.
     */
    suspend fun fetchEpisode(
        seriesId: String, ep: KyotoEpisode, lang: String, ordinal: Int, height: Int,
        dir: File, connections: Int, gate: NetGate,
        onFrac: (Float) -> Unit, onBytes: (Long) -> Unit
    ): EpMeta {
        dir.mkdirs()
        metaOf(dir)?.let { if (it.complete) { onFrac(1f); return it } }
        var expired = 0
        var soft = 0
        while (true) {
            gate.await()
            try {
                val r = resolve(seriesId, ep, lang, ordinal, height)
                val plan = prepare(r, height)
                return when (plan) {
                    is Plan.Hls -> fetchHls(plan, r, dir, connections, gate, onFrac, onBytes)
                    is Plan.Direct -> fetchDirect(plan, r, dir, connections, gate, onFrac, onBytes)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ExpiredException) {
                // signed links time out on long, slow downloads: ask the server for fresh ones and carry on
                if (++expired > 4) throw IOException("The server keeps rejecting the download link", e)
                DebugLog.d("Download", "link expired, refreshing ($expired)")
            } catch (e: Exception) {
                if (!gate.allowed()) continue
                if (++soft > 6) throw e
                DebugLog.e("Download", "episode attempt $soft failed", e)
                delay(minOf(1500L * soft, 10000L))
            }
        }
    }

    private suspend fun fetchHls(
        plan: Plan.Hls, r: Resolved, dir: File, maxConn: Int, gate: NetGate,
        onFrac: (Float) -> Unit, onBytes: (Long) -> Unit
    ): EpMeta {
        val total = plan.segments.size
        val meta = EpMeta("hls", total.toLong(), plan.ext, plan.initUrl != null, false)
        val old = metaOf(dir)
        if (old == null || old.kind != "hls" || old.count != meta.count || old.ext != meta.ext) wipeExceptMeta(dir)
        writeMeta(dir, meta)
        dir.listFiles()?.filter { it.name.endsWith(".tmp") && !it.name.startsWith("meta.json") }?.forEach { it.delete() }

        val initUrl = plan.initUrl
        val initFile = File(dir, "init.seg")
        if (initUrl != null && !initFile.exists()) {
            retrying(gate) { streamToFile(initUrl, r.headers, initFile, null, onBytes, null) }
        }

        val have = AtomicInteger(0)
        val pending = ArrayList<Int>()
        for (i in 0 until total) if (segFile(dir, i).exists()) have.incrementAndGet() else pending.add(i)
        onFrac(have.get().toFloat() / total)
        if (pending.isNotEmpty()) {
            val keys = ConcurrentHashMap<String, ByteArray>()
            runPool(pending, maxConn, gate) { i ->
                downloadSeg(plan.segments[i], r, keys, segFile(dir, i), onBytes)
                onFrac(have.incrementAndGet().toFloat() / total)
            }
        }
        meta.complete = true
        writeMeta(dir, meta)
        return meta
    }

    private suspend fun fetchDirect(
        plan: Plan.Direct, r: Resolved, dir: File, maxConn: Int, gate: NetGate,
        onFrac: (Float) -> Unit, onBytes: (Long) -> Unit
    ): EpMeta {
        val total = withContext(Dispatchers.IO) { probeSize(plan.url, r.headers) }
        val finalFile = File(dir, "media.${plan.ext}")
        val old = metaOf(dir)

        if (total <= 0) {
            // The server can't serve byte ranges: one plain stream, and no mid-file resume for this one.
            wipeExceptMeta(dir)
            writeMeta(dir, EpMeta("direct", -1, plan.ext, false, false))
            retrying(gate, 6) { streamToFile(plan.url, r.headers, finalFile, onFrac, onBytes, null) }
            val m = EpMeta("file", finalFile.length(), plan.ext, false, true)
            writeMeta(dir, m)
            return m
        }

        if (old == null || old.kind != "direct" || old.count != total || old.ext != plan.ext) wipeExceptMeta(dir)
        writeMeta(dir, EpMeta("direct", total, plan.ext, false, false))
        val part = File(dir, "media.part")
        val stateFile = File(dir, "media.state")
        val blocks = ((total + BLOCK - 1) / BLOCK).toInt()
        val bits: BitSet = try { BitSet.valueOf(stateFile.readBytes()) } catch (_: Exception) { BitSet() }
        val lock = Any()
        val raf = RandomAccessFile(part, "rw")
        try {
            if (raf.length() != total) { raf.setLength(total); bits.clear() }
            val ch = raf.channel
            val doneBytes = AtomicLong(0)
            for (i in 0 until blocks) if (bits.get(i)) doneBytes.addAndGet(blockLen(i, total))
            onFrac(doneBytes.get().toFloat() / total)
            val pending = (0 until blocks).filter { !bits.get(it) }
            var sinceSave = 0
            try {
                runPool(pending, maxConn, gate) { i ->
                    var got = 0L
                    try {
                        downloadRange(plan.url, r.headers, i * BLOCK, blockLen(i, total), ch) { c ->
                            got += c
                            onBytes(c)
                            onFrac(doneBytes.addAndGet(c).toFloat() / total)
                        }
                    } catch (e: Exception) {
                        doneBytes.addAndGet(-got)
                        throw e
                    }
                    synchronized(lock) {
                        bits.set(i)
                        sinceSave++
                        if (sinceSave >= 4) {
                            sinceSave = 0
                            runCatching { stateFile.writeBytes(bits.toByteArray()) }
                        }
                        Unit
                    }
                }
            } finally {
                synchronized(lock) { runCatching { stateFile.writeBytes(bits.toByteArray()) } }
            }
        } finally {
            runCatching { raf.close() }
        }
        finalFile.delete()
        if (!part.renameTo(finalFile)) throw IOException("Cannot finalize file")
        stateFile.delete()
        val m = EpMeta("file", total, plan.ext, false, true)
        writeMeta(dir, m)
        return m
    }

    private fun blockLen(i: Int, total: Long): Long = minOf(BLOCK, total - i * BLOCK)

    /**
     * Several connections at once, with the count adapting to the line: failures halve it, a streak of
     * successes grows it back. A failed piece is requeued with back-off; when the network is simply gone,
     * workers sleep in [NetGate.await] instead of burning retries, and resume by themselves.
     */
    private suspend fun runPool(items: List<Int>, maxConn: Int, gate: NetGate, work: suspend (Int) -> Unit) = coroutineScope {
        val queue = ConcurrentLinkedQueue(items)
        val attempts = ConcurrentHashMap<Int, Int>()
        val limit = AtomicInteger(maxConn)
        val active = AtomicInteger(0)
        val streak = AtomicInteger(0)
        repeat(maxConn) {
            launch(Dispatchers.IO) {
                while (true) {
                    ensureActive()
                    if (!gate.allowed()) gate.await()
                    if (active.get() >= limit.get()) {
                        if (queue.isEmpty()) break
                        delay(250)
                        continue
                    }
                    val item = queue.poll() ?: break
                    active.incrementAndGet()
                    try {
                        work(item)
                        if (streak.incrementAndGet() >= 5) {
                            streak.set(0)
                            limit.set(minOf(maxConn, limit.get() + 1))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ExpiredException) {
                        throw e
                    } catch (e: Exception) {
                        streak.set(0)
                        limit.set(maxOf(1, limit.get() / 2))
                        queue.add(item)
                        if (gate.allowed()) {
                            val a = (attempts[item] ?: 0) + 1
                            attempts[item] = a
                            if (a >= 12) throw IOException("Giving up on part $item after $a tries: ${e.message}", e)
                            delay(minOf(500L * (1L shl minOf(a, 4)), 8000L))
                        }
                    } finally {
                        active.decrementAndGet()
                    }
                }
            }
        }
    }

    private suspend fun downloadSeg(
        s: Seg, r: Resolved, keys: ConcurrentHashMap<String, ByteArray>, dest: File, onBytes: (Long) -> Unit
    ) {
        var cipher: Cipher? = null
        val k = s.keyUri
        if (k != null) {
            val key = keys[k] ?: fetchBytes(k, r.headers).also { keys[k] = it }
            cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(s.iv ?: ivFromSeq(s.seq)))
            }
        }
        streamToFile(s.url, r.headers, dest, null, onBytes, cipher)
    }

    /** Streams a URL to [dest] via a .tmp file, so a half-written file can never be mistaken for a finished one. */
    private suspend fun streamToFile(
        url: String, headers: Map<String, String>, dest: File,
        onFrac: ((Float) -> Unit)?, onBytes: (Long) -> Unit, cipher: Cipher?
    ) {
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        val call = http.newCall(request(url, headers))
        withCall(call) {
            call.execute().use { resp ->
                checkCode(resp.code)
                val body = resp.body ?: throw IOException("Empty response")
                val len = body.contentLength()
                var done = 0L
                val raw = body.byteStream()
                val input = if (cipher != null) CipherInputStream(raw, cipher) else raw
                tmp.outputStream().buffered(64 * 1024).use { out ->
                    input.use { inp ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            onBytes(n.toLong())
                            if (len > 0) onFrac?.invoke(done.toFloat() / len)
                        }
                    }
                }
            }
        }
        dest.delete()
        if (!tmp.renameTo(dest)) throw IOException("Cannot finalize file")
    }

    private suspend fun downloadRange(
        url: String, headers: Map<String, String>, start: Long, len: Long, ch: java.nio.channels.FileChannel,
        onChunk: (Long) -> Unit
    ) {
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }
            .header("Range", "bytes=$start-${start + len - 1}").build()
        val call = http.newCall(req)
        withCall(call) {
            call.execute().use { resp ->
                checkCode(resp.code)
                if (resp.code != 206) throw IOException("Server ignored the range request (HTTP ${resp.code})")
                val body = resp.body ?: throw IOException("Empty response")
                val buf = ByteArray(32 * 1024)
                var pos = start
                val end = start + len
                body.byteStream().use { input ->
                    while (pos < end) {
                        val n = input.read(buf, 0, minOf(buf.size.toLong(), end - pos).toInt())
                        if (n < 0) throw IOException("Connection closed early")
                        val bb = ByteBuffer.wrap(buf, 0, n)
                        var p = pos
                        while (bb.hasRemaining()) p += ch.write(bb, p)
                        pos += n
                        onChunk(n.toLong())
                    }
                }
            }
        }
    }

    /** Total size if the server supports byte ranges, otherwise -1. Network errors propagate so the caller retries. */
    private fun probeSize(url: String, headers: Map<String, String>): Long {
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }
            .header("Range", "bytes=0-0").build()
        return http.newCall(req).execute().use { resp ->
            checkCode(resp.code)
            if (resp.code != 206) {
                -1L
            } else {
                val cr = resp.header("Content-Range")
                cr?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L
            }
        }
    }

    private suspend fun fetchBytes(url: String, headers: Map<String, String>): ByteArray {
        val call = http.newCall(request(url, headers))
        return withCall(call) {
            call.execute().use {
                checkCode(it.code)
                it.body?.bytes() ?: throw IOException("Empty response")
            }
        }
    }

    // ---- reading the cache back out

    /** Writes the cached episode to [out] (does not close it). Blocking: call from an IO thread. */
    fun assemble(meta: EpMeta, dir: File, out: OutputStream, onFrac: (Float) -> Unit = {}) {
        val buf = ByteArray(128 * 1024)
        fun copy(f: File) {
            f.inputStream().use { inp ->
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
        }
        if (meta.kind == "file") {
            copy(File(dir, "media.${meta.ext}"))
            onFrac(1f)
            return
        }
        if (meta.hasInit) copy(File(dir, "init.seg"))
        val n = meta.count.toInt()
        for (i in 0 until n) {
            copy(segFile(dir, i))
            onFrac((i + 1f) / n)
        }
    }

    /** Joins an HLS episode's segments into one cached media file (used for ZIP jobs) and frees the segments. */
    fun packToFile(meta: EpMeta, dir: File): EpMeta {
        if (meta.kind == "file") return meta
        val tmp = File(dir, "media.pack")
        val dest = File(dir, "media.${meta.ext}")
        tmp.outputStream().buffered(256 * 1024).use { assemble(meta, dir, it) }
        dest.delete()
        if (!tmp.renameTo(dest)) throw IOException("Cannot finalize file")
        dir.listFiles()?.filter { it.name.endsWith(".seg") }?.forEach { it.delete() }
        val m = EpMeta("file", dest.length(), meta.ext, false, true)
        writeMeta(dir, m)
        return m
    }

    fun mediaFile(meta: EpMeta, dir: File) = File(dir, "media.${meta.ext}")

    private fun request(url: String, headers: Map<String, String>): Request =
        Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()

    private fun bytes(url: String, headers: Map<String, String>): ByteArray =
        http.newCall(request(url, headers)).execute().use {
            checkCode(it.code)
            it.body?.bytes() ?: throw IOException("Empty response")
        }

    private fun fetchText(url: String, headers: Map<String, String>): String = String(bytes(url, headers), Charsets.UTF_8)

    private fun resolveUrl(base: String, ref: String): String =
        try { URI(base).resolve(ref.trim()).toString() } catch (_: Exception) { ref.trim() }

    private fun attrs(s: String): Map<String, String> =
        Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)").findAll(s).associate { it.groupValues[1] to it.groupValues[2].trim('"') }

    private fun hexToBytes(h: String): ByteArray {
        val s = h.removePrefix("0x").removePrefix("0X").padStart(32, '0')
        return ByteArray(16) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    private fun ivFromSeq(seq: Long): ByteArray {
        val iv = ByteArray(16)
        for (i in 0 until 8) iv[15 - i] = ((seq shr (8 * i)) and 0xff).toByte()
        return iv
    }

    private fun extOf(url: String): String {
        val e = url.substringBefore('?').substringAfterLast('.', "mp4").lowercase()
        return if (e.length in 2..4 && e.all { it.isLetterOrDigit() }) e else "mp4"
    }
}
