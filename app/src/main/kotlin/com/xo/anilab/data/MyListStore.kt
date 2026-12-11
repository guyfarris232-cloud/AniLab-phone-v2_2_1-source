package com.xo.anilab.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Saved titles. Posters are remembered so the My List screen can paint instantly. */
class MyListStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mylist", Context.MODE_PRIVATE)

    fun ids(): List<Int> =
        prefs.getString("ids", "").orEmpty().split(",").mapNotNull { it.trim().toIntOrNull() }

    fun contains(id: Int) = ids().contains(id)

    /** Returns true when the title is now in the list. */
    fun toggle(id: Int, poster: String = ""): Boolean {
        val current = ids().toMutableList()
        val added = if (current.contains(id)) {
            current.remove(id); false
        } else {
            current.add(0, id); true
        }
        prefs.edit().putString("ids", current.joinToString(",")).apply()
        if (added) remember(id, poster)
        return added
    }

    private fun posters(): JSONObject = try {
        JSONObject(prefs.getString("posters", "{}").orEmpty())
    } catch (_: Exception) {
        JSONObject()
    }

    fun remember(id: Int, poster: String) {
        if (poster.isEmpty()) return
        val p = posters()
        p.put(id.toString(), poster)
        prefs.edit().putString("posters", p.toString()).apply()
    }

    fun posts(): List<Post> {
        val p = posters()
        return ids().map { Post(it, p.optString(it.toString(), ""), "") }
    }

    fun missing(): List<Int> {
        val p = posters()
        return ids().filter { p.optString(it.toString(), "").isEmpty() }
    }
}

data class Watched(val id: Int, val poster: String, val title: String, val genres: String, val t: Long)

/** Titles the user pressed Play on (newest first). Drives Continue Watching and For You. */
class HistoryStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("history", Context.MODE_PRIVATE)

    fun all(): List<Watched> {
        val arr = try {
            JSONArray(prefs.getString("items", "[]").orEmpty())
        } catch (_: Exception) {
            JSONArray()
        }
        val out = ArrayList<Watched>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(Watched(o.optInt("id"), o.optString("poster"), o.optString("title"), o.optString("genres"), o.optLong("t")))
        }
        return out
    }

    private fun save(list: List<Watched>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("poster", it.poster).put("title", it.title)
                .put("genres", it.genres).put("t", it.t))
        }
        prefs.edit().putString("items", arr.toString()).apply()
    }

    fun record(w: Watched) {
        val list = all().filter { it.id != w.id }.toMutableList()
        list.add(0, w)
        save(list.take(40))
    }

    fun remove(id: Int) = save(all().filter { it.id != id })
}

/** [lang] is "sub" / "dub", [ordinal] is 0 for server #1, 1 for server #2 ... [height] is -1 when never chosen, 0 = Auto. */
data class ResumePoint(val epId: String, val posMs: Long, val lang: String? = null, val ordinal: Int = 0, val height: Int = -1)

/** Per title: last episode + position, plus the server (dub/sub #n) and quality last used. Drives Continue Watching. */
class ResumeStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("resume", Context.MODE_PRIVATE)

    fun get(seriesId: String): ResumePoint? {
        val ep = prefs.getString("ep_$seriesId", null)
        val lang = prefs.getString("lang_$seriesId", null)
        val height = prefs.getInt("height_$seriesId", -1)
        if (ep == null && lang == null && height < 0) return null
        return ResumePoint(ep.orEmpty(), prefs.getLong("pos_$seriesId", 0L), lang, prefs.getInt("ord_$seriesId", 0), height)
    }

    /** Pass [lang] = null to keep whichever server was remembered before. */
    fun put(seriesId: String, epId: String, posMs: Long, lang: String? = null, ordinal: Int = 0) {
        val e = prefs.edit().putString("ep_$seriesId", epId).putLong("pos_$seriesId", posMs)
        if (!lang.isNullOrBlank()) e.putString("lang_$seriesId", lang).putInt("ord_$seriesId", ordinal)
        e.apply()
    }

    fun putServer(seriesId: String, lang: String, ordinal: Int) {
        if (lang.isBlank()) return
        prefs.edit().putString("lang_$seriesId", lang).putInt("ord_$seriesId", ordinal).apply()
    }

    fun putHeight(seriesId: String, height: Int) {
        prefs.edit().putInt("height_$seriesId", height).apply()
    }
}

/** Player defaults chosen in Settings. Used whenever a title has no remembered server of its own. */
class PlayerPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("player_prefs", Context.MODE_PRIVATE)

    var defaultLang: String
        get() = prefs.getString("def_lang", "dub") ?: "dub"
        set(v) { prefs.edit().putString("def_lang", v).apply() }

    /** 0 = server #1, 1 = server #2 */
    var defaultOrdinal: Int
        get() = prefs.getInt("def_ord", 1)
        set(v) { prefs.edit().putInt("def_ord", v).apply() }

    /** 0 = Auto, otherwise e.g. 360 */
    var defaultHeight: Int
        get() = prefs.getInt("def_height", 360)
        set(v) { prefs.edit().putInt("def_height", v).apply() }

    fun serverLabel(): String =
        "${defaultLang.replaceFirstChar { it.uppercase() }}  •  Server ${defaultOrdinal + 1}"

    fun qualityLabel(): String = if (defaultHeight == 0) "Auto" else "${defaultHeight}p"
}
