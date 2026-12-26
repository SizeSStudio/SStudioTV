package dev.personal.tv.source

import okio.ByteString.Companion.decodeBase64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolExtensionsTest {

    // ------------------------------------------------------------ 外挂字幕 subs 解析

    @Test
    fun parseSubsSupportsStandardAndVariantFieldsAndDeduplicates() {
        val json = """
            {
              "url": "https://cdn.example.com/movie.m3u8",
              "parse": 0,
              "subs": [
                {"url": "https://cdn.example.com/zh.srt", "name": "中文字幕", "lang": "zh-CN", "format": "srt"},
                {"src": "//cdn.example.com/en.ass?token=1", "label": "English ASS", "language": "en", "mime": "ass"},
                {"url": "https://cdn.example.com/zh.srt", "name": "重复应去重"},
                {"url": "https://cdn.example.com/sub.vtt"},
                {"url": "ftp://ignored.example.com/bad.srt", "name": "非HTTP忽略"}
              ]
            }
        """.trimIndent()

        val info = VodJson.play(json, "")
        assertEquals(3, info.subs.size)

        assertEquals("https://cdn.example.com/zh.srt", info.subs[0].url)
        assertEquals("中文字幕", info.subs[0].name)
        assertEquals("zh-CN", info.subs[0].lang)
        assertEquals("application/x-subrip", info.subs[0].mimeType())

        assertEquals("https://cdn.example.com/en.ass?token=1", info.subs[1].url)
        assertEquals("English ASS", info.subs[1].name)
        assertEquals("en", info.subs[1].lang)
        assertEquals("text/x-ssa", info.subs[1].mimeType())

        assertEquals("https://cdn.example.com/sub.vtt", info.subs[2].url)
        assertEquals("外挂字幕 4", info.subs[2].name)
        assertEquals("text/vtt", info.subs[2].mimeType())
    }

    @Test
    fun parseSubsSupportsSingleObjectAndExplicitMime() {
        val json = """
            {
              "url": "https://cdn.example.com/video.mp4",
              "sub": {"url": "https://cdn.example.com/cap?id=9", "title": "双语", "format": "text/vtt"}
            }
        """.trimIndent()
        val info = VodJson.play(json, "")
        assertEquals(1, info.subs.size)
        assertEquals("双语", info.subs[0].name)
        assertEquals("text/vtt", info.subs[0].mimeType())
    }

    // ------------------------------------------------------------ 两级多仓 storeHouse 展开

    @Test
    fun expandDepotsUnpacksStoreHouseWithNestedUrlsAndSingleConfigAndGuardsCycles() {
        val rootUrl = "https://example.com/dc.json"
        val rootJson = """
            {
              "storeHouse": [
                {"sourceName": "主仓A", "sourceUrl": "./subA.json"},
                {"sourceName": "单仓B", "sourceUrl": "https://other.example.com/single.json"},
                {"sourceName": "坏仓C", "sourceUrl": "https://broken.example.com/dead.json"},
                {"sourceName": "自引用环", "sourceUrl": "https://example.com/dc.json"}
              ]
            }
        """.trimIndent()

        val remote = mapOf(
            "https://example.com/subA.json" to """
                {
                  "urls": [
                    {"name": "线路1", "url": "./line1.json"},
                    {"name": "线路2", "url": "https://cdn.example.com/line2.json"}
                  ]
                }
            """.trimIndent(),
            "https://other.example.com/single.json" to """
                {
                  "sites": [
                    {"key": "demo", "name": "演示站", "type": 1, "api": "https://api.example.com/vod"}
                  ]
                }
            """.trimIndent(),
        )

        val lines = ConfigLoader.expandDepots(rootUrl, rootJson) { u ->
            remote[u] ?: error("network fail: $u")
        }
        assertEquals(
            listOf(
                "主仓A · 线路1" to "https://example.com/line1.json",
                "主仓A · 线路2" to "https://cdn.example.com/line2.json",
                "单仓B" to "https://other.example.com/single.json",
            ),
            lines,
        )
    }

    @Test
    fun expandDepotsStillHandlesSingleLevelUrlsAndDeduplicates() {
        val rootUrl = "https://example.com/multi.json"
        val json = """
            {
              "urls": [
                {"name": "线路A", "url": "./a.json"},
                {"name": "线路A重复", "url": "https://example.com/a.json"}
              ]
            }
        """.trimIndent()
        val lines = ConfigLoader.expandDepots(rootUrl, json) { error("should not fetch") }
        assertEquals(listOf("线路A" to "https://example.com/a.json"), lines)
    }

    // ------------------------------------------------------------ type=4 远程 HTTP Spider

    @Test
    fun siteCfgRecognizesHttpType4AsRemoteAndRejectsNonHttp() {
        val cfg = ConfigLoader.parse(
            "https://example.com/tv.json",
            """
            {
              "sites": [
                {"key": "t4_ok", "name": "远程T4", "type": 4, "api": "https://t4.example.com/spider/demo"},
                {"key": "t4_bad", "name": "非法T4", "type": 4, "api": "csp_Fake"}
              ]
            }
            """.trimIndent(),
        )
        assertEquals(SiteKind.REMOTE, cfg.sites[0].kind)
        assertTrue(cfg.sites[0].kind.supported)
        assertEquals(SiteKind.OTHER, cfg.sites[1].kind)
        assertFalse(cfg.sites[1].kind.supported)
    }

    @Test
    fun t4CategoryParamsEncodesFiltersAsBase64JsonAndFallsBackToSiteExt() {
        val withFilters = VodJson.t4CategoryParams(
            tid = "1",
            page = 2,
            extend = mapOf("year" to "2025", "area" to "中国大陆", "empty" to ""),
            siteExt = "ignored_when_filter_active",
        ).toMap()

        assertEquals("detail", withFilters["ac"])
        assertEquals("1", withFilters["t"])
        assertEquals("2", withFilters["pg"])
        assertEquals("true", withFilters["filter"])
        val decoded = withFilters["ext"]!!.decodeBase64()!!.utf8()
        assertEquals("""{"area":"中国大陆","year":"2025"}""", decoded)
        assertFalse(withFilters.containsKey("extend"))

        val noFilters = VodJson.t4CategoryParams(
            tid = "2",
            page = 1,
            extend = emptyMap(),
            siteExt = "token=abc",
        ).toMap()
        assertFalse(noFilters.containsKey("ext"))
        assertEquals("token=abc", noFilters["extend"])
    }
}
