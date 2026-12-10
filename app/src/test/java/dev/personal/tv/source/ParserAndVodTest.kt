package dev.personal.tv.source

import dev.personal.tv.ui.screens.PlaySession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserAndVodTest {
    @Test fun vodPlayNormalizesProtocolRelativeAndMultiQualityString() {
        val p1 = VodJson.play(
            """{"url":"//cdn.example.com/a.m3u8","user-agent":"CustomUA","referer":"https://site.test/"}""",
            "https://fallback.test/",
        )
        assertEquals("https://cdn.example.com/a.m3u8", p1.url)
        assertEquals("CustomUA", p1.headers["User-Agent"])
        assertEquals("https://site.test/", p1.headers["Referer"])

        val p2 = VodJson.play(
            """{"url":"1080P${'$'}https://cdn1.test/1080.m3u8#720P${'$'}https://cdn2.test/720.m3u8"}""",
            "https://fallback.test/",
        )
        assertEquals("https://cdn1.test/1080.m3u8", p2.url)
        assertEquals(listOf("https://cdn2.test/720.m3u8"), p2.alternatives)
    }

    @Test fun snifferMatchesShortMediaAndRejectsNonMedia() {
        assertTrue(Sniffer.isMedia("http://a.cn/1.m3u8"))
        assertTrue(Sniffer.isMedia("https://cdn.example.com/video/stream.mp4#t=10"))
        assertTrue(Sniffer.isMedia("https://cdn.example.com/clip.webm?token=abc"))
        assertFalse(Sniffer.isMedia("https://parse.test/?url=https://cdn.test/a.m3u8"))
        assertFalse(Sniffer.isMedia("https://cdn.test/error.html"))
        assertTrue(Sniffer.isNotMedia("https://cdn.test/error.php?x=1"))
    }

    @Test fun parserRejectsHtmlAndNormalizesProtocolRelativeUrl() {
        assertNull(Parser.parseJsonResponse("p1", """{"code":200,"url":"https://bad.test/error.html"}""", "https://src.test/1"))
        assertNull(Parser.parseJsonResponse("p1", """{"code":200,"url":"https://src.test/1"}""", "https://src.test/1"))
        val ok = Parser.parseJsonResponse(
            "p2",
            """{"data":{"url":"//v.cdn.test/index.m3u8","headers":{"Referer":"https://ref.test/"}}}""",
            "https://src.test/1",
        )
        assertNotNull(ok)
        assertEquals("https://v.cdn.test/index.m3u8", ok!!.info.url)
        assertEquals("https://ref.test/", ok.info.headers["Referer"])
    }

    @Test fun classifyProbeHandlesBomHlsAndRejectsErrorResponses() {
        assertEquals("hls", PlaySession.classifyProbe(200, "application/octet-stream", "\uFEFF#EXTM3U\n#EXT-X-VERSION:3"))
        assertEquals("dash", PlaySession.classifyProbe(200, "application/dash+xml", "<MPD></MPD>"))
        assertEquals("html", PlaySession.classifyProbe(200, "text/html; charset=utf-8", "<!DOCTYPE html><html></html>"))
        assertEquals("bad", PlaySession.classifyProbe(403, "text/plain", "Forbidden"))
        assertEquals("bad", PlaySession.classifyProbe(200, "application/json", """{"code":404,"msg":"expired"}"""))
        assertNull(PlaySession.classifyProbe(200, "video/mp4", "\u0000\u0000\u0000\u0018ftypmp42"))
    }
}
