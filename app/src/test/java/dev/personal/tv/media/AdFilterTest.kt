package dev.personal.tv.media

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import dev.personal.tv.source.AdRule
import dev.personal.tv.source.ConfigLoader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class AdFilterTest {

    private fun vodPlaylist(vararg blocks: Pair<String, List<Pair<Double, String>>>, key: String? = null): String {
        val sb = StringBuilder()
        sb.append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:10\n#EXT-X-MEDIA-SEQUENCE:0\n")
        if (key != null) sb.append(key).append('\n')
        blocks.forEachIndexed { idx, (extraTag, segs) ->
            if (idx > 0) sb.append("#EXT-X-DISCONTINUITY\n")
            if (extraTag.isNotEmpty()) sb.append(extraTag).append('\n')
            for ((dur, uri) in segs) {
                sb.append("#EXTINF:%.6f,\n".format(java.util.Locale.US, dur))
                sb.append(uri).append('\n')
            }
        }
        sb.append("#EXT-X-ENDLIST\n")
        return sb.toString()
    }

    @Test fun hostMatchesHandlesTvBoxGlobsAndRegex() {
        assertTrue(AdFilter.hostMatches("svipsvip.ffzy-online5.com", "*.ffzy*"))
        assertTrue(AdFilter.hostMatches("vip.lz-cdn14.com", "vip.lz*"))
        assertTrue(AdFilter.hostMatches("v.cdnlz14.com", ".cdnlz*"))
        assertTrue(AdFilter.hostMatches("cdn.wlcdn88.com", "cdn.wl*"))
        assertTrue(AdFilter.hostMatches("play.boku.tv", ".*boku.*"))
        assertFalse(AdFilter.hostMatches("play.example.com", "*.ffzy*"))
    }

    @Test fun stripsDurationMatchedDiscontinuityAdBlock() {
        val main1 = (1..20).map { 10.0 to "seg_%03d.ts".format(it) }
        val ad = listOf(8.02 to "ad_1.ts", 10.0 to "ad_2.ts", 7.0466 to "ad_3.ts") // sum = 25.0666 (非凡)
        val main2 = (21..40).map { 10.0 to "seg_%03d.ts".format(it) }
        val raw = vodPlaylist("" to main1, "" to ad, "" to main2)

        val cleaned = AdFilter.cleanM3u8("https://vip.ffzy-play.com/2026/index.m3u8", raw)
        assertFalse(cleaned.contains("ad_1.ts"))
        assertFalse(cleaned.contains("ad_2.ts"))
        assertFalse(cleaned.contains("ad_3.ts"))
        assertTrue(cleaned.contains("seg_001.ts"))
        assertTrue(cleaned.contains("seg_040.ts"))
        assertTrue(cleaned.contains("#EXT-X-ENDLIST"))
    }

    @Test fun stripsCustomConfigRuleAndPreservesAesKeyAndImplicitIv() {
        // 无显式 IV 的 AES-128 加密流：剔除中间广告后，后续正片分片必须注入原始序列号 IV 防止解密花屏
        val mainKey = """#EXT-X-KEY:METHOD=AES-128,URI="enc.key""""
        val main1 = (1..12).map { 10.0 to "movie_%03d.ts".format(it) } // origSeq 0..11
        val ad = listOf(5.0 to "sponsor_1.ts", 5.0099 to "sponsor_2.ts") // origSeq 12..13
        val main2 = (13..24).map { 10.0 to "movie_%03d.ts".format(it) } // origSeq 14..25
        val raw = vodPlaylist(
            "" to main1,
            "#EXT-X-KEY:METHOD=NONE" to ad,
            mainKey to main2,
            key = mainKey,
        )
        val rules = listOf(AdRule("海外看", listOf("haiwaikan"), listOf("10.0099")))
        val res = AdFilter.cleanM3u8Result("https://cdn.haiwaikan.com/vod/index.m3u8", raw, rules)
        assertTrue(res.modified)
        assertEquals(2, res.removedSegments)
        assertFalse(res.content.contains("sponsor_1.ts"))
        assertFalse(res.content.contains("METHOD=NONE"))
        assertTrue(res.content.contains("enc.key"))
        assertTrue(res.content.contains("IV=0x0000000000000000000000000000000e")) // origSeq 14 == 0xe
        assertTrue(res.content.contains("IV=0x0000000000000000000000000000000f")) // origSeq 15 == 0xf
        assertTrue(res.content.contains("movie_001.ts"))
        assertTrue(res.content.contains("movie_024.ts"))
    }

    @Test fun stripsShortDramaRepeatedAndMethodNoneAndPreRollAds() {
        // 1. 短剧 <180s（实测魔都 176.9s）：重复广告块 + METHOD=NONE 必须全部清掉
        val m1 = (1..30).map { 2.0 to "/20260805/abc/hls/main%03d.ts".format(it) }
        val ad = listOf(
            3.0 to "/20261229/ad/hls/Er9xV1MM.ts",
            3.0 to "/20261229/ad/hls/zb596feM.ts",
            5.0 to "/20261229/ad/hls/Caoml1qk.ts",
            3.0 to "/20261229/ad/hls/1Rl2WGFL.ts",
            3.64 to "/20261229/ad/hls/fzE7Cif8.ts",
        )
        val m2 = (31..55).map { 2.0 to "/20260805/abc/hls/main%03d.ts".format(it) }
        val shortDrama = vodPlaylist("" to m1, "#EXT-X-KEY:METHOD=NONE" to ad, "" to m2, "#EXT-X-KEY:METHOD=NONE" to ad)
        val resShort = AdFilter.cleanM3u8Result("https://play.modujx17.com/index.m3u8", shortDrama)
        assertEquals(10, resShort.removedSegments)
        assertEquals(2, resShort.removedBlocks)
        assertFalse(resShort.content.contains("Er9xV1MM.ts"))
        assertTrue(resShort.content.contains("main001.ts"))
        assertTrue(resShort.content.contains("main055.ts"))

        // 2. ikun 实测形态：片头 block[0] 即为广告，中段重复出现
        val ikun = vodPlaylist("#EXT-X-KEY:METHOD=NONE" to ad, "" to m1, "#EXT-X-KEY:METHOD=NONE" to ad, "" to m2)
        val resIkun = AdFilter.cleanM3u8Result("https://bfikuncdn.com/20261022/KJFh/index.m3u8", ikun)
        assertEquals(10, resIkun.removedSegments)
        assertFalse(resIkun.content.contains("Er9xV1MM.ts"))
        assertTrue(resIkun.content.contains("main001.ts"))
    }

    @Test fun stripsSameDirectoryLongHashQuantumAds() {
        // 量子实测形态：同目录下正片为短文件名，广告切片为 18+ 位随机 hex 哈希
        val main1 = (1..20).map { 4.0 to "000%02d.ts".format(it) }
        val ad = listOf(
            6.433333 to "9a8b7c6d5e4f3a2b1c0d9e.ts",
            6.0 to "1f2e3d4c5b6a7980fedcba.ts",
        )
        val main2 = (21..40).map { 4.0 to "000%02d.ts".format(it) }
        val raw = vodPlaylist("" to main1, "" to ad, "" to main2)

        val cleaned = AdFilter.cleanM3u8("https://v.cdnlz14.com/20261201/abc/index.m3u8", raw)
        assertFalse(cleaned.contains("9a8b7c6d5e4f3a2b1c0d9e.ts"))
        assertFalse(cleaned.contains("1f2e3d4c5b6a7980fedcba.ts"))
        assertTrue(cleaned.contains("00001.ts"))
        assertTrue(cleaned.contains("00040.ts"))
    }

    @Test fun stripsHeuristicForeignDirAdSpliceOnUnknownHost() {
        val main1 = (1..20).map { 10.0 to "https://cdn.movie.test/ep1/chunk_%03d.ts".format(it) }
        val ad = (1..4).map { 6.0 to "https://promo.other.test/insert/p%d.ts".format(it) }
        val main2 = (21..40).map { 10.0 to "https://cdn.movie.test/ep1/chunk_%03d.ts".format(it) }
        val raw = vodPlaylist("" to main1, "" to ad, "" to main2)

        val cleaned = AdFilter.cleanM3u8("https://unknown-site.test/ep1/index.m3u8", raw)
        assertFalse(cleaned.contains("promo.other.test"))
        assertTrue(cleaned.contains("chunk_001.ts"))
        assertTrue(cleaned.contains("chunk_040.ts"))
    }

    @Test fun neverStripsMultiDiscontinuityNormalStreamOrMasterOrLiveOrExcessive() {
        // 负样本（无水印资源实测形态）：大量同目录、同 10 位随机文件名、无 METHOD=NONE、无重复的正常 DISCONTINUITY 分块，必须 0 误伤
        val normalBlocks = (0 until 12).map { bi ->
            "" to (0 until 10).map { si -> 2.0 to "/video/2000k_1080/hls/AbCdEf%02d%02d.ts?sign=tok$bi$si".format(bi, si) }
        }.toTypedArray()
        val normalRaw = vodPlaylist(*normalBlocks)
        val resNormal = AdFilter.cleanM3u8Result("https://v16.wsyzym3u8.com/video/2000k_1080/hls/index.m3u8", normalRaw)
        assertFalse(resNormal.modified)
        assertEquals(normalRaw, resNormal.content)

        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=4000000,RESOLUTION=1920x1080
            1080p/index.m3u8
        """.trimIndent()
        assertEquals(master, AdFilter.cleanM3u8("https://vip.ffzy.test/index.m3u8", master))

        // 无 ENDLIST 的直播流不做启发式剔除
        val live = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXTINF:6.0,
            https://live.test/a/1.ts
            #EXT-X-DISCONTINUITY
            #EXTINF:6.0,
            https://live.test/b/2.ts
        """.trimIndent()
        assertEquals(live, AdFilter.cleanM3u8("https://live.test/ch1.m3u8", live))

        // 安全护栏：超过 30% 切片被命中时必须原样回退，绝不误伤正片
        val shortVideo = vodPlaylist(
            "" to (1..3).map { 10.0 to "seg_%d.ts".format(it) },
            "" to (1..3).map { 8.355533 to "other_%d.ts".format(it) }, // sum = 25.0666, 占 50%
        )
        assertEquals(shortVideo, AdFilter.cleanM3u8("https://vip.ffzy.test/short.m3u8", shortVideo))
    }

    @Test fun configLoaderExtractsOnlyM3u8AdRulesAndProtectsKeyLines() {
        val json = """
            {
              "sites": [],
              "ads": ["ad.custom.test"],
              "rules": [
                {"name": "proxy", "hosts": ["youtube.com"]},
                {"name": "磁力广告", "hosts": ["magnet"], "regex": ["更多", "直播"]},
                {"name": "海外看", "hosts": ["haiwaikan"], "regex": ["10.0099", "16.0599"]},
                {"name": "量子广告", "hosts": ["vip.lz*"], "regex": ["#EXT-X-DISCONTINUITY\\n#EXTINF:6.433333,[\\s\\S]*?#EXT-X-DISCONTINUITY"]},
                {"name": "qihubf", "hosts": ["qihubf"], "regex": ["#EXT-X-DISCONTINUITY\\r*\\n*#EXT-X-KEY:METHOD=NONE\\r*\\n*#EXTINF:2,[\\s\\S]*?#EXT-X-DISCONTINUITY\\r*\\n*#EXT-X-KEY:METHOD=AES-128"]},
                {"name": "火山嗅探", "hosts": ["huoshan.com"], "regex": ["item_id="]},
                {"name": "夜市点击", "hosts": ["yeslivetv.com"], "script": ["click()"]}
              ]
            }
        """.trimIndent()
        val cfg = ConfigLoader.parse("https://example.com/cfg.json", json)
        assertEquals(listOf("海外看", "量子广告", "qihubf"), cfg.rules.map { it.name })
        assertEquals(listOf("10.0099", "16.0599"), cfg.rules[0].regex)

        // 验证 qihubf 末尾带 #EXT-X-KEY:METHOD=AES-128 的社区正则不会把正片 KEY 行截断成残缺 `,URI="..."`
        val mainKey = """#EXT-X-KEY:METHOD=AES-128,URI="/k.key",IV=0x00000000000000000000000000000000"""
        val rawQihu = vodPlaylist(
            "" to (1..15).map { 2.0 to "/main/m%02d.ts".format(it) },
            "#EXT-X-KEY:METHOD=NONE" to listOf(2.0 to "/ad/a1.ts", 2.0 to "/ad/a2.ts"),
            mainKey to (16..30).map { 2.0 to "/main/m%02d.ts".format(it) },
            key = mainKey,
        )
        val cleanedQihu = AdFilter.cleanM3u8("https://play.qihubf.com/index.m3u8", rawQihu, cfg.rules)
        assertFalse(cleanedQihu.contains("/ad/a1.ts"))
        assertFalse(cleanedQihu.lines().any { it.trim().startsWith(",URI=") })
        assertTrue(cleanedQihu.contains("""URI="/k.key""""))

        val mergedHosts = AdFilter.adHosts(cfg.ads, enabled = true)
        assertTrue("ad.custom.test" in mergedHosts)
        assertTrue("doubleclick.net" in mergedHosts)
        assertTrue(AdFilter.adHosts(cfg.ads, enabled = false).isEmpty())
    }

    @OptIn(UnstableApi::class)
    @Test fun dataSourceFiltersProxyRedirectedCachedM3u8AndPassesBinaryThrough() {
        val main1 = (1..15).map { 10.0 to "seg_%03d.ts".format(it) }
        val ad = listOf(8.02 to "ad_1.ts", 10.0 to "ad_2.ts", 7.0466 to "ad_3.ts")
        val main2 = (16..30).map { 10.0 to "seg_%03d.ts".format(it) }
        val rawM3u8 = vodPlaylist("" to main1, "" to ad, "" to main2).toByteArray(Charsets.UTF_8)

        // 1. 模拟 302 重定向 + 无 .m3u8 后缀 + 空响应头（模拟 SimpleCache 缓存命中 / 本地代理）
        var callbackHits = 0
        var pos1 = 0
        val res1 = AdFilterDataSourceFactory.processStream(
            effectiveUrl = "https://vip.ffzy-play.com/2026/playlist",
            originalUrl = "http://127.0.0.1:9978/proxy?do=test&id=1",
            headers = emptyMap(),
            contentLength = rawM3u8.size.toLong(),
            readChunk = { buf, off, len ->
                if (pos1 >= rawM3u8.size) C.RESULT_END_OF_INPUT
                else {
                    val n = minOf(len, rawM3u8.size - pos1)
                    System.arraycopy(rawM3u8, pos1, buf, off, n)
                    pos1 += n
                    n
                }
            },
            fallbackTail = ByteArrayInputStream(ByteArray(0)),
            rulesProvider = { emptyList() },
            onFiltered = { if (it.modified) callbackHits++ },
        )
        assertNotNull(res1)
        val outText = res1!!.first.readBytes().toString(Charsets.UTF_8)
        assertFalse(outText.contains("ad_1.ts"))
        assertTrue(outText.contains("seg_001.ts"))
        assertEquals(1, callbackHits)

        // 2. 模拟无后缀二进制 MPEG-TS 流（0x47 开头），必须零字节损耗原样透传
        val binary = ByteArray(1024) { i -> if (i % 188 == 0) 0x47.toByte() else (i and 0xFF).toByte() }
        val binStream = ByteArrayInputStream(binary)
        val res2 = AdFilterDataSourceFactory.processStream(
            effectiveUrl = "https://cdn.example/chunk/99123",
            originalUrl = "https://cdn.example/chunk/99123",
            headers = mapOf("Content-Type" to listOf("application/octet-stream")),
            contentLength = binary.size.toLong(),
            readChunk = { buf, off, len ->
                val n = binStream.read(buf, off, len)
                if (n < 0) C.RESULT_END_OF_INPUT else n
            },
            fallbackTail = binStream,
            rulesProvider = { emptyList() },
        )
        assertNotNull(res2)
        assertArrayEquals(binary, res2!!.first.readBytes())

        // 3. 明确的 .ts 切片或 .jpeg 切片直接返回 null（零窥探直通）
        assertNull(
            AdFilterDataSourceFactory.processStream(
                effectiveUrl = "https://cdn.example/video/00001.ts",
                originalUrl = "https://cdn.example/video/00001.ts",
                headers = emptyMap(),
                contentLength = 500_000L,
                readChunk = { _, _, _ -> error("must not read .ts") },
                fallbackTail = ByteArrayInputStream(ByteArray(0)),
                rulesProvider = { emptyList() },
            ),
        )
    }
}
