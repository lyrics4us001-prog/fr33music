package com.fr33music.core.extractor

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class NewPipeDownloader(
    val okHttpClient: OkHttpClient = defaultClient()
) : Downloader() {

    fun setCookie(key: String, value: String) {
        sharedCookieStore[key] = value
    }

    fun getCookie(key: String): String? = sharedCookieStore[key]

    fun getAllCookies(): Map<String, String> = sharedCookieStore

    override fun execute(request: Request): Response {
        val url = request.url()
        val method = request.httpMethod()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        var body: RequestBody? = null
        if (dataToSend != null) {
            val contentType = headers["Content-Type"]?.firstOrNull()
            body = dataToSend.toRequestBody(contentType?.toMediaTypeOrNull())
        } else if (method.equals("POST", ignoreCase = true) || method.equals("PUT", ignoreCase = true)) {
            body = ByteArray(0).toRequestBody(null)
        }

        val requestBuilder = okhttp3.Request.Builder()
            .url(url)
            .method(method, body)

        var hasUserAgent = false
        var hasCookie = false
        for ((name, values) in headers) {
            if (name.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
            if (name.equals("Cookie", ignoreCase = true)) hasCookie = true
            for (value in values) {
                requestBuilder.addHeader(name, value)
            }
        }

        if (!hasUserAgent) {
            requestBuilder.addHeader("User-Agent", USER_AGENT)
        }

        if (sharedCookieStore.isNotEmpty() && !hasCookie) {
            val cookieHeader = sharedCookieStore.entries.joinToString("; ") { "${it.key}=${it.value}" }
            requestBuilder.addHeader("Cookie", cookieHeader)
        }

        return okHttpClient.newCall(requestBuilder.build()).execute().use { okResponse ->
            val responseBodyBytes = okResponse.body?.bytes() ?: ByteArray(0)
            val responseBodyString = responseBodyBytes.decodeToString()
            val responseHeaders = okResponse.headers.toMultimap()

            // Capture any set-cookie headers safely
            val setCookieHeaders = okResponse.headers("Set-Cookie")
            for (cookie in setCookieHeaders) {
                try {
                    val firstPart = cookie.split(";").firstOrNull() ?: continue
                    val eqIdx = firstPart.indexOf('=')
                    if (eqIdx > 0) {
                        val name = firstPart.substring(0, eqIdx).trim()
                        val value = firstPart.substring(eqIdx + 1).trim()
                        if (name.isNotEmpty()) {
                            setCookie(name, value)
                        }
                    }
                } catch (_: Exception) {
                    // Ignorar cookies malformadas
                }
            }

            Response(
                okResponse.code,
                okResponse.message,
                responseHeaders,
                responseBodyString,
                okResponse.request.url.toString()
            )
        }
    }

    companion object {
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        const val REFERER_YOUTUBE = "https://www.youtube.com/"
        private val sharedCookieStore = ConcurrentHashMap<String, String>()

        fun defaultClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }
}
