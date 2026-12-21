package dev.personal.tv.ui.screens

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import dev.personal.tv.ui.LocalNav
import dev.personal.tv.ui.Tab
import dev.personal.tv.ui.components.Clock
import dev.personal.tv.ui.components.FocusMemory
import dev.personal.tv.ui.components.Focusable
import dev.personal.tv.ui.components.T
import dev.personal.tv.ui.components.focusBubbleSurface
import dev.personal.tv.ui.components.remembered
import dev.personal.tv.ui.theme.Dimens
import dev.personal.tv.ui.theme.Palette
import kotlinx.coroutines.delay

/** 首页 / 找片 / 想看 / 直播 几个标签共用的外壳：极简隐形顶栏 + 内容 */
@Composable
fun MainScreen() {
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val tabReqs = remember { Tab.entries.associateWith { FocusRequester() } }
    var topBarFocused by remember { mutableStateOf(false) }
    var lastExitBackAt by remember { mutableLongStateOf(0L) }
    // 1. 内容区深处（首页热门/继续观看、找片网格/站点、想看、直播）：按 1 下 Back 直接回到顶栏当前 Tab，免爬楼
    BackHandler(enabled = !topBarFocused && nav.menu == null) {
        runCatching { tabReqs.getValue(nav.tab).requestFocus() }
    }
    // 2. 焦点已在顶栏且在非首页 Tab：再按 Back 切回「首页」
    BackHandler(enabled = topBarFocused && nav.tab != Tab.HOME && nav.menu == null) {
        nav.selectTab(Tab.HOME)
        runCatching { tabReqs.getValue(Tab.HOME).requestFocus() }
    }
    // 3. 焦点已在顶栏「首页」：2 秒内双击 Back 才退出 App（防误退）
    BackHandler(enabled = topBarFocused && nav.tab == Tab.HOME && nav.menu == null) {
        val now = System.currentTimeMillis()
        if (now - lastExitBackAt < 2_000L) {
            (ctx as? Activity)?.finish()
        } else {
            lastExitBackAt = now
            nav.toast("再按一次返回退出 SStudioTV")
        }
    }
    val holder = rememberSaveableStateHolder()
    val mem = nav.mem("main#${nav.tab.name}")
    Box(Modifier.fillMaxSize()) {
        holder.SaveableStateProvider(nav.tab.name) {
            when (nav.tab) {
                Tab.HOME -> HomeScreen(mem)
                // 找片 = 豆瓣找片 + 片源里各站点（见 SitesScreen）
                Tab.FIND -> SitesScreen(mem)
                Tab.WISH -> WishScreen(mem)
                Tab.LIVE -> LiveScreen(mem)
            }
        }
        TopBar(mem, tabReqs, onFocusChanged = { topBarFocused = it })
    }
}

/**
 * Apple TV+ / Netflix 极简隐形顶栏：
 * - 彻底移除主导航外层大胶囊托盘以及「搜索 / 设置」常态描边外壳；
 * - 未聚焦态为无框干净排版文字与图标，当前选中 Tab 以纯白加粗 + 底部极细短高亮指示条标识；
 * - 仅遥控器聚焦态浮现 10dp 电影感圆角矩形丝光白高亮；
 * - Tab 聚焦加 240ms 停留防抖：快速横穿去「搜索 / 设置」时不串台、不触发中间页加载、不篡改返回落点；
 * - 首尾左右环绕：「搜索」按 ← 直达最右「设置」，「设置」按 → 直回最左「搜索」。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TopBar(mem: FocusMemory, tabReqs: Map<Tab, FocusRequester>, onFocusChanged: (Boolean) -> Unit) {
    val nav = LocalNav.current
    val searchReq = remember { FocusRequester() }
    val settingsReq = remember { FocusRequester() }
    var hoveredTab by remember { mutableStateOf<Tab?>(null) }
    LaunchedEffect(hoveredTab) {
        val h = hoveredTab ?: return@LaunchedEffect
        if (h == nav.tab) return@LaunchedEffect
        delay(240)
        nav.selectTab(h)
    }
    Row(
        Modifier.fillMaxWidth()
            .padding(start = Dimens.SafeH, end = Dimens.SafeH, top = 18.dp)
            .heightIn(min = 38.dp)
            .onFocusChanged { onFocusChanged(it.hasFocus) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // 搜索：常态无框无底，聚焦才浮现 10dp 圆角矩形白底黑字；按 ← 环绕直达最右「设置」
            Focusable(
                onClick = { hoveredTab = null; nav.openSearch() },
                modifier = Modifier
                    .focusRequester(searchReq)
                    .focusProperties { left = settingsReq }
                    .remembered(mem, "tab:search"),
                corner = 10.dp, scale = 1.04f, ring = false,
                onFocus = { hoveredTab = null },
            ) { f ->
                Row(
                    Modifier.heightIn(min = 32.dp)
                        .then(if (f) Modifier.focusBubbleSurface(10.dp) else Modifier)
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.Search, "搜索", Modifier.size(14.dp), tint = if (f) Palette.Bg else Palette.T1.copy(alpha = 0.78f))
                    T("搜索", 12.sp, if (f) Palette.Bg else Palette.T1.copy(alpha = 0.78f), if (f) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
            Box(
                Modifier
                    .padding(horizontal = 8.dp)
                    .size(1.dp, 14.dp)
                    .background(Color.White.copy(alpha = 0.14f)),
            )
            // 主导航：彻底无外层胶囊托盘，未选柔灰白、当前选中纯白加粗 + 2dp 底部短高亮指示条
            // 仅将 focusGroup 挂在 4 个 Tab 上，避免「设置 → 搜索」环绕被 enter 重定向到当前 Tab
            Row(
                Modifier
                    .focusProperties { enter = { tabReqs.getValue(nav.tab) } }
                    .focusGroup(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Tab.entries.forEach { t ->
                    val selected = nav.tab == t
                    Focusable(
                        onClick = { hoveredTab = null; nav.selectTab(t, focusContent = true) },
                        modifier = Modifier.focusRequester(tabReqs.getValue(t)).remembered(mem, "tab:${t.name}"),
                        corner = 10.dp, scale = 1.04f, ring = false,
                        onFocus = { hoveredTab = t },
                    ) { f ->
                        Column(
                            Modifier
                                .heightIn(min = 32.dp)
                                .then(if (f) Modifier.focusBubbleSurface(10.dp) else Modifier)
                                .padding(horizontal = 13.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            T(
                                t.label, 12.5.sp,
                                when {
                                    f -> Palette.Bg
                                    selected -> Palette.T1
                                    else -> Palette.T2
                                },
                                when {
                                    f -> FontWeight.SemiBold
                                    selected -> FontWeight.Bold
                                    else -> FontWeight.Medium
                                },
                            )
                            Box(
                                Modifier
                                    .padding(top = 3.dp)
                                    .width(18.dp)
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
        }
        Spacer(Modifier.weight(1f))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.padding(horizontal = 4.dp), contentAlignment = Alignment.Center) { Clock() }
            Focusable(
                onClick = { hoveredTab = null; nav.openSettings() },
                modifier = Modifier
                    .focusRequester(settingsReq)
                    .focusProperties { right = searchReq }
                    .remembered(mem, "tab:settings"),
                corner = 10.dp, scale = 1.04f, ring = false,
                onFocus = { hoveredTab = null },
            ) { f ->
                Row(
                    Modifier.heightIn(min = 32.dp)
                        .then(if (f) Modifier.focusBubbleSurface(10.dp) else Modifier)
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.Settings, "设置", Modifier.size(14.dp), tint = if (f) Palette.Bg else Palette.T1.copy(alpha = 0.78f))
                    T("设置", 12.sp, if (f) Palette.Bg else Palette.T1.copy(alpha = 0.78f), if (f) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}
