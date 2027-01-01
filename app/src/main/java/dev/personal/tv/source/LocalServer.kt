package dev.personal.tv.source

import android.util.Log
import com.github.catvod.crawler.SpiderApi
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * 本地代理 http://127.0.0.1:9978。
 * 插件给出的播放地址经常是 127.0.0.1:9978/proxy?do=xxx&…，由这里转回插件自己处理（B 站合流、网盘取直链等）。
 *
 * 监听所有网卡，但局域网来的请求只放行插件的配置中心：/<口令>/proxy?do=pan…（手机扫码登录夸克、UC 网盘用）。
 * 配置中心页面里的请求都是相对地址「?do=pan&action=…」，路径里的口令会一直带着。
 */
class LocalServer private constructor(port: Int) : NanoHTTPD(null, port) {

    override fun serve(session: IHTTPSession): Response {
        if (session.method == Method.POST) {
            runCatching { session.parseBody(HashMap()) }
        }
        val params = session.parameters.mapValues { it.value.firstOrNull().orEmpty() }
        val t = token
        var uri = session.uri
        val viaToken = t != null && uri.startsWith("/$t/")
        if (viaToken) uri = uri.removePrefix("/$t")
        val isProxyPath = uri == "/proxy" || uri.startsWith("/proxy/")
        if (!isLocal(session.remoteIpAddress) && !(viaToken && isProxyPath && params["do"] == "pan")) {
            return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "forbidden")
        }
        return when {
            isProxyPath -> proxy(mergeProxyParams(params, session.headers))
            uri == "/" -> text("ok")
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "not found")
        }
    }

    private fun isLocal(ip: String?): Boolean =
        !ip.isNullOrBlank() && runCatching { java.net.InetAddress.getByName(ip).isLoopbackAddress }.getOrDefault(false)

    private fun proxy(params: Map<String, String>): Response {
        val r = runCatching { JarLoader.proxy(params) }
            .onFailure { Log.w(TAG, "proxy ${params["do"]}", it) }
            .getOrNull()
        if (r == null || r.isEmpty()) {
            // 插件探测端口用的是 do=ck，没加载 jar 时也要答应
            return if (params["do"] == "ck") text("ok") else newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "")
        }
        // FongMi / TVBox 夸克、UC、115 多线程代理常直接返回 1 元 Object[]{ NanoHTTPD.Response }
        (r[0] as? Response)?.let { return it }
        if (r.size < 3) {
            return if (params["do"] == "ck") text("ok") else newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "")
        }
        val code = (r[0] as? Int) ?: 200
        val mime = (r[1] as? String) ?: "application/octet-stream"
        @Suppress("UNCHECKED_CAST")
        val headers = (r.getOrNull(3) as? Map<String, String>).orEmpty()
        val status = statusFor(code)
        val resp = if (code in setOf(301, 302, 303, 307, 308)) {
            (r[2] as? InputStream)?.let { runCatching { it.close() } }
            newFixedLengthResponse(status, mime, "")
        } else {
            val contentLength = parseContentLength(headers) ?: parseContentRangeLength(headers)
            val body: InputStream = when (val b = r[2]) {
                is InputStream -> b
                is ByteArray -> ByteArrayInputStream(b)
                null -> ByteArrayInputStream(ByteArray(0))
                else -> ByteArrayInputStream(b.toString().toByteArray())
            }
            // 插件显式给了 Content-Length 或 Content-Range（特别是 206 Range 分段拖动）时走定长响应，避免同时发 Content-Length + Transfer-Encoding: chunked 引发播放器协议错误
            if (contentLength != null) newFixedLengthResponse(status, mime, body, contentLength)
            else newChunkedResponse(status, mime, body)
        }
        if (code == 206 || mime.startsWith("video/", true) || mime.startsWith("audio/", true) || mime.equals("application/octet-stream", true)) {
            resp.setGzipEncoding(false)
        }
        headers.forEach { (k, v) ->
            if (!k.equals("Content-Length", true) && !k.equals("Transfer-Encoding", true)) {
                resp.addHeader(k, v)
            }
        }
        return resp
    }

    private fun text(s: String) = newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, s)

    companion object {
        private const val TAG = "LocalServer"
        private const val PRIMARY = 9978
        private const val PROXY_SOCKET_TIMEOUT_MS = 30_000
        private val CONTENT_RANGE_RX = Regex("^bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)$", RegexOption.IGNORE_CASE)
        /** 局域网访问口令，插件进程启动时由 SpiderService 设置（[LanToken]）；没设置时局域网一律拒绝 */
        @Volatile var token: String? = null
        /** 已经发出去的地址可能带着旧端口，所以开过的端口都留着继续服务 */
        private val servers = java.util.concurrent.CopyOnWriteArrayList<LocalServer>()

        /** 合并请求头（如 range/user-agent/cookie）到插件代理参数中；query 参数优先，绝不覆盖 do 等访问控制参数 */
        internal fun mergeProxyParams(query: Map<String, String>, headers: Map<String, String>): Map<String, String> {
            val out = LinkedHashMap<String, String>(headers.size + query.size)
            headers.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) out[k.lowercase()] = v }
            out.putAll(query)
            return out
        }

        internal fun statusFor(code: Int): Response.IStatus =
            Response.Status.lookup(code) ?: if (code == 308) Response.Status.TEMPORARY_REDIRECT else Response.Status.OK

        internal fun parseContentLength(headers: Map<String, String>): Long? =
            headers.entries.firstOrNull { it.key.equals("Content-Length", true) }
                ?.value?.trim()?.toLongOrNull()?.takeIf { it >= 0L }

        /** 从 `Content-Range: bytes start-end/total` 推导定长字节数（兼容仅给 Content-Range 不给 Content-Length 的 206 代理） */
        internal fun parseContentRangeLength(headers: Map<String, String>): Long? {
            val raw = headers.entries.firstOrNull { it.key.equals("Content-Range", true) }?.value?.trim() ?: return null
            val m = CONTENT_RANGE_RX.matchEntire(raw) ?: return null
            val start = m.groupValues[1].toLongOrNull() ?: return null
            val end = m.groupValues[2].toLongOrNull() ?: return null
            return if (end >= start) end - start + 1L else null
        }

        private fun tryStart(port: Int): Boolean {
            val s = LocalServer(port)
            if (runCatching { s.start(PROXY_SOCKET_TIMEOUT_MS, true) }.isFailure) return false
            servers.add(s)
            Log.i(TAG, "listening on *:$port")
            return true
        }

        @Synchronized
        fun start() {
            if (servers.isEmpty()) {
                if (claimPrimary()) return
                for (port in PRIMARY + 1..PRIMARY + 20) if (tryStart(port)) { SpiderApi.port = port; return }
                Log.w(TAG, "no free port in 9978..9998")
            } else claimPrimary()
        }

        /**
         * 退到后台时让出 9978，别的端口留着。
         * 插件从 9978 往上找第一个应答的端口；别的影视 App 在前台时要用 9978，我们被冻结在后台占着不应答会把它卡住。
         */
        @Synchronized
        fun releasePrimary() {
            // 插件设置中心（扫码登录页）正在前台时绝不释放 9978，避免 MainActivity.onStop() 把登录代理停掉
            if (dev.personal.tv.spider.QuietToasts.allow) return
            servers.filter { it.listeningPort == PRIMARY }.forEach { s ->
                runCatching { s.stop() }
                servers.remove(s)
                Log.i(TAG, "released $PRIMARY (background)")
            }
        }

        /** 拿 9978：空着就开，被别的 App 占着就算了（用后面的端口） */
        @Synchronized
        fun claimPrimary(): Boolean {
            if (servers.any { it.listeningPort == PRIMARY && it.isAlive }) return true
            if (!tryStart(PRIMARY)) return false
            SpiderApi.port = PRIMARY
            return true
        }
    }
}
