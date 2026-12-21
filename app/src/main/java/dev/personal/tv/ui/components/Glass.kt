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
 * 10-foot 客厅大屏玻璃/气泡材质分级（对标 Apple TV / Infuse / VidHub 的克制质感）：
 * - 深曜石烟熏半透明底 + 极细顶部微光漫射 + 柔和发丝描边，避免过亮蓝灰与塑料亮边；
 * - 全部基于 drawWithCache 缓存画刷与描边，零每帧分配、不触发 RenderEffect 实时模糊，
 *   保证 Android 6–11 低配老电视盒子稳定 60fps。
 */
enum class GlassTone {
    /** 极轻次级信息卡（热度卡片、辅助说明底板） */
    SUBTLE,
    /** 分段轨道容器（顶栏标签轨、找片分类轨、输入框） */
    RAIL,
    /** 独立可交互悬浮控件（搜索/设置胶囊、次级按钮、按键帽、豆瓣评分卡） */
    CONTROL,
    /** 轨道内当前选中项 / 强调态玻璃透镜（未聚焦） */
    LENS,
    /** 悬浮面板与气泡弹窗（Toast、菜单、首页动作浮层、加载/出错卡、信息栏） */
    PANEL,
    /** 压在海报/剧照上的高对比微磨砂角标底 */
    BADGE,
}

/**
 * 零开销微磨砂玻璃表面：深曜石半透明底 + 顶部克制高光漫射 + 方向性发丝描边。
 * [corner] 为 null 时自动取胶囊圆角（短边一半）。
 */
fun Modifier.glassSurface(
    corner: Dp? = null,
    tone: GlassTone = GlassTone.CONTROL,
    tint: Color? = null,
    rimTint: Color? = null,
): Modifier = drawWithCache {
    val fill = tint ?: when (tone) {
        GlassTone.SUBTLE -> Color(0x8A131720)
        GlassTone.RAIL -> Color(0xBA0D1117)
        GlassTone.CONTROL -> Color(0xA6161B24)
        GlassTone.LENS -> Color(0xCC212836)
        GlassTone.PANEL -> Color(0xEC0F131A)
        GlassTone.BADGE -> Color(0xCC0C1016)
    }
    val sheenTop = when (tone) {
        GlassTone.SUBTLE -> Color.White.copy(alpha = 0.04f)
        GlassTone.RAIL -> Color.White.copy(alpha = 0.05f)
        GlassTone.CONTROL -> Color.White.copy(alpha = 0.07f)
        GlassTone.LENS -> Color.White.copy(alpha = 0.12f)
        GlassTone.PANEL -> Color.White.copy(alpha = 0.06f)
        GlassTone.BADGE -> Color.White.copy(alpha = 0.05f)
    }
    val baseRim = rimTint ?: Color.White
    val rimAlphas = when (tone) {
        GlassTone.SUBTLE -> floatArrayOf(0.12f, 0.05f, 0.03f, 0.08f)
        GlassTone.RAIL -> floatArrayOf(0.14f, 0.06f, 0.03f, 0.09f)
        GlassTone.CONTROL -> floatArrayOf(0.18f, 0.08f, 0.04f, 0.11f)
        GlassTone.LENS -> floatArrayOf(0.28f, 0.12f, 0.06f, 0.16f)
        GlassTone.PANEL -> floatArrayOf(0.17f, 0.07f, 0.03f, 0.10f)
        GlassTone.BADGE -> floatArrayOf(0.18f, 0.08f, 0.04f, 0.12f)
    }
    val rimColors = rimAlphas.map { a ->
        if (rimTint != null) baseRim.copy(alpha = (a * 1.9f).coerceAtMost(0.45f))
        else baseRim.copy(alpha = a)
    }
    val r = corner?.toPx() ?: (size.minDimension / 2f)
    val cr = CornerRadius(r, r)
    val strokeW = 0.85.dp.toPx()
    val half = strokeW / 2f
    val sheenBrush = Brush.verticalGradient(
        0f to sheenTop,
        0.42f to Color.Transparent,
        startY = 0f,
        endY = size.height,
    )
    val rimBrush = Brush.linearGradient(
        colors = rimColors,
        start = Offset(0f, 0f),
        end = Offset(size.width, size.height),
    )
    val rimStroke = Stroke(width = strokeW)
    val rimOffset = Offset(half, half)
    val rimSize = Size((size.width - strokeW).coerceAtLeast(0f), (size.height - strokeW).coerceAtLeast(0f))
    val rimCr = CornerRadius((r - half).coerceAtLeast(0f))

    onDrawBehind {
        drawRoundRect(color = fill, cornerRadius = cr)
        drawRoundRect(brush = sheenBrush, cornerRadius = cr)
        if (rimSize.width > 0f && rimSize.height > 0f) {
            drawRoundRect(brush = rimBrush, topLeft = rimOffset, size = rimSize, cornerRadius = rimCr, style = rimStroke)
        }
    }
}

/**
 * TV 遥控器聚焦态胶囊/行表面：温润丝光白底 + 顶部轻柔光泽，在 10-foot 暗室客厅醒目而不刺眼。
 * [corner] 为 null 时自动取胶囊圆角（短边一半）。
 */
fun Modifier.focusBubbleSurface(corner: Dp? = null): Modifier = drawWithCache {
    val r = corner?.toPx() ?: (size.minDimension / 2f)
    val cr = CornerRadius(r, r)
    val fillBrush = Brush.verticalGradient(
        0f to Color(0xFFFAFBFD),
        1f to Palette.FocusFill,
        startY = 0f,
        endY = size.height,
    )
    val rimStroke = Stroke(width = 0.85.dp.toPx())
    val half = rimStroke.width / 2f
    val rimOffset = Offset(half, half)
    val rimSize = Size((size.width - rimStroke.width).coerceAtLeast(0f), (size.height - rimStroke.width).coerceAtLeast(0f))
    val rimCr = CornerRadius((r - half).coerceAtLeast(0f))
    val rimColor = Color.White.copy(alpha = 0.85f)

    onDrawBehind {
        drawRoundRect(brush = fillBrush, cornerRadius = cr)
        if (rimSize.width > 0f && rimSize.height > 0f) {
            drawRoundRect(color = rimColor, topLeft = rimOffset, size = rimSize, cornerRadius = rimCr, style = rimStroke)
        }
    }
}

/**
 * 右侧全高玻璃抽屉（如播放器线路面板、直播频道列表）：深曜石半透明底 + 左侧发丝光边。
 */
fun Modifier.glassDrawer(): Modifier = drawWithCache {
    val fill = Color(0xF00E1219)
    val sideSheen = Brush.horizontalGradient(
        0f to Color.White.copy(alpha = 0.05f),
        0.14f to Color.Transparent,
        startX = 0f,
        endX = size.width,
    )
    val edgeBrush = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.18f),
        0.35f to Color.White.copy(alpha = 0.10f),
        0.85f to Color.White.copy(alpha = 0.05f),
        1f to Color.White.copy(alpha = 0.12f),
    )
    val edgeW = 1.dp.toPx()
    onDrawBehind {
        drawRect(color = fill)
        drawRect(brush = sideSheen)
        drawRect(brush = edgeBrush, topLeft = Offset.Zero, size = Size(edgeW, size.height))
    }
}
