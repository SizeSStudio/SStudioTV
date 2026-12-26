package dev.personal.tv.ui.screens

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed as lazyRowItemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import kotlinx.coroutines.delay
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.personal.tv.data.Catalog
import dev.personal.tv.data.Kind
import dev.personal.tv.data.Store
import dev.personal.tv.data.Title
import dev.personal.tv.ui.LocalNav
import dev.personal.tv.ui.components.Chip
import dev.personal.tv.ui.components.DisplayTitle
import dev.personal.tv.ui.components.DoubanTag
import dev.personal.tv.ui.components.EdgeScroll
import dev.personal.tv.ui.components.FocusMemory
import dev.personal.tv.ui.components.Focusable
import dev.personal.tv.ui.components.GlassTone
import dev.personal.tv.ui.components.Hint
import dev.personal.tv.ui.components.PillButton
import dev.personal.tv.ui.components.PosterCell
import dev.personal.tv.ui.components.Stars
import dev.personal.tv.ui.components.T
import dev.personal.tv.ui.components.TopAlignScroll
import dev.personal.tv.ui.components.focusBubbleSurface
import dev.personal.tv.ui.components.glassSurface
import dev.personal.tv.ui.components.remembered
import dev.personal.tv.ui.theme.Dimens
import dev.personal.tv.ui.theme.Palette
import dev.personal.tv.ui.theme.TvScale

internal val KINDS = listOf(Kind.MOVIE, Kind.SERIES, Kind.VARIETY, Kind.ANIME, Kind.DOC)
/** 榜单对应豆瓣选片接口的排序：近期热度 / 高分优先 / 首播时间 / 综合 */
internal val LISTS = listOf("近期热门" to "U", "高分" to "S", "新上线" to "R", "综合" to "T")
// 都是豆瓣选片接口认的标签；改成下拉列表后不怕选项多
internal val GENRES = listOf(
    "全部类型", "剧情", "喜剧", "爱情", "悬疑", "犯罪", "动作", "科幻", "奇幻", "惊悚",
    "恐怖", "家庭", "古装", "武侠", "历史", "战争", "冒险", "传记", "动画",
)
internal val REGIONS = listOf(
    "全部地区", "华语", "欧美", "中国大陆", "中国香港", "中国台湾", "美国", "英国",
    "日本", "韩国", "泰国", "法国", "德国", "西班牙", "印度",
)
internal fun buildYears(currentYear: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)): List<String> {
    val top = maxOf(currentYear, 2026)
    return listOf("全部年代") + (top downTo 2023).map { it.toString() } + listOf("2020年代", "2010年代", "2000年代", "90年代", "80年代", "70年代")
}

internal val YEARS = buildYears()
internal val SCORES = listOf("不限分数" to 0f, "7.5 分以上" to 7.5f, "8 分以上" to 8f, "9 分以上" to 9f)

/** 类别 → 豆瓣大类和固定标签 */
internal fun kindQuery(k: Kind): Pair<String, String?> = when (k) {
    Kind.MOVIE -> "movie" to "电影"
    Kind.SERIES -> "tv" to "电视剧"
    Kind.VARIETY -> "tv" to "综艺"
    Kind.ANIME -> "tv" to "动画"
    Kind.DOC -> "tv" to "纪录片"
}

/**
 * 豆瓣找片：单排极简栏（一级分类 + 统一「筛选」汇总入口 + 轻量重置），点击「筛选」展开一屏全维度汇总面板；
 * 数据来自豆瓣选片接口，翻到底自动加载下一页。
 * [embedded]：嵌在「找片」左栏站点列表的右边（第一项「豆瓣找片」），不留外边距、不要右侧信息栏
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun FindScreen(mem: FocusMemory, embedded: Boolean = false) {
    var kind by rememberSaveable { mutableIntStateOf(1) }
    var list by rememberSaveable { mutableIntStateOf(0) }
    var genre by rememberSaveable { mutableIntStateOf(0) }
    var region by rememberSaveable { mutableIntStateOf(0) }
    var year by rememberSaveable { mutableIntStateOf(0) }
    var score by rememberSaveable { mutableIntStateOf(0) }
    var filterOpen by remember { mutableStateOf(false) }
    var wasFilterOpen by remember { mutableStateOf(false) }

    val filter = FindFilter(kind, list, genre, region, year, score)
    val filterKey = filter.key
    // 结果按筛选条件存在单例里：切走再回来不用重新拉
    val page = remember(filterKey) { FindPages.get(filterKey) }
    val scope = rememberCoroutineScope()
    fun more() = filter.more(page, scope)
    fun refresh() = filter.refresh(page, scope)
    LaunchedEffect(filterKey) {
        when {
            page.ids.isEmpty() -> more()
            page.isStale(LISTS[list].second) -> refresh()
        }
    }
    val titles = page.ids.mapNotNull { Catalog.get(it) }.filter { it.id !in Store.hidden }

    val grid = rememberLazyGridState()
    var lastKey by rememberSaveable { mutableStateOf(filterKey) }
    LaunchedEffect(filterKey) { if (filterKey != lastKey) { lastKey = filterKey; grid.scrollToItem(0) } }

    val kindReqs = remember { List(KINDS.size) { FocusRequester() } }
    val filterBtnReq = remember { FocusRequester() }
    var lastHeaderOnFilter by remember { mutableStateOf(false) }
    LaunchedEffect(filterOpen) {
        if (!filterOpen && wasFilterOpen) {
            withFrameNanos { }
            delay(30)
            runCatching { filterBtnReq.requestFocus() }
        }
        wasFilterOpen = filterOpen
    }

    val countText = when {
        page.error != null && titles.isEmpty() -> "加载失败"
        page.loading && titles.isEmpty() -> "加载中…"
        else -> "${titles.size}${if (page.end) "" else "+"} 部"
    }
    val statusText = when {
        page.error != null && titles.isEmpty() -> page.error!!
        page.loading && titles.isEmpty() -> "正在获取片单…"
        else -> "当前 $countText"
    }

    fun resetFilters() {
        list = 0; genre = 0; region = 0; year = 0; score = 0
    }

    Box(Modifier.fillMaxSize()) {
        Row(
            (if (embedded) Modifier.padding(start = 4.dp) else Modifier.padding(start = Dimens.SafeH, end = Dimens.SafeH, top = 68.dp))
                .fillMaxWidth()
                .heightIn(min = 34.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // 左侧：一级分类（Netflix / Apple TV 无框纯文本 + 底部短指示条）
            Row(
                Modifier
                    .focusProperties { enter = { kindReqs[kind.coerceIn(kindReqs.indices)] } }
                    .focusGroup(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                KINDS.forEachIndexed { i, k ->
                    Chip(
                        k.label, kind == i, { kind = i },
                        Modifier.focusRequester(kindReqs[i]).remembered(mem, "kind:$i"),
                        size = 12.sp, height = 30.dp, corner = 8.dp, underline = true,
                        onFocus = { lastHeaderOnFilter = false },
                    )
                }
            }
            VLine()
            // 右侧：统一「筛选」汇总按钮（直接回显当前激活条件摘要）+ 存在非默认条件时的轻量一键「重置」
            Focusable(
                onClick = { filterOpen = true },
                modifier = Modifier.focusRequester(filterBtnReq).remembered(mem, "filter"),
                corner = 8.dp, scale = 1.04f, ring = false,
                onFocus = { lastHeaderOnFilter = true },
            ) { focused ->
                val f = focused && !filterOpen
                val active = filter.hasActiveFilters
                val fg = when {
                    f -> Palette.Bg
                    active -> Palette.T1
                    else -> Palette.T1.copy(alpha = 0.86f)
                }
                val bg = when {
                    f -> Modifier.focusBubbleSurface(8.dp)
                    active || filterOpen -> Modifier.background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                    else -> Modifier.background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                }
                Row(
                    Modifier.heightIn(min = 28.dp).then(bg).padding(horizontal = 11.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (active) {
                        Box(
                            Modifier.size(5.dp).background(if (f) Palette.Bg else Palette.AccentSoft, CircleShape),
                        )
                    }
                    T(
                        filter.buttonLabel(), 10.5.sp, fg,
                        if (f || active) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier.widthIn(max = 280.dp),
                    )
                    Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(14.dp), tint = fg.copy(alpha = 0.78f))
                }
            }
            if (filter.hasActiveFilters) {
                Focusable(
                    onClick = {
                        resetFilters()
                        runCatching { filterBtnReq.requestFocus() }
                    },
                    modifier = Modifier.remembered(mem, "reset"),
                    corner = 8.dp, scale = 1.04f, ring = false,
                    onFocus = { lastHeaderOnFilter = true },
                ) { f ->
                    Row(
                        Modifier.heightIn(min = 28.dp)
                            .then(if (f) Modifier.focusBubbleSurface(8.dp) else Modifier.background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(8.dp)))
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Filled.Close, null, Modifier.size(12.dp), tint = if (f) Palette.Bg else Palette.T2)
                        T("重置", 10.sp, if (f) Palette.Bg else Palette.T2, if (f) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
            Focusable(
                onClick = { refresh() },
                modifier = Modifier.remembered(mem, "refresh"),
                corner = 8.dp, scale = 1.04f, ring = false,
                onFocus = { lastHeaderOnFilter = true },
            ) { f ->
                Row(
                    Modifier.heightIn(min = 28.dp)
                        .then(if (f) Modifier.focusBubbleSurface(8.dp) else Modifier.background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(8.dp)))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Refresh, null, Modifier.size(12.dp), tint = if (f) Palette.Bg else Palette.T2)
                    T(if (page.loading) "刷新中" else "刷新", 10.sp, if (f) Palette.Bg else Palette.T2, if (f) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
            Spacer(Modifier.weight(1f))
            T(if (embedded) "豆瓣选片 · $countText" else countText, 10.sp, Palette.T3)
        }
        PosterGridWithInfo(
            titles, mem, grid, top = if (embedded) 42.dp else 112.dp, embedded = embedded,
            emptyText = if (page.loading) "" else page.error ?: "没有符合条件的片子，按「筛选」或「重置」放宽条件试试",
            onMore = ::more,
            onRetry = if (page.error != null && titles.isEmpty()) ::refresh else null,
            upFromFirstRowReq = if (lastHeaderOnFilter) filterBtnReq else kindReqs[kind.coerceIn(kindReqs.indices)],
        )
        if (filterOpen) {
            FindFilterDialog(
                kindLabel = KINDS[kind].label,
                filter = filter,
                countText = if (page.error != null && titles.isEmpty()) "" else countText,
                statusText = statusText,
                onList = { list = it },
                onGenre = { genre = it },
                onRegion = { region = it },
                onYear = { year = it },
                onScore = { score = it },
                onReset = ::resetFilters,
                onClose = { filterOpen = false },
            )
        }
    }
}

/** 一组豆瓣找片的筛选条件（都是上面几张表里的下标）。电视和手机的找片共用，结果也共用一份缓存 */
internal data class FindFilter(val kind: Int, val list: Int, val genre: Int, val region: Int, val year: Int, val score: Int) {
    val key get() = listOf(kind, list, genre, region, year, score).joinToString()

    /** 是否存在任意非默认筛选或排序条件 */
    val hasActiveFilters: Boolean get() = list != 0 || genre != 0 || region != 0 || year != 0 || score != 0

    /** 当前激活的条件摘要（用于顶栏筛选按钮与面板副标题回显） */
    fun activeSummary(): List<String> = buildList {
        if (list != 0) add(LISTS[list.coerceIn(LISTS.indices)].first)
        if (genre != 0) add(GENRES[genre.coerceIn(GENRES.indices)])
        if (region != 0) add(REGIONS[region.coerceIn(REGIONS.indices)])
        if (year != 0) add(YEARS[year.coerceIn(YEARS.indices)])
        if (score != 0) {
            val raw = SCORES[score.coerceIn(SCORES.indices)].first
            add(raw.replace(" 分以上", "分+"))
        }
    }

    /** 单排「筛选」汇总按钮文字：默认回显「筛选 · 近期热门」，有激活条件时展示精简组合摘要 */
    fun buttonLabel(): String {
        val parts = activeSummary()
        return if (parts.isEmpty()) "筛选 · ${LISTS[0].first}" else "筛选 · ${parts.joinToString(" · ")}"
    }

    /** 强制刷新当前筛选页：绕过豆瓣缓存并拉取最新第一页，失败时保留已有结果不刷空 */
    fun refresh(page: FindPage, scope: CoroutineScope) {
        if (page.loading) return
        val (type, kindTag) = kindQuery(KINDS[kind])
        val tags = listOfNotNull(kindTag, GENRES[genre].takeIf { genre > 0 }, REGIONS[region].takeIf { region > 0 }, YEARS[year].takeIf { year > 0 })
        page.loading = true
        page.error = null
        scope.launch {
            try {
                val got = Catalog.browse(type, tags, LISTS[list].second, 0, 60, SCORES[score].second, force = true)
                val fresh = got.map { it.id }.distinct()
                if (fresh.isNotEmpty() || page.ids.isEmpty()) {
                    page.ids.clear()
                    page.ids.addAll(fresh)
                    page.end = got.size < 60 || fresh.isEmpty()
                }
                page.loadedAt = System.currentTimeMillis()
                page.error = null
            } catch (e: Throwable) {
                page.error = "豆瓣连不上：${e.message}"
            } finally { page.loading = false }
        }
    }

    /** 拉下一页到 [page]（60 部一页） */
    fun more(page: FindPage, scope: CoroutineScope) {
        if (page.loading || page.end) return
        val (type, kindTag) = kindQuery(KINDS[kind])
        val tags = listOfNotNull(kindTag, GENRES[genre].takeIf { genre > 0 }, REGIONS[region].takeIf { region > 0 }, YEARS[year].takeIf { year > 0 })
        page.loading = true
        scope.launch {
            try {
                val got = Catalog.browse(type, tags, LISTS[list].second, page.ids.size, 60, SCORES[score].second)
                val fresh = got.map { it.id }.filter { it !in page.ids }
                page.ids.addAll(fresh)
                if (page.ids.isNotEmpty() && page.loadedAt == 0L) page.loadedAt = System.currentTimeMillis()
                if (got.size < 60 || fresh.isEmpty()) page.end = true
                page.error = null
            } catch (e: Throwable) {
                page.error = "豆瓣连不上：${e.message}"
            } finally { page.loading = false }
        }
    }
}

/** 找片每组筛选条件的结果 */
internal class FindPage {
    val ids = mutableStateListOf<String>()
    var loading by mutableStateOf(false)
    var end by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var loadedAt by mutableLongStateOf(0L)

    /** 近期热门 / 新上线超过 30 分钟视为过期；高分 / 综合超过 2 小时视为过期 */
    fun isStale(sort: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (loadedAt <= 0L) return false
        val ttl = if (sort == "U" || sort == "R") 30 * 60_000L else 2 * 3600_000L
        return nowMs - loadedAt > ttl
    }
}

internal object FindPages {
    private val pages = LinkedHashMap<String, FindPage>()
    fun get(key: String): FindPage = pages.getOrPut(key) {
        if (pages.size > 20) pages.remove(pages.keys.first())
        FindPage()
    }
}

/**
 * 统一汇总筛选面板（居中影院浮层）：一屏集中展示排序、类型、地区、年代、分数 5 个维度。
 * - 每个维度独立单行 `LazyRow` + `focusGroup { enter = selected }`：↑ ↓ 一键切维度、← → 选条件，点击实时生效；
 * - 底部提供「查看结果」与「恢复默认」，按返回直接关闭并精准回焦至顶栏「筛选」按钮。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FindFilterDialog(
    kindLabel: String,
    filter: FindFilter,
    countText: String,
    statusText: String,
    onList: (Int) -> Unit,
    onGenre: (Int) -> Unit,
    onRegion: (Int) -> Unit,
    onYear: (Int) -> Unit,
    onScore: (Int) -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    val firstRowEntry = remember { FocusRequester() }
    val doneReq = remember { FocusRequester() }
    val scroll = rememberScrollState()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        TvScale {
            LaunchedEffect(Unit) {
                withFrameNanos { }
                delay(30)
                runCatching { firstRowEntry.requestFocus() }
            }
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = Dimens.SafeH, vertical = 22.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .width(790.dp)
                        .heightIn(max = 620.dp)
                        .shadow(28.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black.copy(alpha = 0.6f), spotColor = Color.Black.copy(alpha = 0.75f))
                        .glassSurface(18.dp, GlassTone.PANEL)
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            T("筛选 · $kindLabel", 17.sp, weight = FontWeight.Bold)
                            val sub = filter.activeSummary().takeIf { it.isNotEmpty() }?.joinToString(" · ") ?: "默认（${LISTS[0].first}）"
                            T("$sub  ·  $statusText", 10.sp, Palette.T2, modifier = Modifier.padding(top = 2.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Hint("↑↓", "切维度", 9.5.sp)
                            Hint("←→", "选条件", 9.5.sp)
                            Hint("OK", "即时生效", 9.5.sp)
                            Hint("返回", "完成", 9.5.sp)
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(scroll),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilterDimensionRow("排序", LISTS.map { it.first }, filter.list, onList, entryReq = firstRowEntry)
                        FilterDimensionRow("类型", GENRES, filter.genre, onGenre)
                        FilterDimensionRow("地区", REGIONS, filter.region, onRegion)
                        FilterDimensionRow("年代", YEARS, filter.year, onYear)
                        FilterDimensionRow("分数", SCORES.map { it.first }, filter.score, onScore)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.08f)))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PillButton(
                            onClick = onClose,
                            modifier = Modifier.focusRequester(doneReq),
                            height = 34.dp,
                            primary = true,
                        ) { fg ->
                            T(if (countText.isNotEmpty()) "查看结果 · $countText" else "查看结果", 12.sp, fg, FontWeight.SemiBold)
                        }
                        if (filter.hasActiveFilters) {
                            PillButton(
                                onClick = {
                                    onReset()
                                    runCatching { firstRowEntry.requestFocus() }
                                },
                                height = 34.dp,
                            ) { fg ->
                                Icon(Icons.Filled.Refresh, null, Modifier.size(13.dp), tint = fg)
                                T("恢复默认", 12.sp, fg, FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 汇总筛选面板中的单个维度行：左侧固定维度标题 + 右侧单行可横向滚动选项（focusGroup 自动落当前已选项） */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun FilterDimensionRow(
    label: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    entryReq: FocusRequester? = null,
) {
    val selIndex = selected.coerceIn(options.indices)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (selIndex - 2).coerceAtLeast(0))
    val selReq = remember { entryReq ?: FocusRequester() }
    var selAttached by remember(selIndex) { mutableStateOf(false) }
    LaunchedEffect(selIndex) {
        val visible = state.layoutInfo.visibleItemsInfo.any { it.index == selIndex }
        if (!visible) runCatching { state.scrollToItem((selIndex - 2).coerceAtLeast(0)) }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        T(label, 11.sp, Palette.T3, FontWeight.SemiBold, lines = 1, modifier = Modifier.widthIn(min = 42.dp, max = 76.dp))
        EdgeScroll(24.dp) {
            LazyRow(
                state = state,
                modifier = Modifier
                    .weight(1f)
                    .focusProperties { enter = { if (selAttached) selReq else FocusRequester.Default } }
                    .focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(end = 16.dp),
            ) {
                lazyRowItemsIndexed(options, key = { i, s -> "$i:$s" }) { i, text ->
                    val isSel = i == selIndex
                    if (isSel) {
                        DisposableEffect(selIndex) {
                            selAttached = true
                            onDispose { selAttached = false }
                        }
                    }
                    Chip(
                        text = text,
                        selected = isSel,
                        onClick = { onSelect(i) },
                        modifier = if (isSel) Modifier.focusRequester(selReq) else Modifier,
                        size = 11.sp,
                        height = 28.dp,
                        corner = 8.dp,
                        emphasized = true,
                        idleBg = Color.White.copy(alpha = 0.04f),
                    )
                }
            }
        }
    }
}

@Composable
private fun VLine() = Box(Modifier.padding(horizontal = 6.dp).size(1.dp, 16.dp).background(Color.White.copy(alpha = 0.15f)))

/** 想看：只存在本机 */
@Composable
fun WishScreen(mem: FocusMemory) {
    val titles = Store.wish.mapNotNull { Catalog.get(it) }
    val grid = rememberLazyGridState()
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.padding(start = Dimens.SafeH, top = 74.dp),
            verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            T("想看", 18.sp, weight = FontWeight.Bold)
            T("${titles.size} 部 · 只存在这台电视上 · 按菜单键移出", 10.sp, Palette.T3)
        }
        PosterGridWithInfo(
            titles, mem, grid, top = 112.dp,
            emptyText = "还没有想看的。在任何海报上按菜单键，选「加入想看」",
            removeOnWishToggle = true,
        )
    }
}

/** 6 列海报网格 + 右侧焦点信息栏，找片和想看共用 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PosterGridWithInfo(
    titles: List<Title>,
    mem: FocusMemory,
    grid: LazyGridState,
    top: androidx.compose.ui.unit.Dp,
    emptyText: String,
    onMore: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    embedded: Boolean = false,
    removeOnWishToggle: Boolean = false,
    upFromFirstRowReq: FocusRequester? = null,
) {
    val nav = LocalNav.current
    if (onMore != null) {
        val size by rememberUpdatedState(titles.size)
        val more by rememberUpdatedState(onMore)
        // 焦点走到倒数两行就加载下一页
        LaunchedEffect(grid) {
            snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.collect { last ->
                if (size > 0 && last >= size - 12) more()
            }
        }
    }
    var focusedId by rememberSaveable { mutableStateOf<String?>(null) }
    val info = titles.firstOrNull { it.id == focusedId } ?: titles.firstOrNull()
    val itemReqs = remember { HashMap<String, FocusRequester>() }
    fun reqFor(id: String) = itemReqs.getOrPut(id) { FocusRequester() }
    var restoreId by remember { mutableStateOf<String?>(null) }
    var restoreTick by remember { mutableIntStateOf(0) }
    var focusedIndex by remember { mutableIntStateOf(-1) }
    val entryId = titles.firstOrNull { it.id == focusedId }?.id ?: titles.firstOrNull()?.id
    var entryAttached by remember(entryId) { mutableStateOf(false) }
    LaunchedEffect(restoreTick) {
        val targetId = restoreId ?: return@LaunchedEffect
        if (restoreTick == 0) return@LaunchedEffect
        mem.lastKey = "p:$targetId"
        withFrameNanos { }
        delay(40)
        if (runCatching { itemReqs[targetId]?.requestFocus() }.isFailure) {
            delay(60)
            runCatching { itemReqs[targetId]?.requestFocus() }
        }
    }
    fun shiftFocusOnRemove(t: Title) {
        val idx = titles.indexOfFirst { it.id == t.id }
        val neighbor = when {
            idx >= 0 && idx + 1 < titles.size -> titles[idx + 1]
            idx > 0 -> titles[idx - 1]
            else -> null
        }
        focusedId = neighbor?.id
        if (neighbor != null) {
            restoreId = neighbor.id
            restoreTick++
        }
    }

    Box(Modifier.fillMaxSize().padding(top = top)) {
        if (titles.isEmpty()) {
            Column(
                Modifier.padding(start = if (embedded) 6.dp else Dimens.SafeH, top = 40.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                T(emptyText, 12.sp, Palette.T3)
                if (onRetry != null) {
                    PillButton(onClick = onRetry, height = 32.dp, primary = true) { fg ->
                        Icon(Icons.Filled.Refresh, null, Modifier.size(13.dp), tint = fg)
                        T("重新加载", 11.sp, fg, FontWeight.SemiBold)
                    }
                }
            }
        } else {
            val cols = dev.personal.tv.data.Prefs.cols(6)
            TopAlignScroll(8.dp) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(cols),
                    state = grid,
                    modifier = (if (embedded) Modifier.fillMaxWidth() else Modifier.padding(start = Dimens.SafeH - 8.dp).width(640.dp))
                        .fillMaxHeight()
                        .focusProperties {
                            enter = {
                                val target = entryId?.let { itemReqs[it] }
                                if (entryAttached && target != null) target else FocusRequester.Default
                            }
                        }
                        .focusGroup()
                        .onPreviewKeyEvent { e ->
                            if (upFromFirstRowReq != null && e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp && focusedIndex in 0 until cols) {
                                runCatching { upFromFirstRowReq.requestFocus() }.isSuccess
                            } else false
                        },
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = Dimens.SafeV),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    itemsIndexed(titles, key = { _, t -> t.id }) { i, t ->
                        if (t.id == entryId) {
                            DisposableEffect(entryId) {
                                entryAttached = true
                                onDispose { entryAttached = false }
                            }
                        }
                        val shortRegion = when (t.region) {
                            "中国大陆" -> "大陆"
                            "中国香港" -> "香港"
                            "中国台湾" -> "台湾"
                            else -> t.region
                        }
                        PosterCell(
                            t,
                            sub = listOfNotNull(t.year.takeIf { it > 0 }?.toString(), shortRegion.takeIf { it.isNotEmpty() }).joinToString(" · "),
                            focusModifier = Modifier.focusRequester(reqFor(t.id)).remembered(mem, "p:${t.id}", isDefault = !embedded && t == titles.first()),
                            onClick = { nav.openDetail(t.id) },
                            onMenu = {
                                nav.posterMenu(
                                    t,
                                    onWishRemoved = if (removeOnWishToggle) ({ shiftFocusOnRemove(t) }) else null,
                                    onHidden = { shiftFocusOnRemove(t) },
                                )
                            },
                            onFocus = { focusedId = t.id; focusedIndex = i },
                        )
                    }
                }
            }
        }
        if (info != null && !embedded) InfoPanel(info, Modifier.padding(start = 692.dp, end = Dimens.SafeH, top = 8.dp, bottom = Dimens.SafeV))
    }
}

@Composable
private fun InfoPanel(t: Title, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().glassSurface(12.dp, GlassTone.PANEL).padding(horizontal = 16.dp, vertical = 17.dp),
    ) {
        DisplayTitle(t.name, if (t.name.length > 4) 19.sp else 23.sp)
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DoubanTag()
            if (t.score != null) {
                T(t.scoreText!!, 17.sp, Palette.Star, FontWeight.Bold)
                Stars(t.score, 10.sp)
            } else T("暂无评分", 11.sp, Palette.T3)
        }
        T(t.summary, 10.sp, Palette.T2, modifier = Modifier.padding(top = 7.dp))
        T(
            t.genres.joinToString(" / ") + if (t.director.isNotEmpty()) " · 导演 ${t.director}" else "",
            10.sp, Palette.T2, modifier = Modifier.padding(top = 2.dp),
        )
        val about = t.oneLiner.ifEmpty { if (t.cast.isNotEmpty()) "主演 " + t.cast.joinToString(" / ") else "" }
        T(about, 10.5.sp, Palette.T1.copy(alpha = 0.85f), lines = 4, lineHeight = 17.sp, modifier = Modifier.padding(top = 9.dp))
        Box(Modifier.padding(top = 11.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.1f)))
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(6.dp).background(when { t.lines > 0 -> Palette.Douban; t.lines == 0 -> Palette.Bad; else -> Palette.T3 }, CircleShape))
            val wish = if (t.id in Store.wish) " · 已在想看" else ""
            T(
                when {
                    t.lines > 0 -> "${t.lines} 条线路$wish"
                    t.lines == 0 -> "暂无线路$wish"
                    else -> "打开详情后找线路$wish"
                },
                10.sp, Palette.T2,
            )
        }
        Spacer(Modifier.weight(1f))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Hint("OK", "打开详情", 9.5.sp)
            Hint("菜单", "找类似 · ${if (t.id in Store.wish) "移出想看" else "加想看"}", 9.5.sp)
        }
    }
}
