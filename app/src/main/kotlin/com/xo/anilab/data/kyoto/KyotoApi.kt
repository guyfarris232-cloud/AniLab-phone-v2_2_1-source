package com.xo.anilab.data.kyoto

import retrofit2.http.*

interface KyotoApi {
    @GET("episodes")
    suspend fun getEpisodes(@Query("id") id: String, @Query("token") token: String? = null): EpisodesResponse

    @FormUrlEncoded
    @POST("episodes")
    suspend fun getEpisodesPost(@Field("id") id: String, @Field("token") token: String? = null): EpisodesResponse

    @GET("servers")
    suspend fun getServers(@Query("id") id: String, @Query("episode") episode: String): ServersResponse

    @FormUrlEncoded
    @POST("servers")
    suspend fun getServersPost(@Field("id") id: String, @Field("episode") episode: String): ServersResponse

    @GET("stream")
    suspend fun getStream(@Query("id") id: String, @Query("server") server: String): StreamResponse

    @FormUrlEncoded
    @POST("stream")
    suspend fun getStreamPost(@Field("id") id: String, @Field("server") server: String): StreamResponse
}
