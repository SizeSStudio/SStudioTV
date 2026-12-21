package dev.personal.tv.data

import dev.personal.tv.source.Episode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeTest {
    private fun eps(vararg n: String) = n.map { Episode(it, "u/$it") }
    private val show = Title("1", "奔跑吧", 2024, "", Kind.VARIETY, emptyList(), null, totalEps = 12, airedEps = 6)
    private val drama = Title("2", "繁花", 2023, "", Kind.SERIES, emptyList(), null, totalEps = 30, airedEps = 30, full = true)
    private val airingDrama = Title("3", "连载剧", 2026, "", Kind.SERIES, emptyList(), null, totalEps = 30, airedEps = 12, schedule = "每晚更新", full = true)
    private val movie = Title("4", "漫长的告白", 2022, "", Kind.MOVIE, emptyList(), null, dtype = "movie", totalEps = 1, airedEps = 1, full = true)
    private val singleEp = Title("5", "单集特别篇", 2025, "", Kind.DOC, emptyList(), null, dtype = "tv", totalEps = 1, airedEps = 1, full = true)
    private val partialSeries = Title("6", "新剧未拉详情", 2026, "", Kind.SERIES, emptyList(), null, dtype = "tv", totalEps = 1, airedEps = 1, full = false)
    private fun prog(ep: Int, name: String?, done: Boolean, named: Boolean? = null, next: String? = null) =
        Progress("x", ep, if (done) 3000 else 600, 3000, 0, "s|f", false, name, named, next)
    private fun fmt(sec: Int) = "%02d:%02d".format(sec / 60, sec % 60)

    @Test fun namedShowGoesToNextByName() {
        val line = eps("第1期", "第1期加更", "第2期", "第2期花絮", "第3期", "第4期")
        // 看完「第3期」（线路里第 5 个）：下一个是「第4期」，不是按位置 +1 跳到第 6 期
        val tg = Resume.target(show, prog(5, "第3期", true, named = true), line)!!
        assertEquals("第4期", tg.name)
        assertEquals(false, tg.resume)
        // 跳过花絮
        assertEquals("第3期", Resume.target(show, prog(3, "第2期", true, named = true), line)!!.name)
    }

    @Test fun coldStartUsesSavedNextName() {
        // 线路还没搜（冷启动、换了片源）：用存进度时算好的下一集，不重播同一期
        val tg = Resume.target(show, prog(5, "第3期", true, named = true, next = "第3期加更"), null)!!
        assertEquals("第3期加更", tg.name)
        // 不知道下一集、又是按名字的：交给详情页
        assertNull(Resume.target(show, prog(5, "第3期", true, named = true), null))
    }

    @Test fun unfinishedResumesSameEpisode() {
        val tg = Resume.target(drama, prog(7, "第07集", false), null)!!
        assertEquals(7, tg.ep)
        assertEquals(true, tg.resume)
    }

    @Test fun seriesFallsBackToDoubanCount() {
        assertEquals(8, Resume.target(drama, prog(7, "第07集", true, named = false), null)!!.ep)
        assertNull(Resume.target(drama, prog(30, "第30集", true, named = false), null))
        // 线路里第 8 集前面夹着彩蛋
        val line = eps("第07集", "第07集彩蛋", "第08集")
        val tg = Resume.target(drama, prog(7, "第07集", true, named = false), line)!!
        assertEquals("第08集", tg.name)
        assertEquals(8, tg.ep)
    }

    @Test fun progressFractionClamped() {
        assertEquals(0f, Progress("a", 1, -10, 100, 0).fraction, 1e-6f)
        assertEquals(0f, Progress("a", 1, 50, 0, 0).fraction, 1e-6f)
        assertEquals(1f, Progress("a", 1, 500, 100, 0).fraction, 1e-6f)
        assertEquals(0.5f, Progress("a", 1, 50, 100, 0).fraction, 1e-6f)
    }

    @Test fun endingCreditsMarksEpisodeFinishedAndAdvancesNext() {
        // 45 分钟电视剧，最后 2 分 30 秒内退出片尾应直接判定看完并切下一集
        assertEquals(150, Progress.endingWindowSec(2700))
        assertEquals(90, Progress.endingWindowSec(900))
        assertEquals(45, Progress.endingWindowSec(300))
        assertEquals(5, Progress.endingWindowSec(30))
        assertEquals(0, Progress.endingWindowSec(0))

        val creditsExit = Progress("2", 7, 2560, 2700, 0, "s|f", false, "第07集", false, "第08集")
        assertEquals(true, creditsExit.finishedEp)
        val nextTg = Resume.target(drama, creditsExit, null)!!
        assertEquals(8, nextTg.ep)
        assertEquals("第08集", nextTg.name)
        assertEquals(false, nextTg.resume)

        val midExit = Progress("2", 7, 2400, 2700, 0, "s|f", false, "第07集", false, "第08集")
        assertEquals(false, midExit.finishedEp)
        assertEquals(true, Resume.target(drama, midExit, null)!!.resume)
    }

    @Test fun homeActionsMidEpisodeProvidesContinueAndNext() {
        val p = Progress("2", 7, 1104, 2700, 0, "s|f", false, "第07集", false, "第08集")
        val actions = Resume.homeActions(drama, p, null, ::fmt)
        // 继续播直达第 7 集上次进度
        assertTrue(actions.continueOption.enabled)
        assertEquals("继续播", actions.continueOption.label)
        assertEquals(7, actions.continueOption.target!!.ep)
        assertEquals(1104_000L, actions.continueOption.resumeAtMs)
        assertTrue(actions.continueOption.subtitle.contains("18:24"))
        // 下一集独立解析第 8 集从头起播；未看完当前集时默认焦点留在「继续播」
        assertFalse(actions.defaultFocusNext)
        assertTrue(actions.nextOption.enabled)
        assertEquals(HomeSecondKind.NEXT_EPISODE, actions.nextOption.kind)
        assertEquals("下一集", actions.nextOption.label)
        assertEquals(8, actions.nextOption.target!!.ep)
        assertEquals("第08集", actions.nextOption.target!!.name)
        assertEquals(0L, actions.nextOption.resumeAtMs)
    }

    @Test fun homeActionsCreditsExitKeepsContinueOnCurrentAndNextOnFollowing() {
        // 片尾退出时：「继续播」回到片尾位置，不与「下一集」混淆；默认焦点直接落在「下一集」
        val p = Progress("2", 7, 2560, 2700, 0, "s|f", false, "第07集", false, "第08集")
        val actions = Resume.homeActions(drama, p, null, ::fmt)
        assertTrue(actions.defaultFocusNext)
        assertEquals(7, actions.continueOption.target!!.ep)
        assertEquals(2560_000L, actions.continueOption.resumeAtMs)
        assertTrue(actions.nextOption.enabled)
        assertEquals(HomeSecondKind.NEXT_EPISODE, actions.nextOption.kind)
        assertEquals(8, actions.nextOption.target!!.ep)

        // 彻底播至最后 5 秒内：「继续播」从头重播本集
        val endP = Progress("2", 7, 2698, 2700, 0, "s|f", false, "第07集", false, "第08集")
        val endActions = Resume.homeActions(drama, endP, null, ::fmt)
        assertTrue(endActions.defaultFocusNext)
        assertEquals(7, endActions.continueOption.target!!.ep)
        assertEquals(0L, endActions.continueOption.resumeAtMs)
        assertTrue(endActions.continueOption.subtitle.contains("重播"))
    }

    @Test fun homeActionsLastEpisodeSingleAiringAndFinishedMovieGuideRemoveRecord() {
        // 已是最后一集（无论播到一半还是看完）：直接引导移出继续观看
        val lastProg = Progress("2", 30, 1000, 2700, 0, "s|f", false, "第30集", false, null)
        val lastActions = Resume.homeActions(drama, lastProg, null, ::fmt)
        assertTrue(lastActions.nextOption.enabled)
        assertEquals(HomeSecondKind.REMOVE_RECORD, lastActions.nextOption.kind)
        assertEquals("移出继续观看", lastActions.nextOption.label)
        assertEquals("已是最后一集 · 没有下一集了", lastActions.nextOption.subtitle)
        assertNull(lastActions.nextOption.target)
        assertNotNull(lastActions.nextOption.confirmMessage)

        // 单集作品有观看记录：引导移出继续观看
        val singleProg = Progress("5", 1, 400, 1200, 0)
        val singleActions = Resume.homeActions(singleEp, singleProg, null, ::fmt)
        assertTrue(singleActions.nextOption.enabled)
        assertEquals(HomeSecondKind.REMOVE_RECORD, singleActions.nextOption.kind)
        assertEquals("移出继续观看", singleActions.nextOption.label)
        assertEquals("单集作品 · 没有下一集了", singleActions.nextOption.subtitle)
        assertNotNull(singleActions.nextOption.confirmMessage)

        // 连载中追到最新一集：引导可移出继续观看并明确写明暂无下一集
        val latestProg = Progress("3", 12, 1000, 2700, 0, "s|f", false, "第12集", false, null)
        val latestActions = Resume.homeActions(airingDrama, latestProg, null, ::fmt)
        assertTrue(latestActions.nextOption.enabled)
        assertEquals(HomeSecondKind.REMOVE_RECORD, latestActions.nextOption.kind)
        assertEquals("移出继续观看", latestActions.nextOption.label)
        assertEquals("已追到最新更新 · 暂无下一集", latestActions.nextOption.subtitle)
        assertNotNull(latestActions.nextOption.confirmMessage)

        // 电影已看到片尾 / 看完：引导移出继续观看
        val finishedMovieProg = Progress("4", 1, 5920, 6000, 0)
        assertTrue(finishedMovieProg.finishedEp)
        val finishedMovieActions = Resume.homeActions(movie, finishedMovieProg, null, ::fmt)
        assertTrue(finishedMovieActions.nextOption.enabled)
        assertEquals(HomeSecondKind.REMOVE_RECORD, finishedMovieActions.nextOption.kind)
        assertEquals("移出继续观看", finishedMovieActions.nextOption.label)
        assertEquals("电影已看完 · 没有下一集了", finishedMovieActions.nextOption.subtitle)

        // 电影只看了一半：不误导移除，保持禁用态「电影无分集」
        val midMovieProg = Progress("4", 1, 1800, 6000, 0)
        assertFalse(midMovieProg.finishedEp)
        val midMovieActions = Resume.homeActions(movie, midMovieProg, null, ::fmt)
        assertTrue(midMovieActions.continueOption.enabled)
        assertFalse(midMovieActions.nextOption.enabled)
        assertEquals(HomeSecondKind.DISABLED, midMovieActions.nextOption.kind)
        assertNull(midMovieActions.nextOption.target)
        assertEquals("电影无分集", midMovieActions.nextOption.subtitle)
    }

    @Test fun homeActionsWithoutProgressStartsFromBeginningAndNeverShowsRemove() {
        val hotSeries = Resume.homeActions(drama, null, null, ::fmt)
        assertTrue(hotSeries.continueOption.enabled)
        assertEquals(1, hotSeries.continueOption.target!!.ep)
        assertEquals(0L, hotSeries.continueOption.resumeAtMs)
        assertFalse(hotSeries.nextOption.enabled)
        assertEquals(HomeSecondKind.DISABLED, hotSeries.nextOption.kind)
        assertNull(hotSeries.nextOption.target)

        val hotMovie = Resume.homeActions(movie, null, null, ::fmt)
        assertTrue(hotMovie.continueOption.enabled)
        assertFalse(hotMovie.nextOption.enabled)
        assertEquals(HomeSecondKind.DISABLED, hotMovie.nextOption.kind)
        assertEquals("电影无分集", hotMovie.nextOption.subtitle)

        // 列表接口未拉全总集数的新剧，不误标为「单集作品」也不显示移除
        val hotPartial = Resume.homeActions(partialSeries, null, null, ::fmt)
        assertFalse(hotPartial.nextOption.enabled)
        assertEquals(HomeSecondKind.DISABLED, hotPartial.nextOption.kind)
        assertEquals("尚未观看，请先从头开始", hotPartial.nextOption.subtitle)
    }
}
