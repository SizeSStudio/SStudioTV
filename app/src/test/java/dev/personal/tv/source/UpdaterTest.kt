package dev.personal.tv.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test fun versions() {
        assertTrue(Updater.newer("0.9.5", "0.9.4"))
        assertTrue(Updater.newer("0.9.10", "0.9.9"))
        assertTrue(Updater.newer("1.0", "0.9.9"))
        assertTrue(Updater.newer("0.9.4.1", "0.9.4"))
        assertFalse(Updater.newer("0.9.4", "0.9.4"))
        assertFalse(Updater.newer("0.9.3", "0.9.4"))
        assertFalse(Updater.newer("0.9", "0.9.0"))
    }

    @Test fun parseReleaseApiUsesOfficialDownloadUrlAndRejectsUntrustedAssetHost() {
        val officialJson = """
            {
              "tag_name": "v0.9.26",
              "assets": [
                {
                  "name": "SStudioTV-0.9.26.apk",
                  "browser_download_url": "https://github.com/SizeSStudio/SStudioTV/releases/download/v0.9.26/SStudioTV-0.9.26.apk"
                }
              ]
            }
        """.trimIndent()
        val (tag1, url1) = Updater.parseReleaseApi(officialJson)
        assertEquals("v0.9.26", tag1)
        assertEquals("https://github.com/SizeSStudio/SStudioTV/releases/download/v0.9.26/SStudioTV-0.9.26.apk", url1)

        // 若第三方镜像篡改了 browser_download_url 域名，强制回退到官方 release 下载地址，再由下载阶段拼镜像并校验签名证书
        val hijackedJson = """
            {
              "tag_name": "v0.9.26",
              "assets": [
                {
                  "name": "SStudioTV-0.9.26.apk",
                  "browser_download_url": "https://evil.example/SStudioTV-0.9.26.apk"
                }
              ]
            }
        """.trimIndent()
        val (tag2, url2) = Updater.parseReleaseApi(hijackedJson)
        assertEquals("v0.9.26", tag2)
        assertEquals("https://github.com/SizeSStudio/SStudioTV/releases/download/v0.9.26/SStudioTV-0.9.26.apk", url2)
    }

    @Test fun downloadOrderPrioritizesFastestWinningMirror() {
        val ordered = Updater.downloadOrder("https://gh-proxy.com/")
        assertEquals("https://gh-proxy.com/", ordered.first())
        assertEquals(Updater.MIRRORS.size, ordered.size)
        assertEquals(Updater.MIRRORS.toSet(), ordered.toSet())
    }
}
