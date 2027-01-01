package dev.personal.tv.media

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import dev.personal.tv.data.Prefs
import dev.personal.tv.source.AdRule
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.URI
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 默认开启的 HLS/M3U8 切片去广告与网页嗅探广告域名拦截器：
 * 1. 数据层按流首 `#EXTM3U` 窥探 + 重定向后真实 `delegate.uri` 触发，彻底解决 `/proxy` 本地代理、无 `.m3u8` 后缀、302 重定向与缓存命中漏滤；
 * 2. 算法层融合标准 TVBox `rules`（支持 `*.ffzy*` 通配符）、内置主流采集站规则、SCTE-35 `CUE-OUT/IN`、同目录重复广告块、`#EXT-X-KEY:METHOD=NONE` 切入、异源目录与异形文件名识别；
 * 3. 完整保护加密上下文（含 RFC 8216 §5.2 无显式 `IV=` 的 AES-128 序列号 IV 显式注入）与 30% 上限回退护栏，宁可漏放绝不误伤正片。
 */
object AdFilter {
    private const val TAG = "AdFilter"
    internal const val MAX_PLAYLIST_BYTES = 2 * 1024 * 1024

    data class Result(
        val content: String,
        val removedSegments: Int,
        val removedBlocks: Int,
        val removedSeconds: Double,
        val totalSegments: Int,
    ) {
        val modified: Boolean get() = removedSegments > 0
        fun badge(): String? {
            if (removedSegments <= 0) return null
            val sec = removedSeconds.roundToInt().coerceAtLeast(1)
            return if (removedBlocks > 0) "已去广告 $removedBlocks 段 (${sec}s)" else "已去广告 $removedSegments 片 (${sec}s)"
        }
    }

    /** 内置常见采集站 M3U8 去广告规则（与配置自带 rules 合并生效） */
    val DEFAULT_RULES: List<AdRule> = listOf(
        AdRule(
            name = "量子广告",
            hosts = listOf("vip.lz*", "hd.lz*", ".cdnlz*", "lz-cdn*", "lzcdn*", "v.lzcdn*"),
            regex = listOf(
                "#EXT-X-DISCONTINUITY\\r?\\n#EXTINF:6\\.433333,[\\s\\S]*?#EXT-X-DISCONTINUITY",
                "#EXT-X-DISCONTINUITY\\r?\\n#EXTINF:[^\\n]*\\r?\\n[a-z0-9]{18,}\\.ts[\\s\\S]*?#EXT-X-DISCONTINUITY",
                "#EXTINF:[^\\n]*\\r?\\n[a-z0-9]{18,}\\.ts\\r?\\n?",
                "18.5333",
                "18.533333",
                "6.433333",
            ),
        ),
        AdRule(
            name = "非凡广告",
            hosts = listOf("vip.ffzy*", "hd.ffzy*", "super.ffzy*", "svipsvip.ffzy*", ".ffzy*", "ffzy"),
            regex = listOf(
                "25.0666", "25.08", "20.52", "25.1", "25.1999", "19.08", "17.76", "15.02",
                "#EXT-X-DISCONTINUITY(?:\\r?\\n(?!#EXT-X-DISCONTINUITY).*){8,12}\\r?\\n#EXT-X-DISCONTINUITY",
            ),
        ),
        AdRule(
            name = "暴风广告",
            hosts = listOf("bfzy", "bfbfvip", "bfengbf", "rrcdnbf", "baofeng", "fengbao"),
            regex = listOf(
                "#EXTINF:[^\\n]*\\r?\\n[^#\\n]*adjump[^\\n]*\\.ts[^\\n]*",
                "#EXT-X-DISCONTINUITY\\r?\\n#EXTINF:3,[\\s\\S]*?#EXT-X-DISCONTINUITY",
            ),
        ),
        AdRule(
            name = "索尼广告",
            hosts = listOf("suonizy", "snzy"),
            regex = listOf("15.1666", "15.2666", "16.3333", "15.266667", "15.166667"),
        ),
        AdRule(
            name = "海外看广告",
            hosts = listOf("haiwaikan"),
            regex = listOf("8.16", "8.1748", "10.0099", "10.3333", "10.85", "12.33", "16.0599"),
        ),
        AdRule(
            name = "快看与U酷与奇虎广告",
            hosts = listOf("kuaikan", "kkzy", "ukzy", "qihubf", "bfikuncdn", "modujx", "maowushi", "360zy"),
            regex = listOf(
                "#EXT-X-DISCONTINUITY\\r?\\n#EXTINF:4\\.766667,[\\s\\S]*?#EXT-X-DISCONTINUITY",
            ),
        ),
        AdRule(
            name = "卧龙与一起看与星星广告",
            hosts = listOf("cdn.wl*", "wolong", "yqk88", "aws.ulivetv.net"),
            regex = listOf(
                "18.4",
                "15.1666",
                "#EXT-X-DISCONTINUITY\\r?\\n#EXTINF:8,[\\s\\S]*?#EXT-X-DISCONTINUITY",
            ),
        ),
    )

    /** 网页嗅探默认拦截的常见广告/统计域名 */
    val DEFAULT_AD_HOSTS: List<String> = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "cpro.baidu.com",
        "pos.baidu.com",
        "hm.baidu.com",
        "eclick.baidu.com",
        "union.sogou.com",
        "cnzz.com",
        "umeng.com",
        "51.la",
        "pv.vipwm.cc",
        "mozai.4gtv.tv",
        "static-mozai.4gtv.tv",
    )

    private val NUMERIC_DURATION = Regex("^\\d+(?:\\.\\d+)?$")
    private val EXTINF_DUR = Regex("^#EXTINF:\\s*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
    private val MEDIA_SEQ_RX = Regex("^#EXT-X-MEDIA-SEQUENCE:\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val AD_SEG_PATH = Regex("(?:adjump|(?:/|^)(?:ads?|guanggao|advert|sponsor|promo)(?:/|_|\\.|\\d))", RegexOption.IGNORE_CASE)
    private val TRAILING_KEY_SUFFIX = Regex("(?:\\\\r\\*|\\\\r\\?|\\r)?(?:\\\\n\\*|\\\\n\\?|\\n)?#EXT-X-KEY:[^\\n]*$", RegexOption.IGNORE_CASE)
    private val GLOB_ONLY_CHARS = Regex("^[A-Za-z0-9._*\\-:]+$")

    /** 合并配置里的 ads 与默认广告域名（关闭去广告开关时返回空） */
    fun adHosts(configAds: List<String>, enabled: Boolean = Prefs.adFilter): List<String> {
        if (!enabled) return emptyList()
        if (configAds.isEmpty()) return DEFAULT_AD_HOSTS
        val seen = LinkedHashSet<String>(configAds.size + DEFAULT_AD_HOSTS.size)
        configAds.forEach { it.trim().takeIf(String::isNotEmpty)?.let(seen::add) }
        DEFAULT_AD_HOSTS.forEach(seen::add)
        return seen.toList()
    }

    /** 支持普通子串、TVBox 通配符（如 `*.ffzy*`、`vip.lz*`、`.cdnlz*`、`cdn.wl*`）以及标准正则 */
    internal fun hostMatches(urlHost: String, pattern: String): Boolean {
        val p = pattern.trim()
        if (p.isEmpty()) return true
        val h = urlHost.lowercase(Locale.US)
        val pl = p.lowercase(Locale.US)
        if ('*' !in pl && pl.none { it in "?+^$[](){}|\\" }) {
            return pl in h
        }
        if ('*' in p && GLOB_ONLY_CHARS.matches(p)) {
            val sb = StringBuilder(p.length + 12)
            var i = 0
            while (i < p.length) {
                val c = p[i]
                when {
                    c == '.' && i + 1 < p.length && p[i + 1] == '*' -> {
                        sb.append(".*")
                        i += 2
                    }
                    c == '*' -> {
                        sb.append(".*")
                        i++
                    }
                    c == '.' -> {
                        sb.append("\\.")
                        i++
                    }
                    else -> {
                        sb.append(c)
                        i++
                    }
                }
            }
            return runCatching { Regex(sb.toString(), RegexOption.IGNORE_CASE).containsMatchIn(urlHost) }.getOrDefault(false)
        }
        return runCatching { Regex(p, RegexOption.IGNORE_CASE).containsMatchIn(urlHost) }.getOrDefault(false)
    }

    private data class KeyInfo(
        val rawLine: String,
        val isNone: Boolean,
        val isAes128: Boolean,
        val hasExplicitIv: Boolean,
    ) {
        fun emitForSeq(origSeq: Long, forceExplicitIv: Boolean): String {
            if (!isAes128 || !forceExplicitIv || hasExplicitIv) return rawLine
            return "$rawLine,IV=0x${origSeq.toString(16).padStart(32, '0')}"
        }
    }

    private fun parseKey(line: String): KeyInfo {
        val upper = line.uppercase(Locale.US)
        val isNone = "METHOD=NONE" in upper
        val isAes128 = "METHOD=AES-128" in upper
        val hasIv = "IV=" in upper
        return KeyInfo(line, isNone, isAes128, hasIv)
    }

    private data class Seg(
        val origSeq: Long,
        val metaLines: List<String>,
        val extinf: String,
        val uri: String,
        val durationSec: Double,
        val keyInfo: KeyInfo?,
        val inCueOut: Boolean,
    )

    private data class Block(
        val segs: MutableList<Seg>,
        val hadDiscontinuityBefore: Boolean,
        val hadDiscontinuityAfter: Boolean,
        val explicitNoneKey: Boolean,
    ) {
        val totalDuration: Double get() = segs.sumOf { it.durationSec }
    }

    /** 兼容旧签名：直接返回清洗后的 M3U8 文本 */
    fun cleanM3u8(url: String, content: String, configRules: List<AdRule> = emptyList(), extraUrls: List<String> = emptyList()): String =
        cleanM3u8Result(url, content, configRules, extraUrls).content

    /**
     * 清洗点播 M3U8 文本中的插播广告切片并返回统计结果；
     * 非媒体列表、Master Playlist、LL-HLS/fMP4、DRM 加密或命中安全护栏时原样返回。
     */
    fun cleanM3u8Result(
        url: String,
        content: String,
        configRules: List<AdRule> = emptyList(),
        extraUrls: List<String> = emptyList(),
    ): Result {
        val trimmed = content.removePrefix("\uFEFF").trimStart()
        if (!trimmed.startsWith("#EXTM3U") || "#EXT-X-STREAM-INF" in trimmed || "#EXTINF:" !in trimmed) {
            return Result(content, 0, 0, 0.0, 0)
        }
        // 不触碰 fMP4 / LL-HLS / DRM 会话密钥清单，防止破坏初始化分片或版权加密
        if ("#EXT-X-MAP" in trimmed || "#EXT-X-PART:" in trimmed || "#EXT-X-SESSION-KEY" in trimmed) {
            return Result(content, 0, 0, 0.0, 0)
        }

        val hosts = LinkedHashSet<String>()
        (listOf(url) + extraUrls).forEach { u ->
            runCatching { URI(u).host.orEmpty() }.getOrNull()?.takeIf(String::isNotBlank)?.let(hosts::add)
        }
        val activeRules = (configRules + DEFAULT_RULES).filter { r ->
            r.regex.isNotEmpty() && (r.hosts.isEmpty() || (hosts.isNotEmpty() && r.hosts.any { pat -> hosts.any { h -> hostMatches(h, pat) } }))
        }
        val durationTargets = ArrayList<Double>()
        val regexPatterns = ArrayList<Regex>()
        for (rule in activeRules) {
            for (pat in rule.regex) {
                val p = pat.trim()
                if (p.isEmpty()) continue
                if (NUMERIC_DURATION.matches(p)) {
                    p.toDoubleOrNull()?.takeIf { it > 0.5 && it <= 120.0 }?.let(durationTargets::add)
                } else {
                    // 防止社区正则末尾连带匹配 `#EXT-X-KEY:METHOD=AES-128` 截断下一段正片密钥行
                    val safePat = p.replace(TRAILING_KEY_SUFFIX, "").trim()
                    if (safePat.isNotEmpty()) {
                        runCatching { Regex(safePat, RegexOption.IGNORE_CASE) }.getOrNull()?.let(regexPatterns::add)
                    }
                }
            }
        }

        // 先统计原始分片总数（供安全护栏与精确统计）
        val initialSegCount = trimmed.lines().count { it.trim().startsWith("#EXTINF:", ignoreCase = true) }
        if (initialSegCount == 0) return Result(content, 0, 0, 0.0, 0)

        // 第一步：执行规则里的显式正则清洗（带密钥行完整性校检）
        var working = trimmed
        for (rx in regexPatterns) {
            val replaced = runCatching { working.replace(rx, "") }.getOrDefault(working)
            if (replaced != working && replaced.isNotBlank() && "#EXTINF:" in replaced && !hasCorruptedKeyLine(replaced)) {
                working = replaced
            }
        }
        val regexDroppedSegs = (initialSegCount - working.lines().count { it.trim().startsWith("#EXTINF:", ignoreCase = true) }).coerceAtLeast(0)

        val rawLines = working.lines()
        val hasEndList = rawLines.any { it.trim().equals("#EXT-X-ENDLIST", ignoreCase = true) }

        val header = ArrayList<String>()
        val footer = ArrayList<String>()
        val blocks = ArrayList<Block>()

        var mediaSeqBase = 0L
        var nextSeq = 0L
        var inBody = false
        var seenEnd = false
        var inCueOut = false
        var currentKey: KeyInfo? = null
        var blockExplicitNoneKey = false
        var pendingMeta = ArrayList<String>()
        var pendingExtinf: String? = null
        var pendingDur = 0.0
        var curBlock = Block(ArrayList(), hadDiscontinuityBefore = false, hadDiscontinuityAfter = false, explicitNoneKey = false)

        fun flushBlock(nextHasDisc: Boolean) {
            if (curBlock.segs.isNotEmpty()) {
                blocks += curBlock.copy(hadDiscontinuityAfter = nextHasDisc, explicitNoneKey = blockExplicitNoneKey)
            }
            curBlock = Block(ArrayList(), hadDiscontinuityBefore = nextHasDisc, hadDiscontinuityAfter = false, explicitNoneKey = false)
            blockExplicitNoneKey = false
        }

        for (raw in rawLines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (seenEnd) {
                footer += line
                continue
            }
            if (line.equals("#EXT-X-ENDLIST", ignoreCase = true)) {
                flushBlock(nextHasDisc = false)
                footer += line
                seenEnd = true
                continue
            }
            if (!inBody && line.startsWith("#EXT-X-MEDIA-SEQUENCE:", ignoreCase = true)) {
                MEDIA_SEQ_RX.find(line)?.groupValues?.get(1)?.toLongOrNull()?.let {
                    mediaSeqBase = it
                    nextSeq = it
                }
                header += line
                continue
            }
            if (line.startsWith("#EXT-X-KEY", ignoreCase = true)) {
                val ki = parseKey(line)
                if (!ki.isNone && !ki.isAes128) {
                    // SAMPLE-AES 等不支持的加密方式直接原样返回
                    return Result(content, 0, 0, 0.0, initialSegCount)
                }
                currentKey = ki
                if (ki.isNone && curBlock.segs.isEmpty()) {
                    blockExplicitNoneKey = true
                }
                if (!inBody) {
                    header += line
                } else {
                    pendingMeta += line
                }
                continue
            }
            if (line.startsWith("#EXT-X-CUE-OUT", ignoreCase = true)) {
                inBody = true
                inCueOut = true
                continue
            }
            if (line.startsWith("#EXT-X-CUE-IN", ignoreCase = true)) {
                inCueOut = false
                continue
            }
            if (line.equals("#EXT-X-DISCONTINUITY", ignoreCase = true)) {
                inBody = true
                flushBlock(nextHasDisc = true)
                continue
            }
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                inBody = true
                pendingExtinf = line
                pendingDur = EXTINF_DUR.find(line)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                continue
            }
            if (line.startsWith("#")) {
                if (!inBody) header += line else pendingMeta += line
                continue
            }
            val ext = pendingExtinf
            if (ext != null) {
                curBlock.segs += Seg(nextSeq++, pendingMeta, ext, line, pendingDur, currentKey, inCueOut)
                pendingMeta = ArrayList()
                pendingExtinf = null
                pendingDur = 0.0
            } else if (!inBody) {
                header += line
            }
        }
        if (!seenEnd) flushBlock(nextHasDisc = false)

        val parsedSegs = blocks.sumOf { it.segs.size }
        if (parsedSegs == 0) return Result(content, 0, 0, 0.0, initialSegCount)
        val parsedTotalDur = blocks.sumOf { it.totalDuration }

        // 统计多维特征（仅 VOD 且多块时启用启发式）
        val domDir = if (hasEndList && parsedSegs >= 10 && parsedTotalDur >= 45.0 && blocks.size >= 2) {
            dominantValue(blocks) { segDirSignature(it.uri) }
        } else null
        val domShape = if (hasEndList && parsedSegs >= 15 && parsedTotalDur >= 45.0) {
            dominantValue(blocks, minShare = 0.80) { segFileShape(it.uri) }
        } else null

        // 统计重复广告块（同 URI 序列在 DISCONTINUITY 块间重复出现 >= 2 次，如魔都/360/ikun）
        val blockFingerprints = HashMap<String, Int>()
        val blockFpSegTotal = HashMap<String, Int>()
        if (hasEndList && blocks.size >= 2) {
            for (b in blocks) {
                val isDisc = b.hadDiscontinuityBefore || b.hadDiscontinuityAfter
                if (!isDisc || b.segs.size > 25 || b.totalDuration !in 1.5..65.0) continue
                val fp = blockUriFingerprint(b)
                blockFingerprints[fp] = (blockFingerprints[fp] ?: 0) + 1
                blockFpSegTotal[fp] = (blockFpSegTotal[fp] ?: 0) + b.segs.size
            }
        }

        // 统计显式 `#EXT-X-KEY:METHOD=NONE` 块的占比（若正片占主体且不带 METHOD=NONE，短块带 METHOD=NONE 极高置信度为广告）
        val explicitNoneSegs = blocks.filter { it.explicitNoneKey }.sumOf { it.segs.size }
        val allowExplicitNoneHeuristic = hasEndList && blocks.size >= 2 && explicitNoneSegs > 0 && explicitNoneSegs * 5 < parsedSegs

        val keptBlocks = ArrayList<Block>(blocks.size)
        var removedSegs = regexDroppedSegs
        var removedBlocks = if (regexDroppedSegs > 0) 1 else 0
        var removedSeconds = 0.0

        for (b in blocks) {
            // 按单切片级别剔除：显式广告路径 / CUE-OUT 区间 / 量子式 18+ 位异长哈希切片（当正片非长哈希时）
            val keptSegsInBlock = b.segs.filterNot { seg ->
                seg.inCueOut ||
                    isExplicitAdSegment(seg.uri) ||
                    (domShape != null && domShape != "alnum:long" && segFileShape(seg.uri) == "alnum:long")
            }
            val segLevelDropped = b.segs.size - keptSegsInBlock.size
            if (keptSegsInBlock.isEmpty()) {
                removedSegs += b.segs.size
                removedBlocks++
                removedSeconds += b.totalDuration
                continue
            }
            val block = if (segLevelDropped > 0) b.copy(segs = keptSegsInBlock.toMutableList()) else b
            val dur = block.totalDuration
            val isDiscBounded = block.hadDiscontinuityBefore || block.hadDiscontinuityAfter

            // 规则 1：TVBox 时长规则匹配
            val hitDurationRule = isDiscBounded && block.segs.size <= 30 && dur <= 90.0 && durationTargets.any { target ->
                abs(dur - target) <= 0.12 ||
                    (dur <= 45.0 && block.segs.any { abs(it.durationSec - target) <= 0.03 })
            }

            // 规则 2：同一组短切片在 DISCONTINUITY 块中重复出现 >= 2 次
            val fp = if (hasEndList && isDiscBounded && block.segs.size <= 25 && dur in 1.5..65.0) blockUriFingerprint(block) else null
            val hitRepeatedBlock = fp != null &&
                (blockFingerprints[fp] ?: 0) >= 2 &&
                (blockFpSegTotal[fp] ?: Int.MAX_VALUE) * 4 < parsedSegs

            // 规则 3：主正片为 AES-128 或无每块 KEY，而短 DISCONTINUITY 块显式切为 METHOD=NONE
            val hitMethodNoneSplice = allowExplicitNoneHeuristic &&
                isDiscBounded &&
                block.explicitNoneKey &&
                block.segs.size <= 25 &&
                dur in 1.5..65.0

            // 规则 4：异源目录/域名短广告块（放宽短剧阈值至 45s+）
            val maxForeignShare = if (parsedTotalDur < 180.0) 0.25 else 0.15
            val hitForeignDir = domDir != null &&
                isDiscBounded &&
                block.segs.size <= 25 &&
                dur in 1.5..65.0 &&
                dur < parsedTotalDur * maxForeignShare &&
                block.segs.all { segDirSignature(it.uri) != domDir }

            // 规则 5：同目录下文件名形态突变（如正片全为顺序数字/短名，插播块为完全不同形态）
            val hitForeignShape = domShape != null &&
                isDiscBounded &&
                block.segs.size <= 25 &&
                dur in 1.5..65.0 &&
                dur < parsedTotalDur * 0.20 &&
                block.segs.all { segFileShape(it.uri) != domShape }

            if (hitDurationRule || hitRepeatedBlock || hitMethodNoneSplice || hitForeignDir || hitForeignShape) {
                removedSegs += b.segs.size
                removedBlocks++
                removedSeconds += b.totalDuration
                continue
            }

            if (segLevelDropped > 0) {
                removedSegs += segLevelDropped
                removedSeconds += b.totalDuration - block.totalDuration
            }
            keptBlocks += block
        }

        if (removedSegs == 0 && working == trimmed) {
            return Result(content, 0, 0, 0.0, initialSegCount)
        }

        val keptSegCount = keptBlocks.sumOf { it.segs.size }
        // 安全护栏：绝不允许删光，也不允许删掉超过 30% 的切片（防误伤多段拼接/合集视频）
        if (keptSegCount == 0 || removedSegs > initialSegCount * 0.30) {
            return Result(content, 0, 0, 0.0, initialSegCount)
        }

        // 重建干净 M3U8：消除首尾/连续重复 DISCONTINUITY，并严格维护 AES-128 密钥与隐式 IV 连续性
        val sb = StringBuilder(content.length)
        // 若头部带着被删首块的 METHOD=NONE（如 ikun 开头先插广告再播正片），从头部剥掉多余的 METHOD=NONE
        val firstKeptKey = keptBlocks.first().segs.first().keyInfo
        var emittedKeyLine: String? = null
        for (h in header) {
            if (h.startsWith("#EXT-X-KEY", ignoreCase = true)) {
                val ki = parseKey(h)
                if (ki.isNone && firstKeptKey != null && !firstKeptKey.isNone) continue
                emittedKeyLine = h
            }
            sb.append(h).append('\n')
        }

        var expectedNewSeq = mediaSeqBase
        for ((idx, b) in keptBlocks.withIndex()) {
            if (idx > 0 && (b.hadDiscontinuityBefore || keptBlocks[idx - 1].hadDiscontinuityAfter)) {
                sb.append("#EXT-X-DISCONTINUITY\n")
            }
            for (seg in b.segs) {
                val seqShifted = seg.origSeq != expectedNewSeq
                val ki = seg.keyInfo
                val needsExplicitIv = ki != null && ki.isAes128 && !ki.hasExplicitIv && seqShifted
                val desiredKeyLine = when {
                    ki == null -> null
                    ki.isNone && emittedKeyLine == null -> null
                    else -> ki.emitForSeq(seg.origSeq, needsExplicitIv)
                }
                val hasOwnKey = seg.metaLines.any { it.startsWith("#EXT-X-KEY", ignoreCase = true) }

                if (!hasOwnKey && desiredKeyLine != null && desiredKeyLine != emittedKeyLine) {
                    sb.append(desiredKeyLine).append('\n')
                    emittedKeyLine = desiredKeyLine
                }
                for (m in seg.metaLines) {
                    if (m.startsWith("#EXT-X-KEY", ignoreCase = true)) {
                        val lineToEmit = desiredKeyLine ?: m
                        if (lineToEmit == emittedKeyLine) continue
                        sb.append(lineToEmit).append('\n')
                        emittedKeyLine = lineToEmit
                    } else {
                        sb.append(m).append('\n')
                    }
                }
                sb.append(seg.extinf).append('\n')
                sb.append(seg.uri).append('\n')
                expectedNewSeq++
            }
        }
        footer.forEach { sb.append(it).append('\n') }
        val hostLabel = hosts.firstOrNull() ?: "local"
        runCatching {
            Log.i(TAG, "M3U8 去广告：移除 $removedBlocks 段 / $removedSegs/$initialSegCount 片 (${removedSeconds.roundToInt()}s, $hostLabel)")
        }
        return Result(sb.toString(), removedSegs, removedBlocks, removedSeconds, initialSegCount)
    }

    private fun hasCorruptedKeyLine(text: String): Boolean =
        text.lines().any { l ->
            val t = l.trim()
            t.startsWith(",URI=", ignoreCase = true) ||
                (t.contains("METHOD=AES-128", ignoreCase = true) && !t.startsWith("#EXT-X-KEY", ignoreCase = true))
        }

    private fun isExplicitAdSegment(uri: String): Boolean = AD_SEG_PATH.containsMatchIn(uri)

    private fun blockUriFingerprint(b: Block): String =
        b.segs.joinToString("|") { it.uri.substringBefore('?').substringBefore('#').trim() }

    /** 提取切片目录特征（域名 + 目录），用于识别异源插播广告 */
    internal fun segDirSignature(uri: String): String {
        val clean = uri.substringBefore('?').substringBefore('#').trim()
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            val u = runCatching { URI(clean) }.getOrNull()
            if (u != null) {
                val path = u.path.orEmpty()
                val dir = path.substringBeforeLast('/', "")
                return "abs:${u.host.orEmpty().lowercase(Locale.US)}:$dir"
            }
        }
        val slash = clean.lastIndexOf('/')
        return if (slash >= 0) "rel:${clean.substring(0, slash)}" else "rel:"
    }

    /** 提取文件名形态（纯数字 / 固定前缀+数字 / 长度分桶随机串），用于识别同目录异形广告切片（如量子 18+ 位哈希） */
    internal fun segFileShape(uri: String): String {
        val clean = uri.substringBefore('?').substringBefore('#').trim()
        val file = clean.substringAfterLast('/')
        val stem = file.substringBeforeLast('.')
        if (stem.isEmpty()) return "empty"
        if (stem.all { it.isDigit() }) return "num"
        val pfx = stem.takeWhile { !it.isDigit() }
        val rest = stem.substring(pfx.length)
        if (pfx.length in 1..10 && rest.isNotEmpty() && rest.all { it.isDigit() }) {
            return "pfx:${pfx.lowercase(Locale.US)}"
        }
        return when {
            stem.length >= 18 -> "alnum:long"
            stem.length >= 13 -> "alnum:mid"
            else -> "alnum:short"
        }
    }

    private fun dominantValue(blocks: List<Block>, minShare: Double = 0.70, extractor: (Seg) -> String): String? {
        val counts = HashMap<String, Int>()
        var total = 0
        for (b in blocks) {
            for (s in b.segs) {
                val key = extractor(s)
                counts[key] = (counts[key] ?: 0) + 1
                total++
            }
        }
        val best = counts.entries.maxByOrNull { it.value } ?: return null
        return if (total > 0 && best.value.toDouble() / total >= minShare) best.key else null
    }
}

/**
 * 透明包裹 Media3 DataSource.Factory：
 * 仅当 [Prefs.adFilter] 开启且请求不是明显二进制媒体分片时，窥探流首最多 64 字节判断是否为 `#EXTM3U`：
 * - 非 `#EXTM3U`：把已窥探字节无缝拼回下游流零损透传；
 * - `#EXTM3U`（含 `.m3u8`、`/proxy` 本地代理、无后缀接口、302 重定向和缓存命中）：执行 [AdFilter.cleanM3u8Result] 再交给 Media3 解析。
 */
@OptIn(UnstableApi::class)
class AdFilterDataSourceFactory(
    private val upstream: DataSource.Factory,
    private val rulesProvider: () -> List<AdRule>,
    private val onFiltered: ((AdFilter.Result) -> Unit)? = null,
) : DataSource.Factory {

    override fun createDataSource(): DataSource = AdFilterDataSource(upstream.createDataSource(), rulesProvider, onFiltered)

    private class AdFilterDataSource(
        private val delegate: DataSource,
        private val rulesProvider: () -> List<AdRule>,
        private val onFiltered: ((AdFilter.Result) -> Unit)?,
    ) : DataSource {

        private var filtered: InputStream? = null
        private var activeUri: Uri? = null

        override fun addTransferListener(transferListener: TransferListener) {
            delegate.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            filtered = null
            activeUri = dataSpec.uri
            val len = delegate.open(dataSpec)
            if (!Prefs.adFilter) return len
            if (dataSpec.position > 0L) return len
            if (len != C.LENGTH_UNSET.toLong() && len > AdFilter.MAX_PLAYLIST_BYTES) return len

            val effectiveUrl = (delegate.uri ?: dataSpec.uri).toString()
            val originalUrl = dataSpec.uri.toString()
            val processed = processStream(
                effectiveUrl = effectiveUrl,
                originalUrl = originalUrl,
                headers = delegate.responseHeaders,
                contentLength = len,
                readChunk = { buf, off, count -> delegate.read(buf, off, count) },
                fallbackTail = DelegateInputStream(delegate),
                rulesProvider = rulesProvider,
                onFiltered = onFiltered,
            ) ?: return len
            filtered = processed.first
            return processed.second
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val stream = filtered ?: return delegate.read(buffer, offset, length)
            val n = stream.read(buffer, offset, length)
            return if (n < 0) C.RESULT_END_OF_INPUT else n
        }

        override fun getUri(): Uri? = delegate.uri ?: activeUri

        override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

        override fun close() {
            filtered?.let { runCatching { it.close() } }
            filtered = null
            delegate.close()
        }

        private class DelegateInputStream(private val ds: DataSource) : InputStream() {
            private val one = ByteArray(1)
            override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = ds.read(b, off, len)
                return if (n == C.RESULT_END_OF_INPUT) -1 else n
            }
        }
    }

    internal companion object {
        val BINARY_EXTS = setOf(
            "ts", "m4s", "mp4", "mkv", "flv", "webm", "mov", "avi",
            "m4a", "aac", "mp3", "ogg", "opus",
            "jpg", "jpeg", "png", "webp", "gif", "bmp",
            "key", "srt", "ass", "vtt", "ssa", "sub", "zip",
        )

        internal fun isDefiniteNonPlaylist(url: String, headers: Map<String, List<String>>): Boolean {
            val ct = headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                ?.value?.firstOrNull().orEmpty().lowercase(Locale.US)
            if ("mpegurl" in ct) return false
            val path = runCatching { URI(url).path.orEmpty() }.getOrDefault(url.substringBefore('?')).lowercase(Locale.US)
            if (path.endsWith(".m3u8") || path.endsWith(".m3u")) return false
            val ext = path.substringAfterLast('/', "").substringAfterLast('.', "")
            if (ext in BINARY_EXTS) return true
            return ct.startsWith("video/") || ct.startsWith("audio/") || ct.startsWith("image/")
        }

        /**
         * 核心流窥探与 M3U8 清洗入口（纯 JVM 可单测）：
         * 返回 null 表示直接走原始 delegate 透传；返回 Pair(stream, length) 表示替换读取流。
         */
        internal fun processStream(
            effectiveUrl: String,
            originalUrl: String,
            headers: Map<String, List<String>>,
            contentLength: Long,
            readChunk: (ByteArray, Int, Int) -> Int,
            fallbackTail: InputStream,
            rulesProvider: () -> List<AdRule>,
            onFiltered: ((AdFilter.Result) -> Unit)? = null,
        ): Pair<InputStream, Long>? {
            if (isDefiniteNonPlaylist(effectiveUrl, headers)) return null

            val peekBuf = ByteArray(64)
            var peekLen = 0
            var eof = false
            while (peekLen < peekBuf.size) {
                val n = readChunk(peekBuf, peekLen, peekBuf.size - peekLen)
                if (n == C.RESULT_END_OF_INPUT || n < 0) {
                    eof = true
                    break
                }
                peekLen += n
                if (peekLen >= 16) break
            }
            if (peekLen == 0) return null

            val head = String(peekBuf, 0, peekLen, Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
            if (!head.startsWith("#EXTM3U")) {
                val passthrough: InputStream = if (eof) {
                    ByteArrayInputStream(peekBuf, 0, peekLen)
                } else {
                    SequenceInputStream(ByteArrayInputStream(peekBuf, 0, peekLen), fallbackTail)
                }
                return passthrough to contentLength
            }

            val buf = ByteArrayOutputStream(maxOf(4096, peekLen))
            buf.write(peekBuf, 0, peekLen)
            var exceeded = false
            if (!eof) {
                val tmp = ByteArray(8192)
                while (true) {
                    val n = readChunk(tmp, 0, tmp.size)
                    if (n == C.RESULT_END_OF_INPUT || n < 0) break
                    buf.write(tmp, 0, n)
                    if (buf.size() > AdFilter.MAX_PLAYLIST_BYTES) {
                        exceeded = true
                        break
                    }
                }
            }
            val rawBytes = buf.toByteArray()
            if (exceeded) {
                return SequenceInputStream(ByteArrayInputStream(rawBytes), fallbackTail) to contentLength
            }
            val text = rawBytes.toString(Charsets.UTF_8)
            val res = AdFilter.cleanM3u8Result(
                url = effectiveUrl,
                content = text,
                configRules = rulesProvider(),
                extraUrls = if (effectiveUrl == originalUrl) emptyList() else listOf(originalUrl),
            )
            if (res.modified) {
                runCatching { onFiltered?.invoke(res) }
            }
            val outBytes = if (res.content === text) rawBytes else res.content.toByteArray(Charsets.UTF_8)
            return ByteArrayInputStream(outBytes) to outBytes.size.toLong()
        }
    }
}
