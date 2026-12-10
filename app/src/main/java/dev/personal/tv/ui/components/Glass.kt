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

/**
 * 轻量液态玻璃材质分级（参考 liquidglass.onemorethink.dev 的光学层次与布局克制原则）：
 * 仅用于悬浮导航、胶囊控件、浮标与弹窗，不污染影视海报本身；
 * 全部基于 drawWithCache 缓存画刷与描边，零每帧分配、不触发 RenderEffect 实时模糊，
 * 保证 Android 6–11 低配老电视盒子同样稳定 60fps。
 */
enum class GlassTone {
    /** 分段轨道容器（顶栏标签轨、找片分类轨） */
    RAIL,
    /** 独立悬浮控件（搜索/设置胶囊、次级按钮、片尾「下一集」浮标、豆瓣评分卡） */
    CONTROL,
    /** 悬浮面板与弹窗（Toast、菜单、加载卡、出错弹窗、信息栏） */
    PANEL,
    /** 分段轨内当前选中项的玻璃透镜（未聚焦态） */
    LENS,
}

/**
 * 零开销液态玻璃表面：深色烟熏半透明底 + 顶部微弱高光漫射 + 左上至右下方向性 1px 镜面描边。
 * [corner] 为 null 时自动取胶囊圆角（高度一半）。
 */
fun Modifier.glassSurface(
    corner: Dp? = null,
    tone: GlassTone = GlassTone.CONTROL,
    tint: Color? = null,
): Modifier = drawWithCache {
    val fill = tint ?: when (tone) {
        GlassTone.RAIL -> Color(0xA610151F)
        GlassTone.CONTROL -> Color(0x8E161C27)
        GlassTone.PANEL -> Color(0xE011161F)
        GlassTone.LENS -> Color(0x2EFFFFFF)
    }
    val sheenTop = when (tone) {
        GlassTone.RAIL -> Color.White.copy(alpha = 0.08f)
        GlassTone.CONTROL -> Color.White.copy(alpha = 0.11f)
        GlassTone.PANEL -> Color.White.copy(alpha = 0.06f)
        GlassTone.LENS -> Color.White.copy(alpha = 0.18f)
    }
    val rimColors = when (tone) {
        GlassTone.LENS -> listOf(
            Color.White.copy(alpha = 0.44f),
            Color.White.copy(alpha = 0.16f),
            Color.White.copy(alpha = 0.08f),
            Color.White.copy(alpha = 0.28f),
        )
        GlassTone.CONTROL -> listOf(
            Color.White.copy(alpha = 0.30f),
            Color.White.copy(alpha = 0.11f),
            Color.White.copy(alpha = 0.05f),
            Color.White.copy(alpha = 0.18f),
        )
        GlassTone.RAIL -> listOf(
            Color.White.copy(alpha = 0.24f),
            Color.White.copy(alpha = 0.09f),
            Color.White.copy(alpha = 0.04f),
            Color.White.copy(alpha = 0.15f),
        )
        GlassTone.PANEL -> listOf(
            Color.White.copy(alpha = 0.22f),
            Color.White.copy(alpha = 0.08f),
            Color.White.copy(alpha = 0.04f),
            Color.White.copy(alpha = 0.14f),
        )
    }
    val r = corner?.toPx() ?: (size.minDimension / 2f)
    val cr = CornerRadius(r, r)
    val strokeW = 0.9.dp.toPx()
    val half = strokeW / 2f
    val sheenBrush = Brush.verticalGradient(
        0f to sheenTop,
        0.48f to Color.Transparent,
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
 * 右侧全高玻璃抽屉（如播放器线路面板）：深烟熏底 + 左侧 1dp 垂直折射高光边。
 */
fun Modifier.glassDrawer(): Modifier = drawWithCache {
    val fill = Color(0xEB10141C)
    val sideSheen = Brush.horizontalGradient(
        0f to Color.White.copy(alpha = 0.06f),
        0.16f to Color.Transparent,
        startX = 0f,
        endX = size.width,
    )
    val edgeBrush = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.26f),
        0.35f to Color.White.copy(alpha = 0.14f),
        0.85f to Color.White.copy(alpha = 0.08f),
        1f to Color.White.copy(alpha = 0.18f),
    )
    val edgeW = 1.dp.toPx()
    onDrawBehind {
        drawRect(color = fill)
        drawRect(brush = sideSheen)
        drawRect(brush = edgeBrush, topLeft = Offset.Zero, size = Size(edgeW, size.height))
    }
}
