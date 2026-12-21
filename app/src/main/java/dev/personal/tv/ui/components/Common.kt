package dev.personal.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import dev.personal.tv.data.Store
import dev.personal.tv.data.Title
import dev.personal.tv.ui.theme.Palette
import dev.personal.tv.ui.theme.Serif
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------------------
// 文字
// ---------------------------------------------------------------------------

@Composable
fun T(
    text: String,
    size: TextUnit,
    color: Color = Palette.T1,
    weight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier,
    serif: Boolean = false,
    spacing: TextUnit = TextUnit.Unspecified,
    lines: Int = 1,
    lineHeight: TextUnit = TextUnit.Unspecified,
) {
    Text(
        text = text,
        modifier = modifier,
        style = TextStyle(
            fontSize = size,
            color = color,
            fontWeight = weight,
            fontFamily = if (serif) Serif else FontFamily.Default,
            letterSpacing = spacing,
            lineHeight = lineHeight,
        ),
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * 片名大字：衬线、加粗、字距拉开。
 * 一行放不下先缩字号（最小到六成），还放不下再折成两行——长片名（「3年A班：从现在起，大家都是人质」）不再被省略号吃掉。
 * 量好之前不画，免得先闪一下大字。
 */
@Composable
fun DisplayTitle(text: String, size: TextUnit, modifier: Modifier = Modifier, spacing: Float = 0.06f) {
    // 先按片名字数估算初始缩放，减少长片名在 onTextLayout 里连做 4–5 帧重排
    val initialScale = when {
        text.length >= 14 -> 0.62f
        text.length >= 10 -> 0.76f
        text.length >= 7 -> 0.88f
        else -> 1f
    }
    var scale by remember(text, size) { mutableStateOf(initialScale) }
    var lines by remember(text, size) { mutableStateOf(if (text.length >= 16) 2 else 1) }
    var ready by remember(text, size) { mutableStateOf(false) }
    val fs = size * scale
    Text(
        text = text,
        modifier = modifier.drawWithContent { if (ready) drawContent() },
        style = TextStyle(
            fontSize = fs, color = Palette.T1, fontWeight = FontWeight.ExtraBold, fontFamily = Serif,
            letterSpacing = spacing.em, lineHeight = fs * 1.15f,
        ),
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { r ->
            when {
                !r.hasVisualOverflow -> ready = true
                scale > 0.62f -> scale *= 0.88f
                lines == 1 -> lines = 2
                else -> ready = true
            }
        },
    )
}

@Composable
fun Dot() = T("·", 12.sp, Palette.T3, modifier = Modifier.padding(horizontal = 7.dp))

// ---------------------------------------------------------------------------
// 统一气泡、角标与豆瓣评分
// ---------------------------------------------------------------------------

/** 语义状态角标/胶囊色调：避免高饱和刺眼实心块，聚焦亮底时自动反色保对比 */
enum class BadgeTone {
    NEUTRAL,
    POSITIVE,
    ACCENT,
    DANGER,
}

/**
 * 统一极简元数据微标（对标 Apple TV 4K / HDR 紧凑小圆角微标）：
 * 无刺眼描边，克制暗底 + 柔和语义字色；[onLight] = true 时用于聚焦后的丝光白底行内。
 */
@Composable
fun StatusBadge(
    text: String,
    tone: BadgeTone = BadgeTone.NEUTRAL,
    modifier: Modifier = Modifier,
    onLight: Boolean = false,
    pill: Boolean = false,
    fontSize: TextUnit = 8.5.sp,
    horizontalPadding: Dp = 5.5.dp,
    verticalPadding: Dp = 1.5.dp,
) {
    val fg = if (onLight) {
        when (tone) {
            BadgeTone.NEUTRAL -> Palette.Bg.copy(alpha = 0.78f)
            BadgeTone.POSITIVE -> Color(0xFF146C35)
            BadgeTone.ACCENT -> Color(0xFF92400E)
            BadgeTone.DANGER -> Color(0xFFB91C1C)
        }
    } else {
        when (tone) {
            BadgeTone.NEUTRAL -> Palette.T1.copy(alpha = 0.86f)
            BadgeTone.POSITIVE -> Palette.PositiveSoft
            BadgeTone.ACCENT -> Palette.AccentSoft
            BadgeTone.DANGER -> Palette.DangerSoft
        }
    }
    val corner = if (pill) 5.dp else 4.dp
    val shape = RoundedCornerShape(corner)
    val fill = if (onLight) {
        when (tone) {
            BadgeTone.NEUTRAL -> Palette.Bg.copy(alpha = 0.08f)
            BadgeTone.POSITIVE -> Color(0x1C15803D)
            BadgeTone.ACCENT -> Color(0x1EB45309)
            BadgeTone.DANGER -> Color(0x1CB91C1C)
        }
    } else {
        when (tone) {
            BadgeTone.NEUTRAL -> Color(0xB8181D26)
            BadgeTone.POSITIVE -> Color(0xCC12281C)
            BadgeTone.ACCENT -> Color(0xCC2A1F10)
            BadgeTone.DANGER -> Color(0xCC2A1617)
        }
    }
    Box(
        modifier.background(fill, shape).padding(horizontal = horizontalPadding, vertical = verticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        T(text, fontSize, fg, FontWeight.SemiBold, spacing = 0.02.em)
    }
}

/** 统一无边框电影 HUD 轻提示（Toast、播放器右上角状态条）：10dp 圆角深色哑光 + 柔投影 */
@Composable
fun FloatingBubble(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 11.5.sp,
    horizontalPadding: Dp = 16.dp,
    verticalPadding: Dp = 8.dp,
    lines: Int = 2,
) {
    Box(
        modifier
            .shadow(14.dp, RoundedCornerShape(10.dp), ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.55f))
            .glassSurface(10.dp, GlassTone.PANEL)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        T(text, fontSize, Palette.T1, FontWeight.Medium, lines = lines)
    }
}

@Composable
fun DoubanTag(height: Dp = 15.dp, fontSize: TextUnit = 8.5.sp) {
    StatusBadge(
        text = "豆瓣",
        tone = BadgeTone.POSITIVE,
        modifier = Modifier.heightIn(min = height),
        fontSize = fontSize,
        horizontalPadding = 5.dp,
        verticalPadding = 1.dp,
    )
}

@Composable
fun Stars(score: Float, size: TextUnit) {
    Box {
        T("★★★★★", size, Color.White.copy(alpha = 0.18f), spacing = 0.1.em)
        T(
            "★★★★★", size, Palette.Star, spacing = 0.1.em,
            modifier = Modifier.drawWithContent { clipRect(right = this.size.width * score / 10f) { this@drawWithContent.drawContent() } },
        )
    }
}

@Composable
fun Score(t: Title, size: TextUnit, star: Boolean = false) {
    val s = t.scoreText
    // 片源里来的没有豆瓣评分，不写「暂无评分」占地方
    if (s == null) { if (!t.fromSource) T("暂无评分", size * 0.85f, Palette.T3) }
    else T(if (star) "★ $s" else s, size, Palette.Star, FontWeight.Bold)
}

// ---------------------------------------------------------------------------
// 遥控器按键提示
// ---------------------------------------------------------------------------

@Composable
fun KeyCap(key: String) {
    Box(
        Modifier.defaultMinSize(minWidth = 20.dp, minHeight = 16.dp)
            .background(Color.White.copy(alpha = 0.09f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.5.dp, vertical = 1.5.dp),
        contentAlignment = Alignment.Center,
    ) { T(key, 8.sp, Palette.T1.copy(alpha = 0.85f), FontWeight.SemiBold) }
}

@Composable
fun Hint(key: String, text: String, size: TextUnit = 10.5.sp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        KeyCap(key)
        Spacer(Modifier.width(5.dp))
        T(text, size, Palette.T2)
    }
}

// ---------------------------------------------------------------------------
// 海报
// ---------------------------------------------------------------------------

/** 竖版海报卡片本体（不含下方文字），没线路时调暗并标「暂无线路」 */
@Composable
fun PosterCard(
    t: Title,
    titleSize: TextUnit,
    corner: Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onMenu: (() -> Unit)? = null,
    onFocus: (() -> Unit)? = null,
    showWish: Boolean = false,
    badge: String? = null,
    /** 宽 / 高，默认竖版 2:3；插件的横版海报、文件夹给别的比例 */
    ratio: Float = 2f / 3f,
) {
    val dim = t.lines == 0
    Focusable(onClick, modifier.aspectRatio(ratio), corner = corner, onMenu = onMenu, onFocus = onFocus) {
        PosterArt(
            t, titleSize,
            Modifier.fillMaxSize().then(
                if (dim) Modifier.graphicsLayer { alpha = 0.45f } else Modifier,
            ),
            bottomPadding = 9.dp,
        )
        if (dim) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)))
            StatusBadge(
                "暂无线路",
                BadgeTone.NEUTRAL,
                modifier = Modifier.align(Alignment.Center),
                fontSize = 8.5.sp,
                horizontalPadding = 7.dp,
                verticalPadding = 2.5.dp,
            )
        }
        if (showWish && t.id in Store.wish) {
            Box(
                Modifier.padding(5.dp).size(17.dp).background(Color(0xB810141C), RoundedCornerShape(5.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Favorite, null, Modifier.size(9.dp), tint = Palette.AccentSoft) }
        }
        if (badge != null) {
            StatusBadge(
                badge,
                BadgeTone.NEUTRAL,
                modifier = Modifier.align(Alignment.TopEnd).padding(5.dp),
                fontSize = 8.sp,
                horizontalPadding = 5.5.dp,
                verticalPadding = 2.dp,
            )
        }
    }
}

/** 海报 + 片名评分 + 年份地区，找片 / 想看 / 搜索的网格单元 */
@Composable
fun PosterCell(
    t: Title,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onMenu: (() -> Unit)? = null,
    onFocus: (() -> Unit)? = null,
    sub: String = "${t.year} · ${t.region}",
    starScore: Boolean = false,
    badge: String? = null,
    /** 挂在可聚焦的海报本体上（焦点记忆、FocusRequester 之类），外层 Column 拿不到焦点 */
    focusModifier: Modifier = Modifier,
    ratio: Float = 2f / 3f,
) {
    Column(modifier) {
        PosterCard(
            t, titleSize = if (t.name.length > 4) 11.sp else 12.sp, corner = 7.dp,
            modifier = focusModifier.fillMaxWidth(), onClick = onClick, onMenu = onMenu, onFocus = onFocus, showWish = true, badge = badge, ratio = ratio,
        )
        val a = if (t.lines == 0) 0.45f else 1f
        // 片名单独占两行（一行放不下的长片名、带副标题的不再被「…」吃掉），评分挪到下一行。
        // 两行的高度固定留出来，同一排的格子下面的字才对得齐
        val nameH = with(androidx.compose.ui.platform.LocalDensity.current) { (14.sp * 2).toDp() }
        Column(
            // 聚焦放大 + 白圈大约外扩 8dp，文字要让开
            Modifier.fillMaxWidth().padding(top = 10.dp).graphicsLayer { alpha = a },
        ) {
            T(t.name, 10.5.sp, weight = FontWeight.SemiBold, lines = 2, lineHeight = 14.sp, modifier = Modifier.heightIn(min = nameH))
            Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Score(t, 8.5.sp, star = starScore)
                if (sub.isNotBlank()) T(sub, 8.sp, Palette.T3)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 按钮与选项标签（Apple TV+ / Netflix 电影感小圆角矩形，去描边香肠胶囊）
// ---------------------------------------------------------------------------

/** 电影感圆角矩形操作按钮（10dp 圆角）：主 CTA 未聚焦态克制高亮暗底白字，聚焦态唯一浮起丝光白底黑字 */
@Composable
fun PillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 36.dp,
    primary: Boolean = false,
    corner: Dp = 10.dp,
    onFocus: (() -> Unit)? = null,
    content: @Composable RowScope.(fg: Color) -> Unit,
) {
    Focusable(onClick, modifier, corner = corner, scale = 1.04f, ring = false, onFocus = onFocus) { f ->
        val fg = if (f) Palette.Bg else Palette.T1
        val surface = when {
            f -> Modifier.focusBubbleSurface(corner)
            primary -> Modifier.background(Color.White.copy(alpha = 0.22f), RoundedCornerShape(corner))
            else -> Modifier.background(Color.White.copy(alpha = 0.10f), RoundedCornerShape(corner))
        }
        Row(
            Modifier.height(height).then(surface).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) { content(fg) }
    }
}

/**
 * 极简选项标签（彻底去描边胶囊）：
 * - [underline] = true 时采用 Netflix / Apple TV 无框纯文本标签，选中态以纯白加粗 + 底部极细短高亮条标识；
 * - 默认采用 8dp 无边框轻暗底，仅遥控器聚焦时浮起清晰利落的圆角矩形丝光白高亮。
 */
@Composable
fun Chip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: TextUnit = 10.5.sp,
    height: Dp = 27.dp,
    corner: Dp = 8.dp,
    onFocus: (() -> Unit)? = null,
    selectedBg: Color = Color.White.copy(alpha = 0.14f),
    idleBg: Color = Color.Transparent,
    dropdown: Boolean = false,
    emphasized: Boolean = false,
    underline: Boolean = false,
    selectedFg: Color = Palette.T1,
    mutedFocus: Boolean = false,
) {
    val customSolid = selectedBg.alpha > 0.5f
    Focusable(onClick, modifier, corner = corner, scale = if (mutedFocus) 1f else 1.04f, ring = false, onFocus = onFocus) { focused ->
        val f = focused && !mutedFocus
        val fg = when {
            f -> Palette.Bg
            selected -> selectedFg
            else -> Palette.T2
        }
        val surface = when {
            f -> Modifier.focusBubbleSurface(corner)
            underline -> Modifier
            selected && customSolid -> Modifier.background(selectedBg, RoundedCornerShape(corner))
            selected && emphasized -> Modifier.background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(corner))
            selected -> Modifier.background(Color.White.copy(alpha = 0.11f), RoundedCornerShape(corner))
            idleBg.alpha > 0f -> Modifier.background(Color.White.copy(alpha = 0.055f), RoundedCornerShape(corner))
            else -> Modifier
        }
        Column(
            Modifier.heightIn(min = height).then(surface).padding(horizontal = if (underline) 10.dp else 11.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(
                    text, size, fg,
                    when {
                        f -> FontWeight.SemiBold
                        selected && underline -> FontWeight.Bold
                        selected -> FontWeight.SemiBold
                        else -> FontWeight.Medium
                    },
                )
                if (dropdown) T(" ▾", size * 0.85f, fg.copy(alpha = 0.65f))
            }
            if (underline) {
                Box(
                    Modifier
                        .padding(top = 3.dp)
                        .width(16.dp)
                        .height(2.dp)
                        .background(
                            if (selected && !f) Palette.T1 else Color.Transparent,
                            RoundedCornerShape(1.dp),
                        ),
                )
            }
        }
    }
}

@Composable
fun Toggle(on: Boolean, modifier: Modifier = Modifier, onLight: Boolean = false) {
    val off = if (onLight) Palette.Bg.copy(alpha = 0.3f) else Color.White.copy(alpha = 0.18f)
    Box(
        modifier.size(28.dp, 16.dp).background(if (on) Palette.Douban else off, RoundedCornerShape(8.dp)),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.padding(2.dp).size(12.dp).background(Color.White, CircleShape)) }
}

// ---------------------------------------------------------------------------
// 杂项
// ---------------------------------------------------------------------------

/** 虚线框 */
fun Modifier.dashedBorder(color: Color, corner: Dp, width: Dp = 1.dp) = drawBehind {
    val w = width.toPx()
    drawRoundRect(
        color, cornerRadius = CornerRadius(corner.toPx()),
        style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
    )
}

@Composable
fun SectionTitle(text: String, sub: String? = null, size: TextUnit = 14.sp, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        T(text, size, weight = FontWeight.SemiBold)
        if (sub != null) T(sub, 10.sp, Palette.T3, modifier = Modifier.padding(start = 8.dp))
        trailing()
    }
}

@Composable
fun Clock() {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) { while (true) { now = Date(); delay(15_000) } }
    T(SimpleDateFormat("HH:mm", Locale.CHINA).format(now), 12.sp, Palette.T2)
}

fun fmtTime(sec: Int): String {
    val h = sec / 3600; val m = sec % 3600 / 60; val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

/** 12.4 万 */
fun fmtWan(n: Int): String = if (n >= 10_000) "%.1f 万".format(n / 10_000f) else "$n"

@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier, height: Dp = 3.dp) {
    Box(modifier.fillMaxWidth().height(height).background(Color.White.copy(alpha = 0.2f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height).background(Color.White))
    }
}
