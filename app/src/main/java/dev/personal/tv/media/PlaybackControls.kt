package dev.personal.tv.media

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import java.util.Locale

/** 画面比例模式（点播 + 直播、TV + 手机共用） */
enum class AspectMode(val label: String) {
    FIT("自适应"),
    ZOOM("填充"),
    FILL("拉伸"),
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3");

    @OptIn(UnstableApi::class)
    fun resizeMode(): Int = when (this) {
        FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        FILL, RATIO_16_9, RATIO_4_3 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    }

    fun containerModifier(): Modifier = when (this) {
        RATIO_16_9 -> Modifier.aspectRatio(16f / 9f)
        RATIO_4_3 -> Modifier.aspectRatio(4f / 3f)
        else -> Modifier.fillMaxSize()
    }

    companion object {
        fun of(index: Int): AspectMode = entries.getOrElse(index) { FIT }
    }
}

/** 极简字幕样式预设：字号 4 档、外观 3 档、底边距 3 档（全局持久化，TV 4K 与手机均按视口比例自适应） */
object SubtitleStyle {
    val SIZES = listOf("小" to 0.042f, "标准" to 0.053f, "大" to 0.066f, "特大" to 0.080f)
    val STYLES = listOf("无底描边", "半透黑底", "黄字描边")
    val BOTTOMS = listOf("偏低" to 0.04f, "标准" to 0.08f, "偏高" to 0.14f)

    @OptIn(UnstableApi::class)
    fun apply(view: SubtitleView?, sizeIdx: Int, styleIdx: Int, bottomIdx: Int) {
        view ?: return
        val frac = SIZES.getOrElse(sizeIdx) { SIZES[1] }.second
        val bottom = BOTTOMS.getOrElse(bottomIdx) { BOTTOMS[1] }.second
        val caption = when (styleIdx) {
            1 -> CaptionStyleCompat(
                AndroidColor.WHITE,
                0xA8000000.toInt(),
                AndroidColor.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_NONE,
                AndroidColor.TRANSPARENT,
                null,
            )
            2 -> CaptionStyleCompat(
                0xFFFFE066.toInt(),
                AndroidColor.TRANSPARENT,
                AndroidColor.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                0xEB000000.toInt(),
                null,
            )
            else -> CaptionStyleCompat(
                AndroidColor.WHITE,
                AndroidColor.TRANSPARENT,
                AndroidColor.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                0xE6000000.toInt(),
                null,
            )
        }
        view.setApplyEmbeddedStyles(false)
        view.setApplyEmbeddedFontSizes(false)
        view.setFractionalTextSize(frac)
        view.setBottomPaddingFraction(bottom)
        view.setStyle(caption)
    }

    @OptIn(UnstableApi::class)
    fun applyTo(playerView: PlayerView, sizeIdx: Int, styleIdx: Int, bottomIdx: Int) {
        apply(playerView.subtitleView, sizeIdx, styleIdx, bottomIdx)
    }
}

/** 字幕时间轴偏移工具与 Media3 Renderer 包装（正数 = 字幕延迟出现，负数 = 字幕提前出现） */
object SubtitleOffset {
    const val STEP_MS = 500L
    const val MIN_MS = -30_000L
    const val MAX_MS = 30_000L

    fun clamp(ms: Long): Long = ms.coerceIn(MIN_MS, MAX_MS)

    /** 将视频时钟 positionUs 映射为字幕渲染时钟：延迟(+offset) 对应更早的字幕时间，提前(-offset) 对应更晚的字幕时间 */
    fun shiftPositionUs(positionUs: Long, offsetMs: Long): Long {
        if (offsetMs == 0L) return positionUs
        return (positionUs - offsetMs * 1000L).coerceAtLeast(0L)
    }

    fun format(offsetMs: Long): String {
        if (offsetMs == 0L) return "0.0s"
        val sec = offsetMs / 1000.0
        val sign = if (offsetMs > 0) "+" else ""
        return String.format(Locale.US, "%s%.1fs", sign, sec)
    }
}

@OptIn(UnstableApi::class)
internal class OffsetTextRenderer(
    private val delegate: TextRenderer,
    private val offsetMs: () -> Long,
) : Renderer by delegate {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        delegate.render(SubtitleOffset.shiftPositionUs(positionUs, offsetMs()), elapsedRealtimeUs)
    }

    override fun resetPosition(positionUs: Long) {
        delegate.resetPosition(SubtitleOffset.shiftPositionUs(positionUs, offsetMs()))
    }
}

/** 可切换的字幕 / 音轨条目 */
data class TrackChoice(
    val id: String,
    val label: String,
    val detail: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val selected: Boolean,
    val external: Boolean = false,
)

/** 轨道命名与默认语言偏好工具 */
object TrackHelper {
    val PREFERRED_TEXT_LANGS = arrayOf("zh-CN", "zh-Hans", "zh", "chi", "zho", "chs", "sc", "zh-TW", "zh-Hant", "cht")

    fun languageLabel(raw: String?): String {
        val code = raw?.trim()?.lowercase(Locale.US).orEmpty()
        if (code.isEmpty() || code == "und") return ""
        return when {
            code in setOf("zh-cn", "zh-hans", "zh-sg", "chs", "sc") -> "简体中文"
            code in setOf("zh-tw", "zh-hant", "zh-hk", "cht", "tc") -> "繁体中文"
            code == "yue" -> "粤语"
            code.startsWith("zh") || code == "chi" || code == "zho" -> "中文"
            code.startsWith("en") || code == "eng" -> "英语"
            code.startsWith("ja") || code == "jpn" -> "日语"
            code.startsWith("ko") || code == "kor" -> "韩语"
            code.startsWith("fr") || code == "fra" || code == "fre" -> "法语"
            code.startsWith("de") || code == "deu" || code == "ger" -> "德语"
            code.startsWith("es") || code == "spa" -> "西班牙语"
            code.startsWith("ru") || code == "rus" -> "俄语"
            code.startsWith("th") || code == "tha" -> "泰语"
            else -> raw!!.trim().uppercase(Locale.US)
        }
    }

    fun audioCodecLabel(mime: String?): String = when (mime?.lowercase(Locale.US)) {
        "audio/eac3-joc" -> "EAC3 Atmos"
        "audio/eac3" -> "EAC3"
        "audio/ac3" -> "AC3"
        "audio/vnd.dts.hd" -> "DTS-HD"
        "audio/vnd.dts", "audio/vnd.dts.uhd" -> "DTS"
        "audio/true-hd" -> "TrueHD"
        "audio/mp4a-latm" -> "AAC"
        "audio/mpeg" -> "MP3"
        "audio/flac" -> "FLAC"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/raw" -> "PCM"
        else -> mime?.substringAfter('/')?.uppercase(Locale.US).orEmpty()
    }

    fun channelLabel(ch: Int): String = when (ch) {
        1 -> "1.0"
        2 -> "2.0"
        6 -> "5.1"
        8 -> "7.1"
        else -> if (ch > 0) "${ch}声道" else ""
    }

    fun subtitleFormatLabel(mime: String?): String = when (mime?.lowercase(Locale.US)) {
        "application/x-subrip" -> "SRT"
        "text/x-ssa" -> "ASS"
        "text/vtt" -> "VTT"
        "application/ttml+xml" -> "TTML"
        "application/pgs" -> "PGS"
        "application/dvbsubs" -> "DVB"
        else -> ""
    }

    @OptIn(UnstableApi::class)
    fun extractSubtitleTracks(tracks: Tracks, externalLabels: Set<String> = emptySet()): List<TrackChoice> {
        val out = ArrayList<TrackChoice>()
        var idx = 0
        for ((gi, g) in tracks.groups.withIndex()) {
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (ti in 0 until g.length) {
                if (!g.isTrackSupported(ti)) continue
                idx++
                val f: Format = g.getTrackFormat(ti)
                val lang = languageLabel(f.language)
                val rawLabel = f.label?.trim().orEmpty()
                val isExt = rawLabel.isNotEmpty() && rawLabel in externalLabels || f.id?.startsWith("ext-sub:") == true
                val title = when {
                    rawLabel.isNotEmpty() -> rawLabel
                    lang.isNotEmpty() -> lang
                    else -> "字幕轨 $idx"
                }
                val fmt = subtitleFormatLabel(f.sampleMimeType)
                val detail = listOfNotNull(
                    if (isExt) "外挂" else "内嵌",
                    lang.takeIf { it.isNotEmpty() && it != title },
                    fmt.takeIf { it.isNotEmpty() },
                ).joinToString(" · ")
                out += TrackChoice(
                    id = "sub:$gi:$ti",
                    label = title,
                    detail = detail,
                    groupIndex = gi,
                    trackIndex = ti,
                    selected = g.isTrackSelected(ti),
                    external = isExt,
                )
            }
        }
        return out
    }

    @OptIn(UnstableApi::class)
    fun extractAudioTracks(tracks: Tracks): List<TrackChoice> {
        val out = ArrayList<TrackChoice>()
        var idx = 0
        for ((gi, g) in tracks.groups.withIndex()) {
            if (g.type != C.TRACK_TYPE_AUDIO) continue
            for (ti in 0 until g.length) {
                if (!g.isTrackSupported(ti)) continue
                idx++
                val f: Format = g.getTrackFormat(ti)
                val lang = languageLabel(f.language)
                val rawLabel = f.label?.trim().orEmpty()
                val codec = audioCodecLabel(f.sampleMimeType)
                val ch = channelLabel(f.channelCount)
                val title = when {
                    rawLabel.isNotEmpty() -> rawLabel
                    lang.isNotEmpty() -> lang
                    else -> "音轨 $idx"
                }
                val detail = listOfNotNull(
                    lang.takeIf { it.isNotEmpty() && it != title },
                    codec.takeIf { it.isNotEmpty() },
                    ch.takeIf { it.isNotEmpty() },
                ).joinToString(" · ")
                out += TrackChoice(
                    id = "aud:$gi:$ti",
                    label = title,
                    detail = detail.ifEmpty { "默认音轨" },
                    groupIndex = gi,
                    trackIndex = ti,
                    selected = g.isTrackSelected(ti),
                )
            }
        }
        return out
    }
}

/** 片头 / 片尾自动跳过判定与防鬼畜循环保护（纯 Kotlin，独立单测） */
object SkipLogic {
    val INTRO_PRESETS = listOf(0, 60, 90, 120)
    val OUTRO_PRESETS = listOf(0, 90, 120, 150)

    /** 只有当总片长明显长于片头时长（至少多 30s）、当前还在片头区且本集未处理过时才自动跳过 */
    fun shouldSkipIntro(posMs: Long, durMs: Long, introSec: Int, handled: Boolean): Boolean {
        if (handled || introSec <= 0 || durMs <= 0L) return false
        val introMs = introSec * 1000L
        if (durMs <= introMs + 30_000L) return false
        return posMs in 0L until (introMs - 1_500L)
    }

    /** 只有当有下一集、总片长足够长（至少比片尾多 60s）、已进入片尾区且本集未处理过时才自动切下一集 */
    fun shouldSkipOutro(posMs: Long, durMs: Long, outroSec: Int, hasNext: Boolean, handled: Boolean): Boolean {
        if (handled || !hasNext || outroSec <= 0 || durMs <= 0L) return false
        val outroMs = outroSec * 1000L
        if (durMs <= outroMs + 60_000L) return false
        return posMs >= durMs - outroMs && posMs < durMs - 1_000L
    }

    /** 用户手动把进度拖回片头区内：抑制本集再次自动跳片头 */
    fun inIntroZone(targetMs: Long, introSec: Int): Boolean =
        introSec > 0 && targetMs < introSec * 1000L

    /** 用户手动把进度拖进片尾区内：抑制本集再次自动跳下一集 */
    fun inOutroZone(targetMs: Long, durMs: Long, outroSec: Int): Boolean =
        outroSec > 0 && durMs > outroSec * 1000L && targetMs >= durMs - outroSec * 1000L

    fun formatSec(sec: Int): String = when {
        sec <= 0 -> "关"
        sec % 60 == 0 -> "${sec / 60}分"
        sec < 60 -> "${sec}秒"
        else -> "${sec / 60}分${sec % 60}秒"
    }
}

/** 调用本机外部播放器（MX Player / VLC / Kodi / Nova 等）作为兜底逃生舱 */
object ExternalPlayer {
    fun open(ctx: Context, title: String, url: String, headers: Map<String, String>): Boolean {
        if (url.isBlank()) return false
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(url), "video/*")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("title", title)
            if (headers.isNotEmpty()) {
                val flat = ArrayList<String>(headers.size * 2)
                headers.forEach { (k, v) -> flat += k; flat += v }
                putExtra("headers", flat.toTypedArray())
                headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value?.let { putExtra("User-Agent", it) }
                headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value?.let { putExtra("Referer", it) }
            }
        }
        val pm = ctx.packageManager
        val resolved = runCatching { pm.queryIntentActivities(intent, 0) }.getOrNull().orEmpty()
            .filter { it.activityInfo?.packageName != ctx.packageName }
        if (resolved.isEmpty()) return false
        return runCatching {
            val launch = if (resolved.size > 1) {
                Intent.createChooser(intent, "选择外部播放器").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } else intent
            ctx.startActivity(launch)
            true
        }.getOrDefault(false)
    }
}
