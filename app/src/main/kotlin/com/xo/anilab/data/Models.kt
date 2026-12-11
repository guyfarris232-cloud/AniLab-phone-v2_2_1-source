package com.xo.anilab.data

import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.str(key: String): String =
    if (isNull(key)) "" else optString(key, "")

private fun <T> JSONArray?.mapObjects(block: (JSONObject) -> T): List<T> {
    if (this == null) return emptyList()
    val out = ArrayList<T>(length())
    for (i in 0 until length()) {
        val o = optJSONObject(i) ?: continue
        out.add(block(o))
    }
    return out
}

data class Post(val id: Int, val poster: String, val age: String) {
    companion object {
        fun from(o: JSONObject) = Post(o.optInt("id"), o.str("poster"), o.str("age"))
    }
}

data class Category(val id: Int, val name: String) {
    companion object {
        fun from(o: JSONObject) = Category(o.optInt("id"), o.str("name"))
    }
}

data class Season(val id: Int, val title: String, val poster: String) {
    companion object {
        fun from(o: JSONObject) = Season(o.optInt("id"), o.str("title"), o.str("poster"))
    }
}

data class Featured(
    val id: Int,
    val title: String,
    val poster: String,
    val genres: String,
    val premiered: String,
    val runtime: String,
    val rating: String,
    val age: String,
    val status: String,
    val type: String
) {
    companion object {
        fun from(o: JSONObject) = Featured(
            o.optInt("id"), o.str("title"), o.str("poster"), o.str("genres"),
            o.str("premiered"), o.str("runtime"), o.str("rating"), o.str("age"),
            o.str("status"), o.str("type")
        )
    }
}

data class Section(val name: String, val posts: List<Post>) {
    companion object {
        fun from(o: JSONObject) = Section(o.str("name"), o.optJSONArray("posts").mapObjects { Post.from(it) })
    }
}

data class HomeData(val featured: Featured?, val sections: List<Section>)

data class PlayerConfig(
    val packageName: String,
    val activityName: String,
    val downloadUrl: String,
    val playerName: String,
    val playerDesc: String,
    val playerIcon: String
) {
    companion object {
        fun from(o: JSONObject) = PlayerConfig(
            o.str("packageName"), o.str("activityName"), o.str("downloadUrl"),
            o.str("playerName"), o.str("playerDesc"), o.str("playerIcon")
        )
    }
}

data class PostDetail(
    val id: Int,
    val title: String,
    val poster: String,
    val overview: String,
    val genres: String,
    val premiered: String,
    val runtime: String,
    val rating: String,
    val age: String,
    val status: String,
    val type: String,
    val score: Double?,
    val share: String,
    val playerConfig: PlayerConfig?,
    val seasons: List<Season>,
    val related: List<Post>,
    val similar: List<Post>
) {
    companion object {
        fun from(o: JSONObject) = PostDetail(
            id = o.optInt("id"),
            title = o.str("title"),
            poster = o.str("poster"),
            overview = o.str("overview"),
            genres = o.str("genres"),
            premiered = o.str("premiered"),
            runtime = o.str("runtime"),
            rating = o.str("rating"),
            age = o.str("age"),
            status = o.str("status"),
            type = o.str("type"),
            score = if (o.isNull("score")) null else o.optDouble("score"),
            share = o.str("share"),
            playerConfig = o.optJSONObject("playerConfig")?.let { PlayerConfig.from(it) },
            seasons = o.optJSONArray("seasons").mapObjects { Season.from(it) },
            related = o.optJSONArray("related").mapObjects { Post.from(it) },
            similar = o.optJSONArray("similar").mapObjects { Post.from(it) }
        )
    }
}

data class AppMessage(
    val id: String,
    val title: String,
    val message: String,
    val action: String,
    val url: String,
    val force: Boolean
) {
    companion object {
        fun from(o: JSONObject) = AppMessage(
            o.str("id"), o.str("title"), o.str("message"), o.str("action"),
            o.str("url"), o.optBoolean("force")
        )
    }
}

fun parseHome(o: JSONObject) = HomeData(
    featured = o.optJSONObject("featured")?.let { Featured.from(it) },
    sections = o.optJSONArray("sections").mapObjects { Section.from(it) }
)

fun parsePosts(o: JSONObject): List<Post> = o.optJSONArray("posts").mapObjects { Post.from(it) }

fun parseCategories(o: JSONObject): List<Category> = o.optJSONArray("categories").mapObjects { Category.from(it) }

fun parseMessages(o: JSONObject): List<AppMessage> = o.optJSONArray("messages").mapObjects { AppMessage.from(it) }
