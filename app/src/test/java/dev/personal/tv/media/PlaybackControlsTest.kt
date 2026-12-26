package dev.personal.tv.media

import dev.personal.tv.source.Channel
import dev.personal.tv.source.ChannelGroup
import dev.personal.tv.ui.screens.LiveZapLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackControlsTest {

    // ------------------------------------------------------------ 字幕时间轴偏移

    @Test
    fun subtitleOffsetShiftsAndClampsProperly() {
        // 延迟 +1.5s => 字幕渲染时钟回退 1.5s
        assertEquals(8_500_000L, SubtitleOffset.shiftPositionUs(10_000_000L, 1_500L))
        // 回退到负数时归零，不溢出
        assertEquals(0L, SubtitleOffset.shiftPositionUs(500_000L, 2_000L))
        // 提前 -1.0s => 字幕渲染时钟前进 1.0s
        assertEquals(11_000_000L, SubtitleOffset.shiftPositionUs(10_000_000L, -1_000L))
        // 零偏移原样返回
        assertEquals(10_000_000L, SubtitleOffset.shiftPositionUs(10_000_000L, 0L))

        assertEquals("0.0s", SubtitleOffset.format(0L))
        assertEquals("+0.5s", SubtitleOffset.format(500L))
        assertEquals("-1.5s", SubtitleOffset.format(-1_500L))
        assertEquals(SubtitleOffset.MAX_MS, SubtitleOffset.clamp(99_000L))
        assertEquals(SubtitleOffset.MIN_MS, SubtitleOffset.clamp(-99_000L))
    }

    // ------------------------------------------------------------ 片头 / 片尾跳过与防循环

    @Test
    fun skipIntroChecksDurationThresholdAndHandledFlag() {
        val dur = 2_400_000L // 40 min
        assertTrue(SkipLogic.shouldSkipIntro(posMs = 5_000L, durMs = dur, introSec = 90, handled = false))
        // 已越过片头临界
        assertFalse(SkipLogic.shouldSkipIntro(posMs = 89_000L, durMs = dur, introSec = 90, handled = false))
        // 本集已处理（含用户手动拖回片头触发防鬼畜抑制）
        assertFalse(SkipLogic.shouldSkipIntro(posMs = 5_000L, durMs = dur, introSec = 90, handled = true))
        // 短片不触发（总长仅比片头多 20s）
        assertFalse(SkipLogic.shouldSkipIntro(posMs = 2_000L, durMs = 110_000L, introSec = 90, handled = false))
        // 拖回片头区间判定
        assertTrue(SkipLogic.inIntroZone(targetMs = 30_000L, introSec = 90))
        assertFalse(SkipLogic.inIntroZone(targetMs = 95_000L, introSec = 90))
    }

    @Test
    fun skipOutroRequiresNextEpisodeAndRespectsAntiLoop() {
        val dur = 2_400_000L // 40 min
        // 剩余 100s <= 片尾 120s，且有下一集
        assertTrue(SkipLogic.shouldSkipOutro(posMs = dur - 100_000L, durMs = dur, outroSec = 120, hasNext = true, handled = false))
        // 没下一集不跳
        assertFalse(SkipLogic.shouldSkipOutro(posMs = dur - 100_000L, durMs = dur, outroSec = 120, hasNext = false, handled = false))
        // 还没到片尾
        assertFalse(SkipLogic.shouldSkipOutro(posMs = dur - 150_000L, durMs = dur, outroSec = 120, hasNext = true, handled = false))
        // 用户手动拖进片尾后置 handled=true 不再反复强跳
        assertTrue(SkipLogic.inOutroZone(targetMs = dur - 60_000L, durMs = dur, outroSec = 120))
        assertFalse(SkipLogic.shouldSkipOutro(posMs = dur - 60_000L, durMs = dur, outroSec = 120, hasNext = true, handled = true))
        // 格式化
        assertEquals("关", SkipLogic.formatSec(0))
        assertEquals("45秒", SkipLogic.formatSec(45))
        assertEquals("2分", SkipLogic.formatSec(120))
        assertEquals("1分30秒", SkipLogic.formatSec(90))
    }

    // ------------------------------------------------------------ 音轨/字幕标签与画面比例/缓存格式化

    @Test
    fun trackHelperFormatsLanguagesCodecsChannelsAndSubtitleFormats() {
        assertEquals("简体中文", TrackHelper.languageLabel("zh-CN"))
        assertEquals("繁体中文", TrackHelper.languageLabel("zh-Hant"))
        assertEquals("中文", TrackHelper.languageLabel("chi"))
        assertEquals("英语", TrackHelper.languageLabel("eng"))
        assertEquals("", TrackHelper.languageLabel("und"))

        assertEquals("EAC3 Atmos", TrackHelper.audioCodecLabel("audio/eac3-joc"))
        assertEquals("DTS-HD", TrackHelper.audioCodecLabel("audio/vnd.dts.hd"))
        assertEquals("TrueHD", TrackHelper.audioCodecLabel("audio/true-hd"))
        assertEquals("AAC", TrackHelper.audioCodecLabel("audio/mp4a-latm"))

        assertEquals("5.1", TrackHelper.channelLabel(6))
        assertEquals("7.1", TrackHelper.channelLabel(8))
        assertEquals("2.0", TrackHelper.channelLabel(2))

        assertEquals("SRT", TrackHelper.subtitleFormatLabel("application/x-subrip"))
        assertEquals("ASS", TrackHelper.subtitleFormatLabel("text/x-ssa"))
        assertEquals("VTT", TrackHelper.subtitleFormatLabel("text/vtt"))
    }

    @Test
    fun aspectModeAndByteFormattingHandleBoundaries() {
        assertEquals(AspectMode.FIT, AspectMode.of(-1))
        assertEquals(AspectMode.FIT, AspectMode.of(99))
        assertEquals(AspectMode.RATIO_4_3, AspectMode.of(4))

        assertEquals("512 B", MediaCache.formatBytes(512L))
        assertEquals("24 KB", MediaCache.formatBytes(24 * 1024L))
        assertEquals("12.5 MB", MediaCache.formatBytes((12.5 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", MediaCache.formatBytes((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    // ------------------------------------------------------------ 直播数字键选台映射

    @Test
    fun liveZapLogicMapsGlobalChannelNumbersAcrossGroups() {
        val groups = listOf(
            ChannelGroup("央视", listOf(Channel("CCTV-1", listOf("http://1"), null), Channel("CCTV-2", listOf("http://2"), null))),
            ChannelGroup("卫视", listOf(Channel("湖南卫视", listOf("http://3"), null), Channel("浙江卫视", listOf("http://4"), null))),
        )
        assertEquals(1, LiveZapLogic.channelNumber(groups, 0, 0))
        assertEquals(2, LiveZapLogic.channelNumber(groups, 0, 1))
        assertEquals(3, LiveZapLogic.channelNumber(groups, 1, 0))
        assertEquals(4, LiveZapLogic.channelNumber(groups, 1, 1))

        assertEquals(0 to 0, LiveZapLogic.resolveNumber(groups, 1))
        assertEquals(1 to 0, LiveZapLogic.resolveNumber(groups, 3))
        assertEquals(1 to 1, LiveZapLogic.resolveNumber(groups, 4))
        assertNull(LiveZapLogic.resolveNumber(groups, 0))
        assertNull(LiveZapLogic.resolveNumber(groups, 5))
    }
}
