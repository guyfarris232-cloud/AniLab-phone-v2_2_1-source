package com.xo.anilab.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * API client with stale-while-revalidate support:
 *  - every successful GET is stored (memory + disk)
 *  - xxxCached() returns the last stored response instantly so screens can paint before the network answers
 */
object Api {
    private const val BASE = "https://anilab2.amdapi.click/api/"

    private lateinit var client: OkHttpClient
    private lateinit var cacheDir: File
    private val mem = ConcurrentHashMap<String, String>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var prefetchJob: Job? = null
    private val prefetched: MutableSet<Int> = java.util.Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())

    fun init(ctx: Context) {
        cacheDir = File(ctx.cacheDir, "api").apply { mkdirs() }
        client = OkHttpClient.Builder()
            .cache(Cache(File(ctx.cacheDir, "http"), 20L * 1024 * 1024))
            .dispatcher(Dispatcher().apply { maxRequests = 32; maxRequestsPerHost = 12 })
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    // ---------- cache ----------
    private fun key(u: String): String =
        MessageDigest.getInstance("MD5").digest(u.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun readCache(u: String): String? {
        val k = key(u)
        mem[k]?.let { return it }
        return try {
            val f = File(cacheDir, k)
            if (f.exists()) f.readText().also { mem[k] = it } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun writeCache(u: String, body: String) {
        val k = key(u)
        mem[k] = body
        try {
            File(cacheDir, k).writeText(body)
        } catch (_: Exception) {
        }
    }

    // ---------- plumbing ----------
    private fun url(path: String, vararg params: Pair<String, Any>): String {
        val b = Uri.parse(BASE + path).buildUpon()
        for ((k, v) in params) b.appendQueryParameter(k, v.toString())
        return b.build().toString()
    }

    private suspend fun getJson(path: String, vararg params: Pair<String, Any>): JSONObject {
        val u = url(path, *params)
        return withContext(Dispatchers.IO) {
            client.newCall(Request.Builder().url(u).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                val text = resp.body?.string().orEmpty()
                val o = JSONObject(text)
                writeCache(u, text)
                o
            }
        }
    }

    private suspend fun peekJson(path: String, vararg params: Pair<String, Any>): JSONObject? {
        val u = url(path, *params)
        return withContext(Dispatchers.IO) {
            readCache(u)?.let {
                try {
                    JSONObject(it)
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    // ---------- endpoints ----------
    suspend fun home() = parseHome(getJson("home"))
    suspend fun homeCached() = peekJson("home")?.let { parseHome(it) }

    suspend fun latest(page: Int) = parsePosts(getJson("latest", "page" to page))
    suspend fun latestCached(page: Int) = peekJson("latest", "page" to page)?.let { parsePosts(it) }

    suspend fun categories() = parseCategories(getJson("categories"))
    suspend fun categoriesCached() = peekJson("categories")?.let { parseCategories(it) }

    suspend fun category(id: Int, page: Int) = parsePosts(getJson("category", "id" to id, "page" to page))
    suspend fun categoryCached(id: Int, page: Int) =
        peekJson("category", "id" to id, "page" to page)?.let { parsePosts(it) }

    suspend fun search(query: String, page: Int) = parsePosts(getJson("search", "query" to query, "page" to page))

    suspend fun post(id: Int) = PostDetail.from(getJson("post", "id" to id))
    suspend fun postCached(id: Int) = peekJson("post", "id" to id)?.let { PostDetail.from(it) }

    suspend fun config() = parseMessages(getJson("config"))

    suspend fun myList(ids: List<Int>, page: Int): List<Post> {
        val body = JSONObject().put("ids", JSONArray(ids)).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder().url(url("list", "page" to page)).post(body).build()
        val o = withContext(Dispatchers.IO) {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                JSONObject(resp.body?.string().orEmpty())
            }
        }
        return parsePosts(o)
    }

    /** Warm the cache for a title while the cursor rests on it, so the details page opens instantly. */
    fun prefetchPost(id: Int) {
        if (id < 0 || prefetched.contains(id)) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            delay(350)
            try {
                post(id)
                prefetched.add(id)
            } catch (_: Exception) {
            }
        }
    }
}
