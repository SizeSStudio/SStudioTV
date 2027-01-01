package dev.personal.tv.source

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 自动更新：看 GitHub 上 SStudioTV 的最新 release，比装着的版本新就提示，下载 APK、交给系统安装器覆盖安装。
 * 覆盖安装（同一把签名）不动应用数据：片源、记录、设置都在。
 *
 * 只请求 GitHub 和加速镜像，请求里只有版本号（User-Agent），不带任何个人信息。
 * 检测更新并发竞速直连与多个可用镜像的 GitHub API，最快返回的立即生效，避免国内电视直连超时导致检测不到更新。
 */
object Updater {
    private const val TAG = "Updater"
    private const val REPO = "SizeSStudio/SStudioTV"
    private const val EVERY = 4 * 3600_000L
    private const val RETRY_AFTER_FAIL = 10 * 60_000L
    /** 加速镜像：前缀 + 原 GitHub / api.github.com 地址（直连与镜像并列） */
    internal val MIRRORS = listOf(
        "",
        "https://gh-proxy.com/",
        "https://gh-proxy.org/",
        "https://hk.gh-proxy.org/",
    )

    enum class St { IDLE, CHECKING, LATEST, AVAILABLE, DOWNLOADING, READY, FAILED }

    var state by mutableStateOf(St.IDLE); private set
    var latest by mutableStateOf<String?>(null); private set
    var progress by mutableFloatStateOf(0f); private set
    var note by mutableStateOf<String?>(null); private set
    /** 装不了（设备没有安装器）时给手机扫的下载地址 */
    var qr by mutableStateOf<String?>(null); private set

    var current = ""; private set
    private var currentCode = 0L
    private var apkUrl: String? = null
    private var apk: File? = null
    /** 本次检查最先通的镜像前缀，下载时优先走它 */
    @Volatile private var preferredMirror: String? = null
    @Volatile private var lastFailedAt = 0L
    private lateinit var app: Context
    /** 去开了「允许安装应用」：回到 App 时接着装 */
    private var resumeInstall = false
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.w(TAG, "uncaught", e) },
    )
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val ua get() = "SStudioTV/$current"

    private suspend fun ui(block: () -> Unit) = withContext(Dispatchers.Main) { block() }

    fun init(ctx: Context) {
        app = ctx.applicationContext
        runCatching {
            val pi = app.packageManager.getPackageInfo(app.packageName, 0)
            current = pi.versionName.orEmpty()
            currentCode = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        }
        // 装好新版以后，上次下的包没用了
        File(app.cacheDir, "update").listFiles()?.forEach { it.delete() }
        checkInBackgroundIfDue()
    }

    /** 启动或电视常驻回到前台时按间隔静默检查（4 小时一次；上次失败 10 分钟后可重试） */
    private fun checkInBackgroundIfDue() {
        if (!::app.isInitialized) return
        val sp = app.getSharedPreferences("update", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val due = when (state) {
            St.CHECKING, St.DOWNLOADING, St.AVAILABLE, St.READY -> false
            St.FAILED -> now - lastFailedAt > RETRY_AFTER_FAIL
            St.IDLE, St.LATEST -> now - sp.getLong("at", 0) > EVERY
        }
        if (!due) return
        scope.launch {
            val found = check()
            if (state != St.FAILED) sp.edit().putLong("at", System.currentTimeMillis()).apply()
            if (found && latest != sp.getString("told", null)) {
                sp.edit().putString("told", latest).apply()
                withContext(Dispatchers.Main) { dev.personal.tv.ui.Navigator.current?.toast("有新版本 $latest，到「设置 → 检查更新」里一键升级") }
            }
        }
    }

    /** 设置里那一行的说明 */
    val status: String get() = when (state) {
        St.IDLE -> "当前 $current · 按一下检查新版本"
        St.CHECKING -> "正在检查…"
        St.LATEST -> "当前 $current 已经是最新版"
        St.AVAILABLE -> "有新版本 $latest（当前 $current）· 按一下下载"
        St.DOWNLOADING -> "正在下载 $latest · ${(progress * 100).toInt()}%"
        St.READY -> "$latest 已下载 · 按一下安装，片源和记录都保留"
        St.FAILED -> note ?: "出错了，按一下重试"
    }

    /** 设置里按那一行：按当前状态检查 / 下载 / 安装 */
    fun act(ctx: Context) {
        when (state) {
            St.IDLE, St.LATEST -> scope.launch { check() }
            St.FAILED -> scope.launch { if (apkUrl != null && latest != null) download() else check() }
            St.AVAILABLE -> scope.launch { download() }
            St.READY -> install(ctx)
            St.CHECKING, St.DOWNLOADING -> {}
        }
    }

    private data class CheckHit(val tag: String, val url: String, val mirror: String)

    /** 返回：有没有新版本（并发竞速直连 API、镜像 API 与直连 302，谁先成功立刻返回） */
    suspend fun check(): Boolean = withContext(Dispatchers.IO) {
        val cur = withContext(Dispatchers.Main) {
            if (state == St.CHECKING || state == St.DOWNLOADING) return@withContext state
            state = St.CHECKING; note = null; qr = null
            null
        }
        if (cur != null) return@withContext cur == St.AVAILABLE
        val hit = raceCheck()
        if (hit == null) {
            lastFailedAt = System.currentTimeMillis()
            ui { state = St.FAILED; note = "连不上 GitHub，过会儿再试" }
            return@withContext false
        }
        val ver = hit.tag.removePrefix("v")
        apkUrl = hit.url
        preferredMirror = hit.mirror
        Log.i(TAG, "最新 $ver · 当前 $current · via='${hit.mirror}' · ${hit.url}")
        val newer = newer(ver, current)
        ui {
            latest = ver
            state = if (newer) St.AVAILABLE else St.LATEST
        }
        newer
    }

    private suspend fun raceCheck(): CheckHit? = coroutineScope {
        val tasks: List<suspend () -> CheckHit?> = MIRRORS.map { m ->
            suspend {
                runCatching {
                    val (tag, url) = fromApi(m)
                    CheckHit(tag, url, m)
                }.onFailure { Log.w(TAG, "api '$m'", it) }.getOrNull()
            }
        } + suspend {
            runCatching {
                val (tag, url) = fromRedirect("")
                CheckHit(tag, url, "")
            }.onFailure { Log.w(TAG, "redirect ''", it) }.getOrNull()
        }
        val ch = Channel<CheckHit?>(tasks.size)
        val jobs = tasks.map { t -> launch(Dispatchers.IO) { ch.send(t()) } }
        var winner: CheckHit? = null
        try {
            repeat(tasks.size) {
                val r = ch.receive()
                if (r != null && winner == null) {
                    winner = r
                    jobs.forEach { it.cancel() }
                    return@coroutineScope winner
                }
            }
            winner
        } finally {
            jobs.forEach { it.cancel() }
        }
    }

    /** 版本号逐段比数字：0.9.10 > 0.9.9 */
    internal fun newer(a: String, b: String): Boolean {
        fun parts(v: String) = v.split('.', '-').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    internal fun parseReleaseApi(body: String): Pair<String, String> {
        val o = JsonParser.parseString(body).asJsonObject
        val tag = o.get("tag_name").asString.trim().takeIf { it.isNotEmpty() } ?: error("缺少 tag_name")
        val prefix = "https://github.com/$REPO/releases/download/"
        val assetUrl = o.getAsJsonArray("assets")?.mapNotNull { runCatching { it.asJsonObject }.getOrNull() }
            ?.firstOrNull { it.get("name")?.asString?.endsWith(".apk") == true }
            ?.get("browser_download_url")?.asString?.trim()
            ?.takeIf { it.startsWith(prefix) }
            ?: "${prefix}$tag/SStudioTV-${tag.removePrefix("v")}.apk"
        return tag to assetUrl
    }

    internal fun downloadOrder(preferred: String? = preferredMirror): List<String> =
        if (preferred != null && preferred in MIRRORS) listOf(preferred) + MIRRORS.filter { it != preferred }
        else MIRRORS

    private fun call(url: String, redirects: Boolean = true) = Net.client.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(redirects).followSslRedirects(redirects).callTimeout(12, TimeUnit.SECONDS).build()
        .newCall(Request.Builder().url(url).header("User-Agent", ua).header("Accept", "application/vnd.github+json").build()).execute()

    private fun fromApi(mirror: String = ""): Pair<String, String> =
        call("${mirror}https://api.github.com/repos/$REPO/releases/latest").use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            parseReleaseApi(r.body!!.string())
        }

    /** api.github.com 不通时：releases/latest 会跳到 …/tag/vX.Y.Z，APK 名字按发布的惯例拼 */
    private fun fromRedirect(mirror: String): Pair<String, String> = call("${mirror}https://github.com/$REPO/releases/latest", redirects = false).use { r ->
        val loc = r.header("Location") ?: error("HTTP ${r.code} 没跳转")
        val tag = loc.substringAfter("/releases/tag/", "").substringBefore('?').takeIf { it.isNotBlank() } ?: error("跳到了 $loc")
        tag to "https://github.com/$REPO/releases/download/$tag/SStudioTV-${tag.removePrefix("v")}.apk"
    }

    private suspend fun download() = withContext(Dispatchers.IO) {
        val url = apkUrl ?: return@withContext
        val ver = withContext(Dispatchers.Main) {
            if (state == St.DOWNLOADING || state == St.CHECKING) return@withContext null
            state = St.DOWNLOADING; progress = 0f; note = null; qr = null
            latest
        } ?: return@withContext
        val dir = File(app.cacheDir, "update").apply { mkdirs() }
        val f = File(dir, "SStudioTV-$ver.apk")
        var why = ""
        val order = downloadOrder()
        for ((i, m) in order.withIndex()) {
            val last = i == order.lastIndex
            val ok = runCatching { fetch(m + url, f, giveUpIfSlow = !last) }.onFailure { why = it.message.orEmpty(); Log.w(TAG, "download via '$m'", it) }.getOrDefault(false)
            if (ok) {
                val err = verify(f)
                if (err == null) { apk = f; ui { state = St.READY }; return@withContext }
                why = err
            }
        }
        f.delete()
        ui {
            state = St.FAILED
            note = "下载失败（${why.take(40)}）· 按一下重试"
            qr = "https://github.com/$REPO/releases/latest"
        }
    }

    /** 下到 [f]。[giveUpIfSlow]：前 12 秒连 1 MB 都没下到就换下一个镜像 */
    private fun fetch(url: String, f: File, giveUpIfSlow: Boolean): Boolean {
        val c = Net.client.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
        c.newCall(Request.Builder().url(url).header("User-Agent", ua).build()).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val body = r.body ?: error("空响应")
            val total = body.contentLength()
            if (total in 1 until 1_000_000) error("文件太小，不是安装包")
            val t0 = System.currentTimeMillis()
            var got = 0L
            var lastPct = -1
            f.outputStream().use { out ->
                body.byteStream().use { inp ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        if (total > 0) {
                            val pct = ((got * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                val p = got.toFloat() / total
                                mainHandler.post { progress = p }
                            }
                        }
                        if (giveUpIfSlow && got < 1_000_000 && System.currentTimeMillis() - t0 > 12_000) { Log.i(TAG, "太慢，换镜像"); return false }
                    }
                }
            }
            return total <= 0 || got == total
        }
    }

    /** 下下来的包要是我们自己、版本更新且签名证书一致（防第三方镜像篡改） */
    private fun verify(f: File): String? {
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= 28) android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES else android.content.pm.PackageManager.GET_SIGNATURES
        @Suppress("DEPRECATION")
        val pi = app.packageManager.getPackageArchiveInfo(f.path, flags)
            ?: app.packageManager.getPackageArchiveInfo(f.path, 0)
            ?: return "安装包损坏"
        if (pi.packageName != app.packageName) return "不是 SStudioTV 的安装包"
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        if (code <= currentCode) return "下到的版本不比现在新"
        val installedSigs = signingCertDigests(installedPackageInfo(flags))
        val archiveSigs = signingCertDigests(pi)
        if (installedSigs.isNotEmpty() && archiveSigs.isNotEmpty() && (installedSigs intersect archiveSigs).isEmpty()) {
            return "安装包签名与当前版本不一致"
        }
        return null
    }

    private fun installedPackageInfo(flags: Int) = runCatching {
        @Suppress("DEPRECATION")
        app.packageManager.getPackageInfo(app.packageName, flags)
    }.getOrNull()

    private fun signingCertDigests(pi: android.content.pm.PackageInfo?): Set<String> {
        if (pi == null) return emptySet()
        @Suppress("DEPRECATION")
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            pi.signingInfo?.let { si -> if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory }
                ?: pi.signatures
        } else {
            pi.signatures
        } ?: return emptySet()
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return sigs.map { s -> md.digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    /** MainActivity.onResume：从「允许安装应用」设置页回来接着装；常驻后台超时后静默复查更新 */
    fun onResume(ctx: Context) {
        if (resumeInstall && state == St.READY) {
            resumeInstall = false
            if (Build.VERSION.SDK_INT >= 26 && ctx.packageManager.canRequestPackageInstalls()) install(ctx)
            return
        }
        checkInBackgroundIfDue()
    }

    private fun install(ctx: Context) {
        val f = apk?.takeIf { it.exists() } ?: run { state = St.AVAILABLE; return }
        // Android 8+：先要允许本应用安装应用。设置页回来后再按一次
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            val ok = runCatching {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).newTask(ctx))
            }.isSuccess
            if (ok) { resumeInstall = true; return }
            // 有的电视没有这个设置页：直接试安装，不行再说
        }
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).newTask(ctx)
            ctx.startActivity(i)
        } catch (e: Throwable) {
            Log.w(TAG, "install", e)
            state = St.FAILED
            note = "这台设备不能直接安装，用手机扫码下载新版"
            qr = "https://github.com/$REPO/releases/latest"
        }
    }

    private fun Intent.newTask(ctx: Context) = apply { if (ctx !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
}
