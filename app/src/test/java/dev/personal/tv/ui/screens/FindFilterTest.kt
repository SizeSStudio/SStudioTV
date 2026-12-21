package dev.personal.tv.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FindFilterTest {
    @Test fun defaultFilterShowsDefaultSortAndNoReset() {
        val f = FindFilter(kind = 1, list = 0, genre = 0, region = 0, year = 0, score = 0)
        assertFalse(f.hasActiveFilters)
        assertTrue(f.activeSummary().isEmpty())
        assertEquals("筛选 · 近期热门", f.buttonLabel())
    }

    @Test fun sortOnlyChangeActivatesSummary() {
        val f = FindFilter(kind = 0, list = 1, genre = 0, region = 0, year = 0, score = 0)
        assertTrue(f.hasActiveFilters)
        assertEquals(listOf("高分"), f.activeSummary())
        assertEquals("筛选 · 高分", f.buttonLabel())
    }

    @Test fun combinedFiltersFormatConciseButtonSummary() {
        val genreIdx = GENRES.indexOf("悬疑")
        val regionIdx = REGIONS.indexOf("美国")
        val yearIdx = YEARS.indexOf("2025")
        val scoreIdx = SCORES.indexOfFirst { it.second == 8f }
        val f = FindFilter(kind = 0, list = 0, genre = genreIdx, region = regionIdx, year = yearIdx, score = scoreIdx)
        assertTrue(f.hasActiveFilters)
        assertEquals(listOf("悬疑", "美国", "2025", "8分+"), f.activeSummary())
        assertEquals("筛选 · 悬疑 · 美国 · 2025 · 8分+", f.buttonLabel())
    }

    @Test fun combinedFiltersWithNonDefaultSortIncludeSortFirst() {
        val genreIdx = GENRES.indexOf("科幻")
        val scoreIdx = SCORES.indexOfFirst { it.second == 9f }
        val f = FindFilter(kind = 0, list = 3, genre = genreIdx, region = 0, year = 0, score = scoreIdx)
        assertEquals("筛选 · 综合 · 科幻 · 9分+", f.buttonLabel())
    }
}
