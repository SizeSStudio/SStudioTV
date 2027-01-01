package dev.personal.tv.source

import androidx.media3.common.PlaybackException
import dev.personal.tv.spider.SpiderClient
import dev.personal.tv.ui.screens.PlaySession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStabilityTest {
    @Test fun localServerMergesRangeHeadersWithoutOverridingQueryParams() {
        val merged = LocalServer.mergeProxyParams(
            query = mapOf("do" to "pan", "url" to "https://cdn.test/a.mp4"),
            headers = mapOf(
                "Range" to "bytes=1048576-2097151",
                "User-Agent" to "ExoPlayer",
                "do" to "evil_override",
            ),
        )
        assertEquals("pan", merged["do"])
        assertEquals("bytes=1048576-2097151", merged["range"])
        assertEquals("ExoPlayer", merged["user-agent"])
        assertEquals("https://cdn.test/a.mp4", merged["url"])
    }

    @Test fun localServerParsesValidContentLengthOnly() {
        assertEquals(123456L, LocalServer.parseContentLength(mapOf("content-length" to " 123456 ")))
        assertEquals(0L, LocalServer.parseContentLength(mapOf("Content-Length" to "0")))
        assertNull(LocalServer.parseContentLength(mapOf("Content-Length" to "-5")))
        assertNull(LocalServer.parseContentLength(mapOf("Content-Length" to "abc")))
        assertNull(LocalServer.parseContentLength(emptyMap()))
    }

    @Test fun playSessionMidPlayRecoveryClassifiesExpiredTransientAndFatalErrors() {
        assertEquals(
            PlaySession.Companion.RecoveryAction.RE_RESOLVE,
            PlaySession.classifyRecovery(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 403),
        )
        assertEquals(
            PlaySession.Companion.RecoveryAction.RE_RESOLVE,
            PlaySession.classifyRecovery(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, 410),
        )
        assertEquals(
            PlaySession.Companion.RecoveryAction.RETRY_IN_PLACE,
            PlaySession.classifyRecovery(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, null),
        )
        assertEquals(
            PlaySession.Companion.RecoveryAction.RETRY_IN_PLACE,
            PlaySession.classifyRecovery(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, null),
        )
        assertEquals(
            PlaySession.Companion.RecoveryAction.FAILOVER,
            PlaySession.classifyRecovery(PlaybackException.ERROR_CODE_DECODING_FAILED, null),
        )
    }

    @Test fun spiderClientDeadObjectRetrySkipsSideEffectfulActions() {
        assertTrue(SpiderClient.isRetryableOnDead("play"))
        assertTrue(SpiderClient.isRetryableOnDead("detail"))
        assertTrue(SpiderClient.isRetryableOnDead("search"))
        assertFalse(SpiderClient.isRetryableOnDead("action"))
    }

    @Test fun woggQuarkCodenamesOrderingAndEpisodeParsing() {
        // 1. 玩偶/饭太硬网盘谐音识别
        assertEquals("夸克", Lines.panOf("夸父原2"))
        assertEquals("夸克", Lines.panOf("夸父智3"))
        assertEquals("UC", Lines.panOf("优汐智1"))
        assertEquals("UC", Lines.panOf("优汐无限1"))
        assertEquals("百度", Lines.panOf("百渡4K"))
        assertNull(Lines.panOf("线路P1"))

        // 2. 玩偶实机抓到的剧集名：2160 01 与 K-39全集 01 必须正确认出第 1 集（不能当成第 2160 / 第 39 集）
        assertEquals(1, Eps.number("2160 01", "狂飙"))
        assertEquals(12, Eps.number("2160 12.mkv", "狂飙"))
        assertEquals(1, Eps.number("[669.57MB] K-39全集 01.mp4", "狂飙"))
        assertEquals(39, Eps.number("[669.57MB] K-39全集 39.mp4", "狂飙"))

        // 3. 夸父原画优先于夸父转码，已解锁夸克优先于已锁定优汐
        PanLogin.resetForTest()
        PanLogin.markUnlocked("夸克")
        PanLogin.markLocked("UC")
        assertFalse(Lines.panLocked("夸父原2"))
        assertTrue(Lines.panLocked("优汐智1"))
        val set = LineSet("t1", "狂飙")
        val eps = listOf(Episode("第01集", "u1"), Episode("第02集", "u2"))
        val directEps = listOf(Episode("第01集", "https://cdn.example/1.m3u8"), Episode("第02集", "https://cdn.example/2.m3u8"))
        set.lines.addAll(
            listOf(
                PlayLine("wogg", "玩偶哥哥", "优汐智1", "狂飙", "", eps),
                PlayLine("jp", "贱片秒播", "极速蓝光", "狂飙", "", directEps),
                PlayLine("wogg", "玩偶哥哥", "夸父智2", "狂飙", "", eps),
                PlayLine("wogg", "玩偶哥哥", "夸父原2", "狂飙", "", eps),
            ),
        )
        val ord = Lines.ordered(set, null, emptyList())
        // 已确认登录的夸克原画/转码优先于普通采集直链，未登录优汐排最后
        assertEquals(listOf("夸父原2", "夸父智2", "极速蓝光", "优汐智1"), ord.map { it.flag })
        PanLogin.resetForTest()

        // 4. 插件阻塞型扫码提示识别（排除正向有效提示）
        assertTrue(PluginNotes.isBlockingLogin("网盘源需使用UC浏览器APP扫码登录（扫了无反应的到设置里改下Doh或DNS）"))
        assertTrue(PluginNotes.isBlockingLogin("夸克Cookie已失效，请重新登录"))
        assertFalse(PluginNotes.isBlockingLogin("夸克Cookie有效"))

        // 5. 本地代理与夸克直链跳过 formatOf 探测
        assertTrue(PlaySession.isLocalProxy("http://127.0.0.1:9978/proxy?do=quark&id=123"))
        assertTrue(PlaySession.isPanDirectUrl("https://dl-pc-zb-cf.pds.quark.cn/download?fid=abc"))
        assertNull(PlaySession.formatOf(PlayInfo("http://127.0.0.1:9978/proxy?do=quark&id=123", emptyMap(), false, false)))
        assertEquals("hls", PlaySession.formatOf(PlayInfo("http://127.0.0.1:9978/proxy?do=quark&type=m3u8", emptyMap(), false, false)))
    }

    @Test fun mediaCacheBackBufferAndSeekParametersSupportInstantRewind() {
        val normal = dev.personal.tv.media.MediaCache.bufferSpec(lowEnd = false)
        val low = dev.personal.tv.media.MediaCache.bufferSpec(lowEnd = true)
        // 至少保留 >= 15s 回看内存以覆盖单击左键 -10s 后退
        assertTrue(normal.backMs >= 20_000)
        assertTrue(low.backMs >= 15_000)
        assertTrue(normal.targetBytes > low.targetBytes)
        // 关键帧吸附容差非零且小于单步 10s，避免 4K H.265 盲解卡顿或吸回原位
        val sp = dev.personal.tv.media.MediaCache.seekParameters
        assertTrue(sp.toleranceBeforeUs in 1_000_000L..5_000_000L)
        assertTrue(sp.toleranceAfterUs in 500_000L..3_000_000L)
    }

    @Test fun panLoginIsolatesStateAcrossSourcesAndSpiderResetIsSafe() {
        PanLogin.resetForTest()
        val wex = "http://new.example-wex.top"
        val fty = "http://www.example-fty.com/tv"

        PanLogin.onSourceChanged(wex)
        PanLogin.updateStatus(
            com.google.gson.JsonParser.parseString(
                """{"code":0,"quarkCookie":true,"quarkLoginText":"有效","ucCookie":false}""",
            ).asJsonObject,
        )
        assertTrue(PanLogin.isConfirmedUnlocked("夸克"))
        assertTrue(PanLogin.isConfirmedLocked("UC"))
        assertFalse(Lines.panLocked("夸父原2"))
        assertTrue(Lines.panLocked("优汐智1"))

        // 切到另一个片源：清空旧片源的配置中心 status，且不携带旧片源的 locked/unlocked 污染新片源
        PanLogin.onSourceChanged(fty)
        assertNull(PanLogin.last)
        assertFalse(PanLogin.isConfirmedUnlocked("夸克"))
        assertFalse(PanLogin.isConfirmedLocked("UC"))

        // 在新片源记录自己的网盘状态，切回原片源后仍各自独立保留
        PanLogin.markUnlocked("UC")
        assertTrue(PanLogin.isConfirmedUnlocked("UC"))
        PanLogin.onSourceChanged(wex)
        assertTrue(PanLogin.isConfirmedUnlocked("夸克"))
        assertTrue(PanLogin.isConfirmedLocked("UC"))

        // 未绑定/测试环境下重置插件进程应安全无异常
        SpiderClient.reset()
        PanLogin.resetForTest()
    }

    @Test fun localServerSupportsNanoResponseContentRangeAndDirectPanCacheBypass() {
        // 1. 兼容 FongMi/TVBox 夸克多线程代理返回 1 元 NanoHTTPD.Response
        val directResp = fi.iki.elonen.NanoHTTPD.newFixedLengthResponse(
            fi.iki.elonen.NanoHTTPD.Response.Status.PARTIAL_CONTENT,
            "video/mp4",
            "",
        )
        assertTrue(JarLoader.isValidProxyResult(arrayOf<Any?>(directResp)))
        assertTrue(JarLoader.isValidProxyResult(arrayOf<Any?>(200, "video/mp4", ByteArray(0))))
        assertFalse(JarLoader.isValidProxyResult(arrayOf<Any?>(200, "video/mp4")))
        assertFalse(JarLoader.isValidProxyResult(null))

        // 2. 6.7GB 206 Partial Content 仅有 Content-Range 无 Content-Length 时推导定长 + 308 状态码支持
        assertEquals(
            6_700_000_001L,
            LocalServer.parseContentRangeLength(mapOf("Content-Range" to "bytes 0-6700000000/6700000001")),
        )
        assertEquals(1024L, LocalServer.parseContentRangeLength(mapOf("content-range" to "bytes 1000-2023/*")))
        assertNull(LocalServer.parseContentRangeLength(mapOf("Content-Range" to "bytes */6700000001")))
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.TEMPORARY_REDIRECT, LocalServer.statusFor(308))
        assertEquals(fi.iki.elonen.NanoHTTPD.Response.Status.FOUND, LocalServer.statusFor(302))

        // 3. 本地代理与各家网盘直链均绕过 SimpleCache 磁盘缓存
        assertTrue(PlaySession.shouldBypassDiskCache("http://127.0.0.1:9978/proxy?do=quark&id=1"))
        assertTrue(PlaySession.shouldBypassDiskCache("https://dl-pc-zb-cf.pds.quark.cn/download?fid=abc"))
        assertTrue(PlaySession.shouldBypassDiskCache("https://cdn.123pan.cn/v/ep1.mp4"))
        assertFalse(PlaySession.shouldBypassDiskCache("https://vip.ffzy-play.com/2026/index.m3u8"))
    }

    @Test fun mingDynasty1566RealQuarkFilenamesParseCleanlyAndMatchAcrossLines() {
        val title = "大明王朝1566"
        val realSamples = listOf(
            "[6.67GB] 2007全国语中字4KHQ高码单集6.7G250G Da.Ming.Wang.Chao.S01E01.2007.2160p.HQ.WEB-DL.H265.AAC.mp4",
            "[6.67GB] 大明王朝15662007全国语中字4KHQ高码单集6.7G250G Da.Ming.Wang.Chao.S01E01.2007.2160p.HQ.WEB-DL.H265.AAC.mp4",
            "[6.66GB]  Ming.Dynasty.in.1566.S01E01.2007.2160p.HQ.WEB-DL.H265.AAC.mkv",
            "[6.7GB]Da.Ming.Wang.Chao.S01E01.2007.2160p.HQ.WEB-DL.H265.AAC.mp4【[大明王朝1566][2007][全46集][国语中字][4K HQ高码][单集6.7G][250G]】",
            "[6.7GB]Ming Dynasty in 1566.2007.S01E01.2160p.WEB-DL.10-bit.HEVC.AAC-OurTV.mkv【大明王朝1566 全46集 4K最新修复版 中文硬字幕【294.4G】】",
            "[6.7GB]大明王朝1566.Ming.Dynasty.in.1566.2007.S01E01.2160p.HQ.WEB-DL.H.265.AAC.mkv【大明王朝1566[全46集][HQ]】",
        )
        for (raw in realSamples) {
            assertEquals("failed number for: $raw", 1, Eps.number(raw, title))
            assertTrue("failed isNumber for: $raw", Eps.isNumber(raw, title))
            assertEquals("failed text for: $raw", "第 1 集", Eps.text(raw, 1, title))
        }
        // 跨线匹配：从夸克原画切到含双版本（2160P + 1080P 共 92 条）的网盘线路不能报「没有这一集」
        val multiVersionEps = listOf(
            Episode("[6.7GB]Da.Ming.Wang.Chao.S01E01.2007.2160p.HQ.WEB-DL.H265.AAC-ZerTV.mp4【D 大明王朝1566/2160P.高码版】", "u1"),
            Episode("[643.9MB]大明王朝1566.Da.Ming.Wang.Chao.S01E01.2007.1080p.WEB-DL.AAC.H264-ParkTV.mkv【D 大明王朝1566/1080P】", "u2"),
            Episode("[6.7GB]Da.Ming.Wang.Chao.S01E02.2007.2160p.HQ.WEB-DL.H265.AAC-ZerTV.mp4【D 大明王朝1566/2160P.高码版】", "u3"),
        )
        val t = dev.personal.tv.data.Title(
            id = "2210001", name = title, year = 2007, region = "中国大陆",
            kind = dev.personal.tv.data.Kind.SERIES, genres = listOf("剧情", "历史"), score = 9.8f,
            totalEps = 46, airedEps = 46,
        )
        assertEquals(1, ColdResume.indexIn(multiVersionEps, 1, realSamples.first(), 46, t))
        assertEquals(3, ColdResume.indexIn(multiVersionEps, 2, "第02集", 46, t))
    }

    @Test fun quarkHardeningCoversProxySubpathHeaderSanitizationCrossPanAbortAndRawUrlArray() {
        // 1. /proxy/xxx.mp4 子路径识别为本地代理
        assertTrue(PlaySession.isLocalProxy("http://127.0.0.1:9978/proxy/ep1.mp4?do=quark&id=1"))
        assertTrue(PlaySession.isLocalProxy("http://127.0.0.1:9978/proxy?do=quark"))

        // 2. 跨网盘登录提示绝不误中止当前网盘解析（如播夸克时收到 UC/阿里 提示）
        assertFalse(PlaySession.isLoginToastForPan("夸克", "网盘源需使用UC浏览器APP扫码登录"))
        assertFalse(PlaySession.isLoginToastForPan("夸克", "阿里云盘Token已过期"))
        assertTrue(PlaySession.isLoginToastForPan("夸克", "夸克Cookie已失效，请重新登录"))
        assertTrue(PlaySession.isLoginToastForPan("夸克", "未扫码登录无法观看"))

        // 3. 插件请求头含换行/中文 Referer 时清洗后可安全送入 OkHttp
        val safe = dev.personal.tv.media.MediaCache.sanitizeHeaders(
            mapOf(
                "Cookie" to " __pus=abc123;\r\n ",
                "Referer" to "https://pan.quark.cn/s/大明王朝1566",
                "Bad:Key" to "ignore",
                "User-Agent" to "Mozilla/5.0\nTest",
            ),
        )
        assertEquals("__pus=abc123;", safe["Cookie"])
        assertTrue(safe["Referer"]!!.startsWith("https://pan.quark.cn/s/%E5%A4%A7"))
        assertEquals("Mozilla/5.0Test", safe["User-Agent"])
        assertNull(safe["Bad:Key"])

        // 4. 纯 URL 数组不丢第一条地址
        val info = VodJson.play("""{"url":["https://a.example/1.mp4","https://b.example/2.mp4"]}""", "")
        assertEquals("https://a.example/1.mp4", info.url)
        assertEquals(listOf("https://b.example/2.mp4"), info.alternatives)
    }
}
