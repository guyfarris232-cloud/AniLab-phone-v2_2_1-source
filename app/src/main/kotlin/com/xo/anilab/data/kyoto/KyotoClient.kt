package com.xo.anilab.data.kyoto

import com.xo.anilab.ui.DebugLog
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object KyotoClient {
    // Discovered from decompiled KYOTO Player (com.kyotoplayer)
    const val BASE_URL = "https://api.kyotoplayer.com/"

    val api: KyotoApi by lazy {
        val logger = HttpLoggingInterceptor { msg -> DebugLog.d("KyotoHTTP", msg) }.apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        val ok = OkHttpClient.Builder()
            .addInterceptor(KyotoSigner.InterceptorImpl())
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", "okhttp/4.12.0")
                    .build()
                DebugLog.d("KyotoReq", "${req.method} ${req.url.encodedPath} qs=${req.url.query ?: ""}")
                try {
                    val resp = chain.proceed(req)
                    DebugLog.d("KyotoResp", "${resp.code} ${req.url.encodedPath} ct=${resp.header("content-type") ?: ""}")
                    resp
                } catch (e: Exception) {
                    DebugLog.e("KyotoResp", "request failed ${req.method} ${req.url.encodedPath}", e)
                    throw e
                }
            }
            .addInterceptor(logger)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(ok)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(KyotoApi::class.java)
    }
}
