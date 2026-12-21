package dev.personal.tv.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.personal.tv.ui.theme.Palette

/**
 * 10-foot 客厅影院哑光表面分级（对标 Apple TV+ / Netflix TV 的极简克制质感）：
 * - 去胶囊化、去常态描边框：常态仅用低存在感哑光半透明暗底，让海报与内容成为绝对主角；
 * - 聚焦态才浮现利落的圆角矩形实心温润丝光白高亮；
 * - 全部基于 drawWithCache 缓存画刷与描边，零每帧分配、不触发 RenderEffect 实时模糊，
 *   保证 Android 6–11 低配老电视盒子稳定 60fps。
 */
enum class GlassTone {
    /** 极轻次级信息卡（热度卡片、键盘按键、非活跃频道卡）— 无描边 */
    SUBTLE,
    /** 输入框与独立信息槽 — 极轻暗底 + 极淡轮廓便于暗底辨认 */
    RAIL,
    /** 独立可交互次级控件（无边框半透明暗灰按钮、评分卡）— 无常态描边框 */
    CONTROL,
    /** 当前选中项 / 强调态哑光暗灰底（未聚焦）— 无描边 */
    LENS,
    /** 悬浮面板与弹窗（Action Sheet、下拉列表、加载/出错卡、HUD Toast）— 深哑光 + 极微边缘层次 */
    PANEL,
    /** 压在海报/剧照上的紧凑极简角标底 — 无刺眼亮边 */
    BADGE,
}

/**
 * 零开销电影感哑光暗面：默认 10dp 圆角矩形（彻底告别默认香肠胶囊与满屏线框）。
 * 仅 PANEL / RAIL 保留极微弱边缘层次，普通控件与角标默认无描边框。
 */
fun Modifier.glassSurface(
    corner: Dp = 10.dp,
    tone: GlassTone = GlassTone.CONTROL,
    tint: Color? = null,
    rimTint: Color? = null,
): Modifier = drawWithCache {
    val fill = tint ?: when (tone) {
        GlassTone.SUBTLE -> Color(0x73181D26)
        GlassTone.RAIL -> Color(0xB30F131A)
        GlassTone.CONTROL -> Color(0x99222833)
        GlassTone.LENS -> Color(0xC82D3544)
        GlassTone.PANEL -> Color(0xF212161E)
        GlassTone.BADGE -> Color(0xBD10141C)
    }
    val sheenTop = when (tone) {
        GlassTone.SUBTLE -> Color.Transparent
        GlassTone.RAIL -> Color.White.copy(alpha = 0.025f)
        GlassTone.CONTROL -> Color.White.copy(alpha = 0.03f)
        GlassTone.LENS -> Color.White.copy(alpha = 0.05f)
        GlassTone.PANEL -> Color.White.copy(alpha = 0.035f)
        GlassTone.BADGE -> Color.Transparent
    }
    val showRim = rimTint != null || tone == GlassTone.PANEL || tone == GlassTone.RAIL
    val baseRim = rimTint ?: Color.White
    val rimAlpha = when {
        rimTint != null -> 0.22f
        tone == GlassTone.PANEL -> 0.09f
        tone == GlassTone.RAIL -> 0.08f
        else -> 0f
    }
    val r = corner.toPx()
    val cr = CornerRadius(r, r)
    val strokeW = 0.75.dp.toPx()
    val half = strokeW / 2f
    val sheenBrush = if (sheenTop.alpha > 0f) {
        Brush.verticalGradient(
            0f to sheenTop,
            0.38f to Color.Transparent,
            startY = 0f,
            endY = size.height,
        )
    } else null
    val rimStroke = Stroke(width = strokeW)
    val rimOffset = Offset(half, half)
    val rimSize = Size((size.width - strokeW).coerceAtLeast(0f), (size.height - strokeW).coerceAtLeast(0f))
    val rimCr = CornerRadius((r - half).coerceAtLeast(0f))
    val rimColor = baseRim.copy(alpha = rimAlpha)

    onDrawBehind {
        drawRoundRect(color = fill, cornerRadius = cr)
        if (sheenBrush != null) drawRoundRect(brush = sheenBrush, cornerRadius = cr)
        if (showRim && rimAlpha > 0f && rimSize.width > 0f && rimSize.height > 0f) {
            drawRoundRect(color = rimColor, topLeft = rimOffset, size = rimSize, cornerRadius = rimCr, style = rimStroke)
        }
    }
}

/**
 * TV 遥控器聚焦态高亮表面：利落的圆角矩形温润丝光白（默认 10dp），暗室 10-foot 醒目不眩光。
 */
fun Modifier.focusBubbleSurface(corner: Dp = 10.dp): Modifier = drawWithCache {
    val r = corner.toPx()
    val cr = CornerRadius(r, r)
    val fillBrush = Brush.verticalGradient(
        0f to Color(0xFFFAFBFD),
        1f to Palette.FocusFill,
        startY = 0f,
        endY = size.height,
    )

    onDrawBehind {
        drawRoundRect(brush = fillBrush, cornerRadius = cr)
    }
}

/**
 * 右侧全高哑光抽屉（如播放器线路面板、直播频道列表）：深邃不透脏底 + 左侧极细微分隔线。
 */
fun Modifier.glassDrawer(): Modifier = drawWithCache {
    val fill = Color(0xF40E1219)
    val edgeColor = Color.White.copy(alpha = 0.08f)
    val edgeW = 1.dp.toPx()
    onDrawBehind {
        drawRect(color = fill)
        drawRect(color = edgeColor, topLeft = Offset.Zero, size = Size(edgeW, size.height))
    }
}
