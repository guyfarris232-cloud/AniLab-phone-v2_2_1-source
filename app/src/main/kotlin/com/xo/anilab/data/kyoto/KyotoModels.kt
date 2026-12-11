package com.xo.anilab.data.kyoto

import com.google.gson.annotations.SerializedName

data class KyotoEpisode(
    val id: String = "",
    val name: String = "",
    val number: String = "",
    val filler: Boolean = false,
    val servers: List<KyotoServer>? = null
)

data class KyotoServer(
    @SerializedName(value = "id", alternate = ["server_id", "serverId", "sid", "key", "slug", "value"])
    val rawId: String? = null,
    val lang: String = "",
    val name: String = ""
) {
    /** Never blank, so two servers can't collapse into one. */
    val id: String get() = rawId?.takeIf { it.isNotBlank() } ?: name
}

data class EpisodesResponse(
    val data: List<KyotoEpisode>? = null,
    val episodes: List<KyotoEpisode>? = null,
    val items: List<KyotoEpisode>? = null,
    @SerializedName("list") val listField: List<KyotoEpisode>? = null
) {
    fun list(): List<KyotoEpisode> = data ?: episodes ?: items ?: listField ?: emptyList()
}

data class ServersResponse(
    val data: List<KyotoServer>? = null,
    val servers: List<KyotoServer>? = null,
    val items: List<KyotoServer>? = null,
    @SerializedName("list") val listField: List<KyotoServer>? = null
) {
    fun list(): List<KyotoServer> = data ?: servers ?: items ?: listField ?: emptyList()
}

data class StreamResponse(
    val url: String? = null,
    val stream: String? = null,
    @SerializedName("stream_url") val streamUrl: String? = null,
    val link: String? = null,
    val file: String? = null,
    val sources: List<StreamSource>? = null,
    val headers: Map<String, String>? = null,
    val subtitles: List<TrackItem>? = null,
    val tracks: List<TrackItem>? = null
) {
    fun bestUrl(): String? = url ?: stream ?: streamUrl ?: link ?: file ?: sources?.firstOrNull()?.url
}

data class StreamSource(
    val url: String? = null,
    val quality: String? = null,
    val label: String? = null,
    val type: String? = null
)

data class TrackItem(
    val url: String? = null,
    val file: String? = null,
    val label: String? = null,
    val lang: String? = null
) {
    fun resolvedUrl(): String? = url ?: file
    fun displayLabel(): String = label ?: lang ?: "Subtitle"
}
