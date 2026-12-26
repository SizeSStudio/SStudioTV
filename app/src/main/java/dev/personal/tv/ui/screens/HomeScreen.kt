package dev.personal.tv.ui.screens

import dev.personal.tv.data.Resume
import dev.personal.tv.data.Target
import dev.personal.tv.source.Lines
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.layout.onSizeChanged
import dev.personal.tv.ui.theme.EaseOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Canvas
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import dev.personal.tv.data.Catalog
import dev.personal.tv.data.HomePlayOption
import dev.personal.tv.data.HomeSecondKind
import dev.personal.tv.data.Progress
import dev.personal.tv.data.Store
import dev.personal.tv.data.Title
import dev.personal.tv.ui.LocalNav
import dev.personal.tv.ui.MenuItem
import dev.personal.tv.ui.Tab
import dev.personal.tv.ui.components.BadgeTone
import dev.personal.tv.ui.components.DisplayTitle
import dev.personal.tv.ui.components.Dot
import dev.personal.tv.ui.components.DoubanTag
import dev.personal.tv.ui.components.EdgeScroll
import dev.personal.tv.ui.components.FocusMemory
import dev.personal.tv.ui.components.Focusable
import dev.personal.tv.ui.components.GlassTone
import dev.personal.tv.ui.components.Hint
import dev.personal.tv.ui.components.NoScroll
import dev.personal.tv.ui.components.PillButton
import dev.personal.tv.ui.components.PosterCard
import dev.personal.tv.ui.components.ProgressLine
import dev.personal.tv.ui.components.SectionTitle
import dev.personal.tv.ui.components.Stars
import dev.personal.tv.ui.components.StatusBadge
import dev.personal.tv.ui.components.T
import dev.personal.tv.ui.components.Landscape
import dev.personal.tv.ui.components.UserInput
import dev.personal.tv.source.Eps
import dev.personal.tv.source.Sources
import dev.personal.tv.ui.components.dashedBorder
import dev.personal.tv.ui.components.fmtTime
import dev.personal.tv.ui.components.fmtWan
import dev.personal.tv.ui.components.focusBubbleSurface
import dev.personal.tv.ui.components.glassSurface
import dev.personal.tv.ui.components.remembered
import dev.personal.tv.ui.theme.Dimens
import dev.personal.tv.ui.theme.Palette
import dev.personal.tv.ui.theme.TvScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Bg = Palette.Bg

private data class HomeActionTrigger(val title: Title, val progress: Progress?, val anchorKey: String)

/** 首页：大背景是焦点那部，只有两行——继续观看、最近热门 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HomeScreen(mem: FocusMemory) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val cw by remember { derivedStateOf { Store.continueWatching() } }
    val hot by remember { derivedStateOf { Catalog.hot().filter { it.id !in Store.progress }.take(14) } }
    /** 热门海报宽度，跟设置里的「海报大小」 */
    val hotW = 75.dp * dev.personal.tv.data.Prefs.posterScale

    var focusedId by rememberSaveable { mutableStateOf<String?>(null) }
    val focused = (focusedId ?: cw.firstOrNull()?.first?.id ?: hot.firstOrNull()?.id)?.let { Catalog.get(it) }
    // 背景跟随焦点：停留片刻才换，避免快速划过时一直闪
    var backdrop by remember { mutableStateOf(focused) }
    LaunchedEffect(focused?.id) { delay(if (dev.personal.tv.data.DeviceTier.lowEnd) 360 else 280); backdrop = focused }

    // 首页点击卡片弹出的三选项动作浮层（继续播 / 下一集 / 详情）与精准回焦锚点
    val cardReqs = remember { HashMap<String, FocusRequester>() }
    fun reqFor(key: String) = cardReqs.getOrPut(key) { FocusRequester() }
    var actionTrigger by remember { mutableStateOf<HomeActionTrigger?>(null) }
    var restoreKey by remember { mutableStateOf<String?>(null) }
    var restoreTick by remember { mutableIntStateOf(0) }
    val hotListState = rememberLazyListState()
    val cwListState = rememberLazyListState()
    var hadHot by remember { mutableStateOf(hot.isNotEmpty()) }
    LaunchedEffect(hot.isNotEmpty()) {
        if (!hadHot && hot.isNotEmpty()) {
            hadHot = true
            hotListState.scrollToItem(0)
            // 冷启动首次拉回豆瓣热门：若无继续观看且用户尚未操作，自动将首焦落到第一张热门卡片
            if (cw.isEmpty() && !Sources.empty && UserInput.lastKeyNanos == 0L && (mem.lastKey == null || mem.lastKey?.startsWith("tab:") == true)) {
                val firstId = hot.first().id
                focusedId = firstId
                restoreKey = "hot:$firstId"
                restoreTick++
            }
        }
    }
    LaunchedEffect(restoreTick) {
        val k = restoreKey ?: return@LaunchedEffect
        if (restoreTick == 0) return@LaunchedEffect
        mem.lastKey = k
        withFrameNanos { }
        delay(40)
        if (runCatching { cardReqs[k]?.requestFocus() }.isFailure) {
            delay(60)
            runCatching { cardReqs[k]?.requestFocus() }
        }
    }

    /** 移出继续观看并平滑把焦点与 Hero 移交到相邻有效卡片（三选项弹窗与菜单键共用） */
    fun removeFromContinue(title: Title, toastMsg: String) {
        val idx = cw.indexOfFirst { it.first.id == title.id }
        val neighborCw = when {
            idx >= 0 && idx + 1 < cw.size -> cw[idx + 1].first
            idx > 0 -> cw[idx - 1].first
            else -> null
        }
        val nextTargetId = neighborCw?.id ?: hot.firstOrNull()?.id
        val nextKey = when {
            neighborCw != null -> "cw:${neighborCw.id}"
            hot.isNotEmpty() -> "hot:${hot.first().id}"
            Sources.empty -> "onboard"
            else -> "more"
        }
        Store.hideFromContinue(title.id)
        nav.toast(toastMsg)
        focusedId = nextTargetId
        restoreKey = nextKey
        restoreTick++
    }

    /** 热门卡片选「不感兴趣」后平滑把焦点与 Hero 移交到相邻有效卡片 */
    fun afterHideHot(title: Title) {
        val idx = hot.indexOfFirst { it.id == title.id }
        val neighborHot = when {
            idx >= 0 && idx + 1 < hot.size -> hot[idx + 1]
            idx > 0 -> hot[idx - 1]
            else -> null
        }
        val nextTargetId = neighborHot?.id ?: cw.firstOrNull()?.first?.id
        val nextKey = when {
            neighborHot != null -> "hot:${neighborHot.id}"
            cw.isNotEmpty() -> "cw:${cw.first().first.id}"
            Sources.empty -> "onboard"
            else -> "more"
        }
        focusedId = nextTargetId
        restoreKey = nextKey
        restoreTick++
    }

    // 热门行入口焦点：从继续观看或引导横幅按 ↓ 时始终精准落到首张或上次停过的热门卡
    var lastHotId by rememberSaveable { mutableStateOf<String?>(null) }
    val hotEntryId = hot.firstOrNull { it.id == lastHotId }?.id ?: hot.firstOrNull()?.id
    var hotEntryAttached by remember(hotEntryId) { mutableStateOf(false) }

    // 焦点到「最近热门」时：大标题不动，继续观看这一行往上收起，热门顶到它的位置
    var hotFocused by remember { mutableStateOf(false) }
    var cwH by remember { mutableIntStateOf(0) }
    val shift by animateFloatAsState(if (hotFocused) -cwH.toFloat() else 0f, tween(if (dev.personal.tv.data.DeviceTier.lowEnd) 160 else 240, easing = EaseOut), label = "rows")
    val cwAlpha by animateFloatAsState(if (hotFocused) 0f else 1f, tween(if (dev.personal.tv.data.DeviceTier.lowEnd) 120 else 180), label = "cw")

    Box(Modifier.fillMaxSize()) {
        Crossfade(backdrop, animationSpec = tween(dev.personal.tv.data.DeviceTier.crossfadeMs), label = "backdrop") { a ->
            // 有横版剧照铺满；没有就把完整的竖海报摆在右上（继续观看那一行上面），不裁
            if (a != null) Landscape(
                a, Modifier.fillMaxSize().padding(start = 260.dp, bottom = 130.dp),
                posterInset = PaddingValues(top = 56.dp, end = Dimens.SafeH, bottom = 84.dp),
            )
        }
        Box(Modifier.fillMaxSize().homeScrims())

        Box(Modifier.padding(start = Dimens.SafeH, top = 92.dp).height(196.dp)) {
            when {
                focused != null -> HeroInfo(focused, Store.progress[focused.id], hot.indexOf(focused))
                Catalog.loading -> T("正在获取片单…", 13.sp, Palette.T2)
                Catalog.error != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    T("首页暂时没有内容", 20.sp, weight = FontWeight.SemiBold)
                    T(Catalog.error!!, 11.sp, Palette.T3)
                    PillButton(
                        onClick = {
                            scope.launch {
                                val ok = Catalog.refreshHot(force = true)
                                nav.toast(if (ok) "已更新豆瓣最新热门" else (Catalog.error ?: "豆瓣刷新失败"))
                            }
                        },
                        modifier = Modifier.padding(top = 4.dp).remembered(mem, "hot:retry", isDefault = cw.isEmpty() && !Sources.empty),
                        height = 32.dp,
                        primary = true,
                    ) { fg ->
                        Icon(Icons.Filled.Refresh, null, Modifier.size(13.dp), tint = fg)
                        T("重新获取豆瓣片单", 11.sp, fg, FontWeight.SemiBold)
                    }
                }
            }
        }

        NoScroll {
            Box(Modifier.fillMaxSize().padding(top = if (Sources.empty && cw.isEmpty()) 276.dp else 296.dp).clipToBounds()) {
            Column(
                Modifier.wrapContentHeight(Alignment.Top, unbounded = true)
                    .graphicsLayer { translationY = shift }.padding(top = 10.dp),
            ) {
                if (Sources.empty) Focusable(
                    onClick = { nav.openSources() },
                    modifier = Modifier.padding(start = Dimens.SafeH, bottom = 12.dp)
                        .focusProperties {
                            down = if (cw.isEmpty() && hotEntryAttached && hotEntryId != null) reqFor("hot:$hotEntryId") else FocusRequester.Default
                        }
                        .remembered(mem, "onboard", isDefault = true),
                    corner = 10.dp, scale = 1.03f, ring = false,
                ) { f ->
                    Row(
                        Modifier
                            .then(if (f) Modifier.focusBubbleSurface(10.dp) else Modifier.glassSurface(10.dp, GlassTone.CONTROL))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(7.dp).background(if (f) Palette.Douban else Palette.PositiveSoft, CircleShape))
                        Column {
                            T("还没有片源 · 加一个才能播放", 13.sp, if (f) Palette.Bg else Palette.T1, FontWeight.SemiBold)
                            T("SStudioTV 不自带片源。手机扫码或输入一个影视仓 / TVBox 配置地址", 9.5.sp, if (f) Palette.Bg.copy(alpha = 0.65f) else Palette.T2)
                        }
                        T("›", 16.sp, if (f) Palette.Bg else Palette.T2)
                    }
                }
                if (cw.isNotEmpty()) Column(Modifier.onSizeChanged { cwH = it.height }.graphicsLayer { alpha = cwAlpha }) {
                    SectionTitle("继续观看", "按最近观看排序", modifier = Modifier.padding(start = Dimens.SafeH))
                    EdgeScroll {
                        LazyRow(
                            state = cwListState,
                            contentPadding = PaddingValues(horizontal = Dimens.SafeH, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(15.dp),
                        ) {
                            items(cw, key = { it.first.id }) { (t, p) ->
                                val key = "cw:${t.id}"
                                ContinueCard(
                                    t, p,
                                    Modifier.focusRequester(reqFor(key)).remembered(mem, key, isDefault = !Sources.empty && t.id == cw.first().first.id),
                                    onFocus = { focusedId = t.id },
                                    onOpenActions = { actionTrigger = HomeActionTrigger(t, p, key) },
                                    onRemoveFromMenu = { removeFromContinue(t, "已移出，观看记录不会删除") },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                Column(
                    Modifier
                        .graphicsLayer { alpha = if (hotFocused) 1f else 0.85f }
                        .onFocusChanged { hotFocused = it.hasFocus },
                ) {
                    SectionTitle("最近热门", "豆瓣", modifier = Modifier.padding(start = Dimens.SafeH))
                    EdgeScroll {
                        LazyRow(
                            state = hotListState,
                            modifier = Modifier
                                .focusProperties {
                                    enter = {
                                        if (hotEntryAttached && hotEntryId != null) reqFor("hot:$hotEntryId") else FocusRequester.Default
                                    }
                                }
                                .focusGroup(),
                            contentPadding = PaddingValues(horizontal = Dimens.SafeH, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            items(hot, key = { it.id }) { t ->
                                val key = "hot:${t.id}"
                                if (t.id == hotEntryId) {
                                    DisposableEffect(hotEntryId) {
                                        hotEntryAttached = true
                                        onDispose { hotEntryAttached = false }
                                    }
                                }
                                PosterCard(
                                    t, if (t.name.length > 4) 9.sp else 10.sp, 6.dp,
                                    Modifier.size(hotW, hotW * 1.5f).focusRequester(reqFor(key)).remembered(mem, key, isDefault = !Sources.empty && cw.isEmpty() && t == hot.first()),
                                    onClick = { nav.openDetail(t.id) },
                                    onMenu = {
                                        nav.posterMenu(
                                            t,
                                            extra = listOf(
                                                MenuItem("刷新豆瓣最新热门") {
                                                    scope.launch {
                                                        val ok = Catalog.refreshHot(force = true)
                                                        nav.toast(if (ok) "已刷新豆瓣最新热门" else (Catalog.error ?: "豆瓣刷新失败"))
                                                    }
                                                },
                                            ),
                                            onHidden = { afterHideHot(t) },
                                        )
                                    },
                                    onFocus = { focusedId = t.id; lastHotId = t.id },
                                )
                            }
                            if (hot.isNotEmpty()) {
                                item(key = "more") {
                                    Focusable(
                                        onClick = { nav.selectTab(Tab.FIND, focusContent = true) },
                                        modifier = Modifier.size(150.dp, hotW * 1.5f).focusRequester(reqFor("more")).remembered(mem, "more"),
                                        corner = 6.dp,
                                    ) { f ->
                                        Column(
                                            Modifier.fillMaxSize()
                                                .background(if (f) Palette.Ghost8 else Color.Transparent)
                                                .dashedBorder(Color.White.copy(alpha = 0.18f), 6.dp)
                                                .padding(horizontal = 14.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                                        ) {
                                            T("更多去找片", 12.sp, Palette.T2)
                                            T("榜单 · 分类 · 筛选", 9.sp, Palette.T3)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }

        actionTrigger?.let { trig ->
            HomeActionDialog(
                t = trig.title,
                p = trig.progress,
                onDismiss = {
                    val k = trig.anchorKey
                    actionTrigger = null
                    restoreKey = k
                    restoreTick++
                },
                onPlay = { opt ->
                    val tg = opt.target ?: return@HomeActionDialog
                    actionTrigger = null
                    if (Sources.empty) {
                        nav.toast("还没有片源，请先添加片源后再播放")
                        nav.openSources()
                    } else {
                        nav.play(trig.title.id, tg.ep, tg.name, resumeAtMs = opt.resumeAtMs)
                    }
                },
                onRemoveRecord = {
                    actionTrigger = null
                    removeFromContinue(trig.title, "已将《${trig.title.name}》移出继续观看")
                },
                onDetail = {
                    actionTrigger = null
                    nav.openDetail(trig.title.id)
                },
            )
        }
    }
}

private fun Modifier.homeScrims() = drawWithCache {
    val left = Brush.horizontalGradient(
        // 背景图从左边 260dp 开始：到那儿之前必须全遮住，否则亮的图会露出一条竖边
        0f to Bg, 0.28f to Bg, 0.6f to Bg.copy(alpha = 0.35f), 0.8f to Color.Transparent,
    )
    val bottom = Brush.verticalGradient(
        0f to Color.Transparent, 0.32f to Color.Transparent, 0.52f to Bg.copy(alpha = 0.6f), 0.7f to Bg, 1f to Bg,
    )
    val top = Brush.verticalGradient(0f to Bg.copy(alpha = 0.8f), 0.2f to Color.Transparent)
    // 右上角是时钟和设置；剧照常把片名题字放在这个角，压暗一点免得糊在一起
    val corner = Brush.radialGradient(
        0f to Bg.copy(alpha = 0.92f), 0.45f to Bg.copy(alpha = 0.7f), 1f to Color.Transparent,
        center = Offset(size.width, 0f), radius = size.width * 0.3f,
    )
    onDrawBehind {
        drawRect(left)
        drawRect(bottom)
        drawRect(top)
        drawRect(corner)
    }
}

@Composable
private fun HeroInfo(t: Title, p: Progress?, hotRank: Int) {
    Column(Modifier.width(540.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(4.dp).background(Palette.Star, CircleShape))
            Spacer(Modifier.width(6.dp))
            val tg = p?.let { resumeTarget(t, it) }
            val eyebrow = when {
                p != null && Store.newEpisodes(t, p) > 0 -> "有更新 · 你看完了第 ${p.ep} 集，已更新至 ${t.airedEps} 集"
                p != null && t.isEpisodic && p.finishedEp && tg != null && !tg.resume ->
                    "看完${p.epText(t.name)} · 下一集 ${tg.text(t)}" + (restText(t, p)?.let { " · $it" } ?: "")
                p != null && t.isEpisodic && p.finishedEp ->
                    "看完${p.epText(t.name)}" + (restText(t, p)?.let { " · $it" } ?: "")
                p != null && t.isEpisodic -> "继续观看 · ${p.epText(t.name)} · 剩余 ${p.remainingMin} 分钟" + (restText(t, p)?.let { " · $it" } ?: "")
                p != null && p.finishedEp -> "看完了 · 电影"
                p != null -> "继续观看 · 电影 · 剩余 ${p.remainingMin} 分钟"
                hotRank >= 0 -> "豆瓣 · 最近热门" + if (t.ratingCount > 0) " · ${fmtWan(t.ratingCount)}人评价" else ""
                else -> t.kind.label
            }
            T(eyebrow, 11.sp, Palette.T2, spacing = 0.04.sp)
        }
        DisplayTitle(t.name, 52.sp, Modifier.padding(top = 8.dp, bottom = 10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (t.fromSource) {
                // 片源里来的（站点浏览、片源搜索），没有豆瓣评分
                StatusBadge("片源", BadgeTone.NEUTRAL, fontSize = 9.sp, horizontalPadding = 6.dp, verticalPadding = 1.5.dp)
            } else {
                DoubanTag()
                if (t.score != null) {
                    T(t.scoreText!!, 15.sp, Palette.Star, FontWeight.Bold, Modifier.padding(start = 7.dp, end = 5.dp))
                    Stars(t.score, 10.sp)
                } else T("暂无评分", 11.sp, Palette.T3, modifier = Modifier.padding(start = 7.dp))
            }
            if (t.year > 0) { Dot(); T("${t.year}", 12.sp, Palette.T2) }
            if (t.genres.isNotEmpty()) { Dot(); T(t.genres.take(2).joinToString(" / "), 12.sp, Palette.T2) }
            if (t.epsText.isNotEmpty()) { Dot(); T(t.epsText, 12.sp, Palette.T2) }
        }
        if (p == null) {
            val line = t.oneLiner.ifEmpty {
                listOfNotNull(t.director.takeIf { it.isNotEmpty() }?.let { "导演 $it" }, t.cast.takeIf { it.isNotEmpty() }?.let { "主演 " + it.joinToString(" / ") })
                    .joinToString("  ·  ")
            }
            if (line.isNotEmpty()) T(line, 11.sp, Palette.T2, lines = 2, lineHeight = 18.sp, modifier = Modifier.padding(top = 10.dp).width(460.dp))
        }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (p != null) {
                Hint("OK", "继续播 · 下一集 · 详情")
                Hint("菜单", "找类似 · 移出列表")
            } else {
                Hint("OK", "查看详情")
                Hint("菜单", "加入想看 · 找类似")
            }
        }
    }
}

/**
 * 追剧进度的第二行：「后面还有 21 集」「追到最新 · 共 30 集」「最后一集」。
 * 按序号的看豆瓣的已播集数；按名字分期的综艺看线路（线路还没搜过就不显示）。算不出来返回 null。
 */
internal fun restText(t: Title, p: Progress): String? {
    if (!t.isEpisodic) return null
    val cur = p.episodeNo(t.name)
    if (p.isNamed(t.name) || cur == null) {
        val eps = Lines.ref(Lines.get(t.id), p.line, t.name)?.episodes ?: return null
        val i = p.epName?.let { Eps.indexOf(eps, it, t.name) } ?: -1
        if (i < 0) return null
        val rest = Eps.mainCount(eps.drop(i + 1), t.name)
        return if (rest > 0) "后面还有 $rest 期" else "追到最新一期"
    }
    val aired = t.airedEps
    if (aired <= 1 || cur > aired) return null
    val rest = aired - cur
    val updating = t.totalEps > aired
    return when {
        rest > 0 -> "后面还有 $rest 集" + if (updating) " · 更新中" else ""
        updating -> "追到最新 · 共 ${t.totalEps} 集"
        else -> "最后一集"
    }
}

/** 看完了这一集就播下一集，否则接着这一集；线路搜过就按线路里的名字找下一集 */
internal fun resumeTarget(t: Title, p: Progress): Target? =
    Resume.target(t, p, Lines.ref(Lines.get(t.id), p.line, t.name)?.episodes)

@Composable
private fun ContinueCard(
    t: Title,
    p: Progress,
    modifier: Modifier,
    onFocus: () -> Unit,
    onOpenActions: () -> Unit,
    onRemoveFromMenu: () -> Unit,
) {
    val nav = LocalNav.current
    val newEps = Store.newEpisodes(t, p)
    Focusable(
        onClick = onOpenActions,
        modifier = modifier.size(220.dp, 124.dp),
        onFocus = onFocus,
        onMenu = {
            nav.showMenu(
                t,
                listOf(
                    MenuItem("打开详情") { nav.openDetail(t.id) },
                    MenuItem("找类似") { nav.openDetail(t.id, similar = true) },
                    MenuItem("移出继续观看") { onRemoveFromMenu() },
                ),
            )
        },
    ) {
        Landscape(t, Modifier.fillMaxSize())
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                // 浅色剧照（白天外景）上字也要看得清
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.4f to Color.Black.copy(alpha = 0.6f), 1f to Color.Black.copy(alpha = 0.9f)))
                .padding(start = 11.dp, end = 11.dp, top = 36.dp, bottom = 12.dp),
        ) {
            T(t.name, 12.5.sp, weight = FontWeight.SemiBold)
            val tg = resumeTarget(t, p)
            val sub = when {
                newEps > 0 -> "看完第 ${p.ep} 集 · 更新到第 ${t.airedEps} 集"
                t.isEpisodic && p.finishedEp && tg != null && !tg.resume -> "看完${p.epText(t.name)} · 下集 ${tg.text(t)}"
                t.isEpisodic && p.finishedEp -> "看完${p.epText(t.name)}"
                t.isEpisodic -> "${p.epText(t.name)} · 剩 ${p.remainingMin} 分钟"
                p.finishedEp -> "看完了"
                else -> "电影 · 剩 ${p.remainingMin} 分钟"
            }
            T(sub, 9.5.sp, Palette.T2)
            // 第二行：还剩几集 / 下一集是哪集，看完一集回来一眼就知道进度
            val more = if (newEps > 0) null else restText(t, p)
            if (more != null) T(more, 8.5.sp, Palette.T3, modifier = Modifier.padding(top = 1.dp))
        }
        if (newEps > 0) {
            StatusBadge(
                "更新 $newEps 集",
                BadgeTone.ACCENT,
                modifier = Modifier.padding(7.dp),
                fontSize = 8.5.sp,
                horizontalPadding = 6.dp,
                verticalPadding = 2.dp,
            )
        }
        ProgressLine(p.fraction, Modifier.align(Alignment.BottomStart))
    }
}

/**
 * 首页点击卡片弹出的三选项动作浮层（继续播 / 下一集或移出继续观看 / 详情）：
 * - 独立 Dialog 隔离底层焦点，防止方向键逃逸；
 * - 默认焦点落在「继续播」，连按两下 OK 即可直达续播；
 * - 已无下一集的有记录条目（最后一集 / 单集 / 连载最新 / 已看完电影），第二项直接转为可聚焦的「移出继续观看」并带弹窗内二次确认；
 * - 无记录卡片或未看完电影保持「下一集（不可用）」置灰跳过；
 * - 确认态按返回先退回三选项并聚焦「移出继续观看」，主态按返回关闭并由调用方精准还原焦点到原卡片。
 */
@Composable
private fun HomeActionDialog(
    t: Title,
    p: Progress?,
    onDismiss: () -> Unit,
    onPlay: (HomePlayOption) -> Unit,
    onRemoveRecord: () -> Unit,
    onDetail: () -> Unit,
) {
    val eps = remember(t.id, p?.line) { Lines.ref(Lines.get(t.id), p?.line, t.name)?.episodes }
    val actions = remember(t, p, eps) { Resume.homeActions(t, p, eps, ::fmtTime) }
    val firstReq = remember { FocusRequester() }
    val secondReq = remember { FocusRequester() }
    val confirmReq = remember { FocusRequester() }
    var confirmingRemove by remember { mutableStateOf(false) }
    var returnToRemove by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = {
            if (confirmingRemove) {
                returnToRemove = true
                confirmingRemove = false
            } else {
                onDismiss()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        TvScale {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.66f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .width(372.dp)
                        .shadow(28.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black.copy(alpha = 0.6f), spotColor = Color.Black.copy(alpha = 0.72f))
                        .glassSurface(18.dp, GlassTone.PANEL)
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                ) {
                    if (confirmingRemove) {
                        T(t.name, 11.sp, Palette.T3, FontWeight.Medium, lines = 1, modifier = Modifier.padding(horizontal = 6.dp))
                        T("移出继续观看？", 18.sp, Palette.T1, FontWeight.Bold, serif = true, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 4.dp))
                        T(
                            actions.nextOption.confirmMessage ?: "已到最后一集，确认移出首页「继续观看」？",
                            11.sp, Palette.T2, lines = 2, lineHeight = 17.sp,
                            modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 7.dp, bottom = 14.dp),
                        )
                        Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(1.dp).background(Color.White.copy(alpha = 0.07f)))
                        Spacer(Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            HomeActionRow(
                                icon = { tint -> Icon(Icons.Filled.Close, null, Modifier.size(15.dp), tint = tint) },
                                label = "移除记录",
                                subtitle = "移出首页列表，可随时在详情页重看",
                                enabled = true,
                                destructive = true,
                                modifier = Modifier.focusRequester(confirmReq),
                                onClick = onRemoveRecord,
                            )
                            HomeActionRow(
                                icon = { tint -> Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp), tint = tint) },
                                label = "保留",
                                subtitle = "留在「继续观看」，返回上一级",
                                enabled = true,
                                onClick = {
                                    returnToRemove = true
                                    confirmingRemove = false
                                },
                            )
                        }
                        Row(
                            Modifier.padding(top = 14.dp, start = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Hint("↑↓", "选择", 9.sp)
                            Hint("OK", "确认", 9.sp)
                            Hint("返回", "上一步", 9.sp)
                        }
                    } else {
                        T(t.name, 18.sp, Palette.T1, FontWeight.Bold, serif = true, lines = 1, modifier = Modifier.padding(horizontal = 6.dp))
                        val meta = buildString {
                            if (p != null) {
                                append(if (t.isEpisodic) p.epText(t.name) else "电影")
                                if (p.finishedEp) append(" · 已看到片尾")
                                else if (p.durationSec > 0) append(" · 剩余 ${p.remainingMin} 分钟")
                            } else {
                                append(t.summary.ifBlank { t.kind.label })
                            }
                        }
                        T(meta, 10.sp, Palette.T3, modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 3.dp, bottom = 12.dp))
                        Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(1.dp).background(Color.White.copy(alpha = 0.07f)))
                        Spacer(Modifier.height(10.dp))

                        val isRemoveGuide = actions.nextOption.kind == HomeSecondKind.REMOVE_RECORD
                        val showSecond = actions.nextOption.kind != HomeSecondKind.DISABLED
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            HomeActionRow(
                                icon = { tint -> Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp), tint = tint) },
                                label = actions.continueOption.label,
                                subtitle = actions.continueOption.subtitle,
                                enabled = actions.continueOption.enabled,
                                modifier = Modifier.focusRequester(firstReq),
                                onClick = { onPlay(actions.continueOption) },
                            )
                            if (showSecond) {
                                HomeActionRow(
                                    icon = { tint ->
                                        if (isRemoveGuide) Icon(Icons.Filled.Close, null, Modifier.size(15.dp), tint = tint)
                                        else SkipNextGlyph(tint, Modifier.size(15.dp))
                                    },
                                    label = actions.nextOption.label,
                                    subtitle = actions.nextOption.subtitle,
                                    enabled = actions.nextOption.enabled,
                                    destructive = isRemoveGuide,
                                    modifier = Modifier.focusRequester(secondReq),
                                    onClick = {
                                        when (actions.nextOption.kind) {
                                            HomeSecondKind.NEXT_EPISODE -> onPlay(actions.nextOption)
                                            HomeSecondKind.REMOVE_RECORD -> confirmingRemove = true
                                            HomeSecondKind.DISABLED -> {}
                                        }
                                    },
                                )
                            }
                            HomeActionRow(
                                icon = { tint -> Icon(Icons.Filled.Info, null, Modifier.size(15.dp), tint = tint) },
                                label = "详情",
                                subtitle = actions.detailSubtitle,
                                enabled = true,
                                onClick = onDetail,
                            )
                        }

                        Row(
                            Modifier.padding(top = 14.dp, start = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Hint("↑↓", "切换", 9.sp)
                            Hint("OK", "确认", 9.sp)
                            Hint("返回", "关闭", 9.sp)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(confirmingRemove) {
        withFrameNanos { }
        delay(40)
        val req = when {
            confirmingRemove -> confirmReq
            returnToRemove -> { returnToRemove = false; secondReq }
            actions.defaultFocusNext -> secondReq
            else -> firstReq
        }
        runCatching { req.requestFocus() }
    }
}

@Composable
private fun SkipNextGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val tri = Path().apply {
            moveTo(w * 0.14f, h * 0.18f)
            lineTo(w * 0.68f, h * 0.50f)
            lineTo(w * 0.14f, h * 0.82f)
            close()
        }
        drawPath(tri, color = color)
        val barW = w * 0.14f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.74f, h * 0.18f),
            size = androidx.compose.ui.geometry.Size(barW, h * 0.64f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(barW / 2f, barW / 2f),
        )
    }
}

/**
 * tvOS / Apple TV Action Sheet 列表行：
 * - 未聚焦态彻底去框去底，为干净的无边框列表行（破坏性操作仅用克制柔红文字与图标点缀，绝不画刺眼红框）；
 * - 只有当前聚焦行浮起利落的 12dp 圆角丝光白卡片，避免「框中框」沉重感。
 */
@Composable
private fun HomeActionRow(
    icon: @Composable (Color) -> Unit,
    label: String,
    subtitle: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    disabledTag: String? = null,
    onClick: () -> Unit,
) {
    if (!enabled) {
        Row(
            modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                icon(Palette.T3.copy(alpha = 0.50f))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                T(label, 13.sp, Palette.T3.copy(alpha = 0.65f), FontWeight.Medium)
                T(subtitle, 9.5.sp, Palette.T3.copy(alpha = 0.55f))
            }
            disabledTag?.let {
                StatusBadge(it, BadgeTone.NEUTRAL, fontSize = 8.sp, horizontalPadding = 5.5.dp, verticalPadding = 1.5.dp)
            }
        }
        return
    }
    Focusable(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        corner = 12.dp,
        scale = 1.025f,
        ring = false,
    ) { f ->
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (f) Modifier.focusBubbleSurface(12.dp) else Modifier)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                icon(
                    when {
                        f && destructive -> Color(0xFFB91C1C)
                        f -> Palette.Bg
                        destructive -> Palette.DangerSoft
                        else -> Palette.T1.copy(alpha = 0.85f)
                    },
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                T(
                    label, 13.sp,
                    when {
                        f && destructive -> Color(0xFFB91C1C)
                        f -> Palette.Bg
                        destructive -> Palette.DangerSoft
                        else -> Palette.T1
                    },
                    if (f) FontWeight.SemiBold else FontWeight.Medium,
                )
                T(subtitle, 9.5.sp, if (f) Palette.Bg.copy(alpha = 0.65f) else Palette.T2)
            }
            T("›", 15.sp, if (f) Palette.Bg.copy(alpha = 0.7f) else Palette.T3.copy(alpha = 0.7f))
        }
    }
}
