package com.xo.anilab.data.kyoto

import android.os.Build
import android.util.Base64
import okhttp3.Interceptor
import okhttp3.Response
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Reproduced from decompiled com.kyotoplayer.security.NativeSigner + w8 interceptor.
 *
 * Native lib (libkyoto.so) derives an HMAC key at runtime as:
 *   keyA = XOR-decode(embedded 32 bytes)
 *   keyB_material = SHA256(signer certificate DER from APK signing block)
 *   derived = HMAC-SHA256(keyA, keyB_material)
 * Then signs canonical request string with HMAC-SHA256(derived, canonical) -> hex lowercase.
 */
object KyotoSigner {
    // Embedded key bytes from libkyoto.so (0xaf56), XOR-decoded with (i*73 + 41)
    private val KEY_A: ByteArray = byteArrayOf(
        0x91.toByte(), 0x83.toByte(), 0x91.toByte(), 0x83.toByte(), 0xE0.toByte(), 0xD9.toByte(), 0xAC.toByte(), 0x19,
        0x75, 0xD6.toByte(), 0x2C, 0xC3.toByte(), 0xF2.toByte(), 0x50, 0x93.toByte(), 0x5A,
        0x63, 0x0C, 0xDC.toByte(), 0xA8.toByte(), 0xE7.toByte(), 0x11, 0xFD.toByte(), 0xD9.toByte(),
        0x59, 0x19, 0xB6.toByte(), 0x36, 0xAA.toByte(), 0x45, 0x44, 0xED.toByte()
    )

    // SHA-256 of original KYOTO APK signer certificate (from APK signing block v2/v3)
    private val CERT_SHA256: ByteArray = hexToBytes("482a900b2906766b2e8d3cf19fcf6d06d0b6c9569cb6305c9c43200a8e20979e")

    private val DERIVED_KEY: ByteArray by lazy {
        hmacSha256(KEY_A, CERT_SHA256)
    }

    private val random = SecureRandom()
    private val serverOffsetSeconds = AtomicLong(0L)

    fun sign(canonical: String): String {
        return hmacSha256(DERIVED_KEY, canonical.toByteArray(Charsets.UTF_8)).toHex()
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    private fun ByteArray.toHex(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) {
            val i = b.toInt() and 0xff
            if (i < 16) sb.append('0')
            sb.append(i.toString(16))
        }
        return sb.toString()
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        var i = 0
        while (i < hex.length) {
            out[i / 2] = ((Character.digit(hex[i], 16) shl 4) + Character.digit(hex[i + 1], 16)).toByte()
            i += 2
        }
        return out
    }

    private fun nonce(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            .trimEnd('=')
    }

    fun canonical(method: String, path: String, bodyHashHex: String, ts: Long, nonce: String): String {
        // Matches w8.smali: [METHOD_UPPER, encodedPath, bodySha256Hex, tsString, nonce, "135"] joined by "\n"
        return listOf(
            method.uppercase(Locale.US),
            path,
            bodyHashHex,
            ts.toString(),
            nonce,
            "135"
        ).joinToString("\n")
    }

    fun nowTs(): Long = (System.currentTimeMillis() / 1000L) + serverOffsetSeconds.get()

    fun updateOffsetFromDateHeader(dateHeader: String?) {
        if (dateHeader.isNullOrBlank()) return
        try {
            val serverMs = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("GMT")
                isLenient = false
            }.parse(dateHeader)?.time ?: return
            val serverSec = serverMs / 1000L
            val localSec = System.currentTimeMillis() / 1000L
            serverOffsetSeconds.set(serverSec - localSec)
        } catch (_: Exception) {
        }
    }

    class InterceptorImpl : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val original = chain.request()
            val url = original.url
            // Only sign requests to Kyoto API host
            if (!url.host.contains("kyotoplayer.com")) return chain.proceed(original)

            val baseBuilder = original.newBuilder()
                .header("Accept", "application/json")
                .header("os-version", Build.VERSION.SDK_INT.toString())
                .header("app-id", "com.kyotoplayer")
                .header("app-version", "135")
                .header("device-model", Build.MODEL ?: "Android")

            val path = url.encodedPath
            if (path == "/update") {
                return chain.proceed(baseBuilder.build())
            }

            fun signedRequest(ts: Long): okhttp3.Request {
                val bodyBytes = original.body?.let { body ->
                    val buf = okio.Buffer()
                    body.writeTo(buf)
                    buf.readByteArray()
                } ?: ByteArray(0)
                val bodyHash = sha256(bodyBytes).toHex()
                val n = nonce()
                val canon = canonical(original.method, path, bodyHash, ts, n)
                val sig = sign(canon)
                return baseBuilder
                    .header("X-Kyoto-Ts", ts.toString())
                    .header("X-Kyoto-Nonce", n)
                    .header("X-Kyoto-Sig", sig)
                    .build()
            }

            val ts1 = nowTs()
            val req1 = signedRequest(ts1)
            val resp1 = chain.proceed(req1)
            updateOffsetFromDateHeader(resp1.header("Date"))

            // Retry once on 401 if clock offset changed significantly (matches w8.smali behavior)
            if (resp1.code == 401) {
                val ts2 = nowTs()
                if (kotlin.math.abs(ts2 - ts1) >= 2) {
                    resp1.close()
                    return chain.proceed(signedRequest(ts2))
                }
            }
            return resp1
        }
    }
}
