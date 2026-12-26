package dev.personal.tv.data

import com.google.gson.JsonParser
import dev.personal.tv.ui.screens.FindPage
import dev.personal.tv.ui.screens.buildYears
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubanTest {

    @Test fun cacheValidationRejectsErrorJsonAndEmptyRequiredLists() {
        val errJson = JsonParser.parseString("""{"code":112,"msg":"rate_limit_exceeded","localized_message":"请求太频繁"}""")
        assertFalse(Douban.isCacheableResponse(errJson, requireNonEmptyList = false))
        assertFalse(Douban.isCacheableResponse(errJson, requireNonEmptyList = true))

        val emptyList = JsonParser.parseString("""{"items":[],"total":0}""")
        assertTrue(Douban.isCacheableResponse(emptyList, requireNonEmptyList = false))
        assertFalse(Douban.isCacheableResponse(emptyList, requireNonEmptyList = true))

        val validList = JsonParser.parseString("""{"items":[{"id":"1","title":"云初令"}]}""")
        assertTrue(Douban.isCacheableResponse(validList, requireNonEmptyList = true))

        val validDetail = JsonParser.parseString("""{"id":"1","title":"云初令","type":"tv"}""")
        assertTrue(Douban.isCacheableResponse(validDetail, requireNonEmptyList = false))
    }

    @Test fun parseSearchSubjectsMapsTvAndMovieWithPosterUpgrade() {
        val json = JsonParser.parseString(
            """
            {
              "subjects": [
                {
                  "id": "34607563",
                  "title": "第二个信号",
                  "rate": "9.1",
                  "cover": "https://img9.doubanio.com/view/photo/s_ratio_poster/public/p2937733355.jpg",
                  "episodes_info": "更新至12集"
                },
                {
                  "id": "37854570",
                  "title": "无评分新剧",
                  "rate": "",
                  "cover": "https://img3.doubanio.com/view/photo/s_ratio_poster/public/p123.jpg",
                  "episodes_info": "24集全"
                }
              ]
            }
            """.trimIndent(),
        )
        val list = Douban.parseSearchSubjects(json, "tv")
        assertEquals(2, list.size)

        val first = list[0]
        assertEquals("34607563", first.id)
        assertEquals("第二个信号", first.name)
        assertEquals(9.1f, first.score)
        assertEquals("https://img9.doubanio.com/view/photo/m_ratio_poster/public/p2937733355.jpg", first.poster)
        assertEquals(12, first.airedEps)
        assertEquals("更新中", first.schedule)

        val second = list[1]
        assertNull(second.score)
        assertEquals(24, second.totalEps)
        assertEquals(24, second.airedEps)
        assertNull(second.schedule)
    }

    @Test fun parseNewSearchSubjectsMapsMetadata() {
        val json = JsonParser.parseString(
            """
            {
              "data": [
                {
                  "id": "37069655",
                  "title": "云初令",
                  "rate": "6.3",
                  "cover": "https://img3.doubanio.com/view/photo/s_ratio_poster/public/p2936060033.jpg",
                  "directors": ["朱锐斌"],
                  "casts": ["虞书欣", "张云龙"]
                }
              ]
            }
            """.trimIndent(),
        )
        val list = Douban.parseNewSearchSubjects(json, "tv")
        assertEquals(1, list.size)
        assertEquals("37069655", list[0].id)
        assertEquals(6.3f, list[0].score)
        assertEquals("朱锐斌", list[0].director)
        assertEquals(listOf("虞书欣", "张云龙"), list[0].cast)
        assertEquals("https://img3.doubanio.com/view/photo/m_ratio_poster/public/p2936060033.jpg", list[0].poster)
    }

    @Test fun buildFallbackRecommendQuerySeparatesGenresCountriesAndYearRange() {
        val q = Douban.buildFallbackRecommendQuery(
            type = "tv",
            tags = listOf("电视剧", "悬疑", "中国大陆", "2026"),
            sort = "R",
            start = 0,
            count = 60,
            minScore = 7.5f,
        )
        assertEquals("R", q["sort"])
        assertEquals("7.5,10", q["range"])
        assertEquals("电视剧", q["tags"])
        assertEquals("悬疑", q["genres"])
        assertEquals("中国大陆", q["countries"])
        assertEquals("2026,2026", q["year_range"])
        assertEquals("0", q["start"])
        assertEquals("60", q["limit"])

        val qDecade = Douban.buildFallbackRecommendQuery(
            type = "movie",
            tags = listOf("电影", "华语", "90年代"),
            sort = "U",
            start = 60,
            count = 60,
            minScore = 0f,
        )
        assertEquals("电影,华语", qDecade["tags"])
        assertEquals("1990,1999", qDecade["year_range"])
        assertEquals("0,10", qDecade["range"])
        assertNull(qDecade["countries"])
    }

    @Test fun findPageStalenessRespectsSortTtlAndDynamicYears() {
        val page = FindPage()
        assertFalse(page.isStale("U", nowMs = 100_000L))
        page.loadedAt = 1_000_000L
        // U / R: 30 min TTL
        assertFalse(page.isStale("U", nowMs = 1_000_000L + 29 * 60_000L))
        assertTrue(page.isStale("U", nowMs = 1_000_000L + 31 * 60_000L))
        assertTrue(page.isStale("R", nowMs = 1_000_000L + 31 * 60_000L))
        // S / T: 2 hour TTL
        assertFalse(page.isStale("S", nowMs = 1_000_000L + 90 * 60_000L))
        assertTrue(page.isStale("S", nowMs = 1_000_000L + 125 * 60_000L))

        val years2027 = buildYears(2027)
        assertEquals("全部年代", years2027[0])
        assertEquals("2027", years2027[1])
        assertEquals("2026", years2027[2])
    }
}
