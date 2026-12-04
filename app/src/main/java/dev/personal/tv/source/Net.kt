package dev.personal.tv.source

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

object Net {
    const val UA = "okhttp/4.12.0"

    /** 主业务网络池（豆瓣、图片、更新、播放器），不让几十个慢采集站把它堵死 */
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /** 片源采集站独立网络池：独立 Dispatcher 与连接池，慢站点超时不阻塞豆瓣与投屏 */
    val sourceClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 6
        })
        .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /** 同步 GET，调用方自己切到 IO 线程。中文域名由 HttpUrl 转成 punycode */
    fun get(url: String, headers: Map<String, String> = emptyMap(), timeoutSec: Long = 0): String =
        executeGet(client, url, headers, timeoutSec)

    /** 采集站专用同步 GET，走独立网络池避免挤爆主池 */
    fun getSource(url: String, headers: Map<String, String> = emptyMap(), timeoutSec: Long = 0): String =
        executeGet(sourceClient, url, headers, timeoutSec)

    private fun executeGet(base: OkHttpClient, url: String, headers: Map<String, String>, timeoutSec: Long): String {
        val req = Request.Builder().url(url.toHttpUrl()).header("User-Agent", UA)
        headers.forEach { (k, v) -> req.header(k, v) }
        val c = if (timeoutSec > 0) base.newBuilder().callTimeout(timeoutSec, TimeUnit.SECONDS).build() else base
        c.newCall(req.build()).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code} · $url")
            return r.body?.string().orEmpty()
        }
    }

    fun bytes(url: String): ByteArray {
        val req = Request.Builder().url(url.toHttpUrl()).header("User-Agent", UA).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code} · $url")
            return r.body?.bytes() ?: ByteArray(0)
        }
    }
}
