package com.xo.anilab.data.kyoto

import com.xo.anilab.ui.DebugLog

class KyotoRepository(private val api: KyotoApi = KyotoClient.api) {

    suspend fun getEpisodes(seriesId: String, token: String? = null): List<KyotoEpisode> {
        DebugLog.d("KyotoRepo", "getEpisodes seriesId=$seriesId tokenPresent=${!token.isNullOrBlank()}")
        return runCatching {
            api.getEpisodesPost(seriesId, token).list().also {
                DebugLog.d("KyotoRepo", "getEpisodes POST ok count=${it.size}")
            }
        }.getOrElse { e1 ->
            DebugLog.e("KyotoRepo", "getEpisodes POST failed, trying GET", e1)
            api.getEpisodes(seriesId, token).list().also {
                DebugLog.d("KyotoRepo", "getEpisodes GET ok count=${it.size}")
            }
        }
    }

    suspend fun getServers(seriesId: String, episodeId: String): List<KyotoServer> {
        DebugLog.d("KyotoRepo", "getServers seriesId=$seriesId episodeId=$episodeId")
        return runCatching {
            api.getServersPost(seriesId, episodeId).list().also {
                DebugLog.d("KyotoRepo", "getServers POST ok count=${it.size}")
            }
        }.getOrElse { e1 ->
            DebugLog.e("KyotoRepo", "getServers POST failed, trying GET", e1)
            api.getServers(seriesId, episodeId).list().also {
                DebugLog.d("KyotoRepo", "getServers GET ok count=${it.size}")
            }
        }
    }

    suspend fun getStream(seriesId: String, serverId: String): StreamResponse {
        DebugLog.d("KyotoRepo", "getStream seriesId=$seriesId serverId=$serverId")
        return runCatching {
            api.getStreamPost(seriesId, serverId).also {
                DebugLog.d("KyotoRepo", "getStream POST ok url=${it.bestUrl()}")
            }
        }.getOrElse { e1 ->
            DebugLog.e("KyotoRepo", "getStream POST failed, trying GET", e1)
            api.getStream(seriesId, serverId).also {
                DebugLog.d("KyotoRepo", "getStream GET ok url=${it.bestUrl()}")
            }
        }
    }

    fun pickServer(servers: List<KyotoServer>): KyotoServer? {
        if (servers.isEmpty()) return null
        val byLang = servers.groupBy { it.lang.lowercase() }
        val picked = byLang["sub"]?.firstOrNull()
            ?: byLang["softsub"]?.firstOrNull()
            ?: byLang["dub"]?.firstOrNull()
            ?: byLang["raw"]?.firstOrNull()
            ?: servers.firstOrNull()
        DebugLog.d("KyotoRepo", "pickServer picked=${picked?.name}/${picked?.lang}/${picked?.id} from ${servers.size} servers")
        return picked
    }
}
