package dev.personal.tv.ui.screens

import androidx.compose.foundation.layout.heightIn
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import dev.personal.tv.audio.AudioFx
import dev.personal.tv.data.Prefs
import dev.personal.tv.media.AspectMode
import dev.personal.tv.source.ChannelGroup
import dev.personal.tv.source.Live
import dev.personal.tv.source.Net
import dev.personal.tv.source.Sources
import dev.personal.tv.ui.LocalNav
import dev.personal.tv.ui.Route
import dev.personal.tv.ui.components.BadgeTone
import dev.personal.tv.ui.components.FloatingBubble
import dev.personal.tv.ui.components.OnAppHidden
import dev.personal.tv.ui.components.Chip
import dev.personal.tv.ui.components.FocusMemory
import dev.personal.tv.ui.components.Focusable
import dev.personal.tv.ui.components.GlassTone
import dev.personal.tv.ui.components.Hint
import dev.personal.tv.ui.components.PillButton
import dev.personal.tv.ui.components.StatusBadge
import dev.personal.tv.ui.components.T
import dev.personal.tv.ui.components.focusBubbleSurface
import dev.personal.tv.ui.components.glassDrawer
import dev.personal.tv.ui.components.glassSurface
import dev.personal.tv.ui.components.remembered
import dev.personal.tv.ui.theme.Dimens
import dev.personal.tv.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 直播数字键选台与频道号映射（1 起，跨分组连续编号，纯 Kotlin 独立单测） */
internal object LiveZapLogic {
    const val STALL_SWITCH_MS = 14_000L

    fun channelNumber(groups: List<ChannelGroup>, gi: Int, ci: Int): Int {
        var n = 0
        for (i in 0 until gi.coerceAtMost(groups.size)) n += groups[i].channels.size
        return n + ci + 1
    }

    fun resolveNumber(groups: List<ChannelGroup>, num: Int): Pair<Int, Int>? {
        if (num <= 0) return null
        var rem = num - 1
        for ((gi, g) in groups.withIndex()) {
            if (rem < g.channels.size) return gi to rem
            rem -= g.channels.size
        }
        return null
    }
}

/** 直播标签：左边分组，右边频道。OK 全屏播放 */
@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LiveScreen(mem: FocusMemory) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Sources.url) { Live.load() }
    var gi by rememberSaveable { mutableIntStateOf(0) }
    val groups = Live.groups
    if (gi >= groups.size) gi = 0
    val activeGroupReq = remember { FocusRequester() }
    var activeGroupAttached by remember(gi, groups.size) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(start = Dimens.SafeH, end = Dimens.SafeH, top = 70.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            T("直播", 18.sp, weight = FontWeight.SemiBold, modifier = Modifier.padding(end = 8.dp))
            if (Live.sources.size > 1) Live.sources.forEachIndexed { i, s ->
                Chip(
                    s.name, i == Live.sourceIdx, { scope.launch { Live.selectSource(i) } }, Modifier.remembered(mem, "lsrc:$i"),
                    idleBg = Palette.Ghost, emphasized = true,
                )
            }
            Spacer(Modifier.weight(1f))
            T(
                when {
                    Live.loading -> "正在加载频道…"
                    groups.isNotEmpty() -> "${groups.sumOf { it.channels.size }} 个频道 · 播放中按上下键换台"
                    else -> ""
                },
                10.sp, Palette.T3,
            )
        }
        when {
            Sources.empty -> Empty("还没有片源", "直播频道来自片源配置里的 lives。先加一个片源。", "添加片源") { nav.openSources() }
            Live.loading && groups.isEmpty() -> {}
            Live.sources.isEmpty() -> Empty("「${Sources.name}」没有直播源", "这个片源配置里没有 lives。可以在片源页换一个带直播的配置。", "管理片源") { nav.openSources() }
            groups.isEmpty() -> Empty("频道没加载出来", Live.error ?: "", "重试") { scope.launch { Live.load(force = true) } }
            else -> Row(Modifier.padding(top = 14.dp).fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                LazyColumn(
                    Modifier.width(170.dp).fillMaxHeight()
                        .focusProperties { enter = { if (activeGroupAttached) activeGroupReq else FocusRequester.Default } }
                        .focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(bottom = Dimens.SafeV),
                ) {
                    itemsIndexed(groups, key = { i, g -> "$i:${g.name}" }) { i, g ->
                        if (i == gi) {
                            DisposableEffect(gi) {
                                activeGroupAttached = true
                                onDispose { activeGroupAttached = false }
                            }
                        }
                        Focusable(
                            onClick = { gi = i },
                            modifier = Modifier.fillMaxWidth()
                                .then(if (i == gi) Modifier.focusRequester(activeGroupReq) else Modifier)
                                .remembered(mem, "g:$i", isDefault = i == gi),
                            corner = 9.dp, scale = 1.025f, ring = false,
                            onFocus = { gi = i },
                        ) { f ->
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 36.dp)
                                    .then(
                                        when {
                                            f -> Modifier.focusBubbleSurface(9.dp)
                                            i == gi -> Modifier.background(Color.White.copy(alpha = 0.09f), RoundedCornerShape(9.dp))
                                            else -> Modifier
                                        },
                                    )
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                T(g.name, 12.sp, if (f) Palette.Bg else if (i == gi) Palette.T1 else Palette.T2, if (i == gi || f) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
                                T("${g.channels.size}", 9.5.sp, if (f) Palette.Bg.copy(alpha = 0.5f) else Palette.T3)
                            }
                        }
                    }
                }
                val g = groups[gi]
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = Dimens.SafeV, start = 4.dp, end = 4.dp),
                ) {
                    itemsIndexed(g.channels, key = { i, c -> "$gi:$i:${c.name}" }) { i, c ->
                        val chNo = LiveZapLogic.channelNumber(groups, gi, i)
                        Focusable(
                            onClick = { nav.playLive(gi, i) },
                            modifier = Modifier.remembered(mem, "c:$gi:$i"),
                            corner = 10.dp, scale = 1.05f,
                        ) { f ->
                            Row(
                                // 同一行的卡片一样高：高度跟字号走（默认字号下是原来的 64dp）
                                Modifier.fillMaxWidth().height(64.dp * maxOf(1f, androidx.compose.ui.platform.LocalDensity.current.fontScale / 1.25f))
                                    .glassSurface(10.dp, if (c.name == Live.lastChannel) GlassTone.LENS else GlassTone.SUBTLE)
                                    .padding(horizontal = 11.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                var logoOk by remember(c.logo) { mutableStateOf(false) }
                                var logoErr by remember(c.logo) { mutableStateOf(false) }
                                if (!c.logo.isNullOrBlank() && !logoErr) {
                                    Box(
                                        Modifier.size(34.dp, 24.dp).clip(RoundedCornerShape(5.dp))
                                            .background(Color.White.copy(alpha = if (logoOk) 0.10f else 0.04f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        AsyncImage(
                                            model = c.logo,
                                            contentDescription = null,
                                            modifier = Modifier.fillMaxSize().padding(2.dp),
                                            contentScale = ContentScale.Fit,
                                            onSuccess = { logoOk = true },
                                            onError = { logoErr = true },
                                        )
                                    }
                                }
                                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                                    T(c.name, 12.5.sp, Palette.T1, FontWeight.SemiBold)
                                    val meta = when {
                                        c.name == Live.lastChannel && c.urls.size > 1 -> "上次看 · ${c.urls.size} 信号"
                                        c.name == Live.lastChannel -> "上次观看"
                                        c.urls.size > 1 -> "${c.urls.size} 个信号"
                                        else -> ""
                                    }
                                    T(
                                        if (meta.isEmpty()) "%02d".format(chNo) else "%02d · %s".format(chNo, meta),
                                        9.sp, if (c.name == Live.lastChannel) Palette.T2 else Palette.T3,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Empty(title: String, sub: String, action: String, onClick: () -> Unit) {
    Column(Modifier.padding(top = 60.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        T(title, 18.sp, weight = FontWeight.Bold)
        T(sub, 11.sp, Palette.T2, lines = 3)
        PillButton(onClick, Modifier.padding(top = 10.dp), primary = true) { fg -> T(action, 12.sp, fg, FontWeight.SemiBold) }
    }
}

/**
 * 全屏直播。↑↓ 换台，←→ 换信号，OK 频道列表，返回退出。
 * 一个信号播不了自动试下一个。
 */
@OptIn(UnstableApi::class)
@Composable
fun LivePlayer(r: Route.LivePlay) {
    val ctx = LocalContext.current
    val focus = remember { FocusRequester() }
    val groups = Live.groups
    var gi by remember { mutableIntStateOf(r.group.coerceIn(0, (groups.size - 1).coerceAtLeast(0))) }
    var ci by remember { mutableIntStateOf(r.channel) }
    var ui by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>("正在连接…") }
    var banner by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showBanner by remember { mutableStateOf(true) }
    var overlay by remember { mutableStateOf(false) }
    /** 真在出画面（含缓冲）：只有这时候不让电视进屏保 */
    var awake by remember { mutableStateOf(false) }
    /** 最后一次按遥控器；太久没按（关了电视盒子还开着）就停播 */
    var lastKey by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var asleep by remember { mutableStateOf(false) }
    /** 缓冲超时自动切信号：连续缓冲超过 14 秒自动试下一条信号 */
    var bufferingSince by remember { mutableLongStateOf(0L) }
    var autoSwitchTries by remember { mutableIntStateOf(0) }
    /** 数字键 0-9 快速选台缓冲 */
    var digitInput by remember { mutableStateOf("") }
    val ch = groups.getOrNull(gi)?.channels?.getOrNull(ci)

    val player = remember {
        val h = Live.headers()
        val ua = h.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
        val ds = OkHttpDataSource.Factory(Net.mediaClient)
            .setUserAgent(ua ?: "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120 Safari/537.36")
            .setDefaultRequestProperties(h.filterKeys { !it.equals("User-Agent", true) })
        ExoPlayer.Builder(ctx, AudioFx.renderers(ctx))
            .setLoadControl(dev.personal.tv.media.MediaCache.loadControl())
            .setAudioAttributes(dev.personal.tv.media.MediaCache.audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setMediaSourceFactory(DefaultMediaSourceFactory(ds))
            .build()
    }

    fun tune(statusHint: String = "正在连接…") {
        val c = groups.getOrNull(gi)?.channels?.getOrNull(ci) ?: return
        val u = c.urls.getOrNull(ui) ?: return
        status = statusHint
        asleep = false
        bufferingSince = System.currentTimeMillis()
        Live.lastChannel = c.name
        val item = MediaItem.Builder().setUri(u).apply {
            if (u.contains(".m3u8", true)) setMimeType(MimeTypes.APPLICATION_M3U8)
            else if (u.contains(".mpd", true)) setMimeType(MimeTypes.APPLICATION_MPD)
        }.build()
        player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = true
        banner = System.currentTimeMillis()
    }

    fun move(d: Int) {
        if (groups.isEmpty()) return
        var g = gi; var c = ci + d
        while (c < 0 || c >= groups[g].channels.size) {
            if (c < 0) { g = (g - 1 + groups.size) % groups.size; c = groups[g].channels.size - 1 }
            else { g = (g + 1) % groups.size; c = 0 }
        }
        gi = g; ci = c; ui = 0; autoSwitchTries = 0
        tune()
    }

    fun signal(d: Int) {
        val n = ch?.urls?.size ?: return
        if (n <= 1) { banner = System.currentTimeMillis(); return }
        ui = (ui + d + n) % n
        autoSwitchTries = 0
        tune()
    }

    fun jumpToNumber(num: Int) {
        val target = LiveZapLogic.resolveNumber(groups, num) ?: return
        if (target.first != gi || target.second != ci) {
            gi = target.first; ci = target.second; ui = 0; autoSwitchTries = 0
            tune()
        } else {
            banner = System.currentTimeMillis()
        }
    }

    DisposableEffect(Unit) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(s: Int) {
                when (s) {
                    Player.STATE_BUFFERING -> {
                        if (bufferingSince == 0L) bufferingSince = System.currentTimeMillis()
                        if (status == null) status = "缓冲中…"
                    }
                    Player.STATE_READY -> {
                        status = null
                        bufferingSince = 0L
                        autoSwitchTries = 0
                    }
                }
                awake = s == Player.STATE_READY || s == Player.STATE_BUFFERING
            }
            override fun onPlayWhenReadyChanged(p: Boolean, reason: Int) {
                awake = p && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
            }
            override fun onPlayerError(e: PlaybackException) {
                android.util.Log.w("LivePlayer", "error ${ch?.name} #$ui", e)
                val c = groups.getOrNull(gi)?.channels?.getOrNull(ci) ?: return
                if (c.urls.size > 1 && autoSwitchTries + 1 < c.urls.size) {
                    autoSwitchTries++
                    ui = (ui + 1) % c.urls.size
                    tune("当前信号不可用，自动切换信号 ${ui + 1}/${c.urls.size}…")
                    return
                }
                awake = false
                bufferingSince = 0L
                status = "「${c.name}」暂时看不了（${why(e)}）。↑↓ 换台" + if (c.urls.size > 1) "，←→ 再试别的信号" else ""
            }
        }
        player.addListener(l)
        tune()
        onDispose { player.removeListener(l); player.release() }
    }
    // 缓冲超时自动切下一条信号（避免坏源一直转圈卡死）
    LaunchedEffect(bufferingSince, gi, ci, ui, asleep) {
        if (bufferingSince <= 0L || asleep) return@LaunchedEffect
        delay(LiveZapLogic.STALL_SWITCH_MS)
        val c = groups.getOrNull(gi)?.channels?.getOrNull(ci) ?: return@LaunchedEffect
        if (bufferingSince > 0L && !asleep && c.urls.size > 1 && autoSwitchTries + 1 < c.urls.size) {
            autoSwitchTries++
            ui = (ui + 1) % c.urls.size
            tune("当前信号超时，自动切换信号 ${ui + 1}/${c.urls.size}…")
        }
    }
    // 数字键 0-9 选台：停手 1.5 秒自动跳台
    LaunchedEffect(digitInput) {
        if (digitInput.isEmpty()) return@LaunchedEffect
        delay(1500)
        val num = digitInput.toIntOrNull()
        digitInput = ""
        if (num != null) jumpToNumber(num)
    }
    // 按主页键、进屏保：直播停掉（不在后台出声、不白跑流量），回来重新连当前台
    OnAppHidden(onHide = { player.stop() }, onShow = { tune() })
    LaunchedEffect(overlay) {
        if (!overlay) {
            withFrameNanos { }
            runCatching { focus.requestFocus() }
        }
    }
    // 4 个小时没按过遥控器：多半是电视关了、盒子没关，停掉别白跑流量、别一直亮屏
    LaunchedEffect(lastKey) {
        delay(4 * 3600_000L)
        player.stop()
        asleep = true
        status = "已经 4 个小时没操作，停播了。按 OK 继续看"
    }
    LaunchedEffect(banner) { showBanner = true; delay(4000); showBanner = false }
    BackHandler(enabled = overlay) { overlay = false }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { lastKey = System.currentTimeMillis(); false },
    ) {
        // 独立 1dp 兄弟 catcher（overlay 展开时禁用 canFocus），防止 Compose 子焦点退出截获第一次 Back
        Box(
            Modifier.size(1.dp).focusRequester(focus)
                .focusProperties { canFocus = !overlay }
                .onKeyEvent { e ->
                    if (overlay || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    if (asleep && e.key in listOf(Key.DirectionCenter, Key.Enter)) { tune(); return@onKeyEvent true }
                    val digit = when (e.key) {
                        Key.Zero, Key.NumPad0 -> '0'
                        Key.One, Key.NumPad1 -> '1'
                        Key.Two, Key.NumPad2 -> '2'
                        Key.Three, Key.NumPad3 -> '3'
                        Key.Four, Key.NumPad4 -> '4'
                        Key.Five, Key.NumPad5 -> '5'
                        Key.Six, Key.NumPad6 -> '6'
                        Key.Seven, Key.NumPad7 -> '7'
                        Key.Eight, Key.NumPad8 -> '8'
                        Key.Nine, Key.NumPad9 -> '9'
                        else -> null
                    }
                    if (digit != null) {
                        digitInput = (digitInput + digit).takeLast(4)
                        return@onKeyEvent true
                    }
                    if (digitInput.isNotEmpty() && e.key in listOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)) {
                        val num = digitInput.toIntOrNull()
                        digitInput = ""
                        if (num != null) jumpToNumber(num)
                        return@onKeyEvent true
                    }
                    val upStep = if (Prefs.liveInvertZap) 1 else -1
                    when (e.key) {
                        Key.DirectionUp, Key.ChannelUp -> move(upStep)
                        Key.DirectionDown, Key.ChannelDown -> move(-upStep)
                        Key.DirectionLeft -> signal(-1)
                        Key.DirectionRight -> signal(1)
                        Key.DirectionCenter, Key.Enter, Key.Menu -> overlay = true
                        else -> return@onKeyEvent false
                    }
                    true
                }
                .focusable(),
        )
        val aspect = AspectMode.of(Prefs.aspectMode)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = {
                    PlayerView(it).apply {
                        useController = false
                        resizeMode = aspect.resizeMode()
                        layoutParams = ViewGroup.LayoutParams(-1, -1)
                        this.player = player
                        isFocusable = false
                    }
                },
                update = {
                    it.keepScreenOn = awake
                    if (it.resizeMode != aspect.resizeMode()) it.resizeMode = aspect.resizeMode()
                },
                onRelease = { it.player = null },
                modifier = aspect.containerModifier(),
            )
        }
        if (digitInput.isNotEmpty()) {
            val preview = digitInput.toIntOrNull()?.let { LiveZapLogic.resolveNumber(groups, it) }
                ?.let { (g, c) -> groups[g].channels[c].name } ?: "无此频道"
            FloatingBubble(
                "$digitInput · $preview",
                modifier = Modifier.align(Alignment.TopEnd).padding(top = Dimens.SafeV, end = Dimens.SafeH),
                fontSize = 18.sp,
                horizontalPadding = 18.dp,
                verticalPadding = 10.dp,
            )
        }
        if (!overlay) status?.let { T(it, 13.sp, Palette.T2, modifier = Modifier.align(Alignment.Center)) }
        AnimatedVisibility(showBanner && !overlay && ch != null, Modifier.align(Alignment.BottomStart), enter = fadeIn(), exit = fadeOut()) {
            val chNo = LiveZapLogic.channelNumber(groups, gi, ci)
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))))
                    .padding(start = 48.dp, end = 48.dp, top = 40.dp, bottom = 26.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!ch?.logo.isNullOrBlank()) {
                    var ok by remember(ch?.logo) { mutableStateOf(false) }
                    var err by remember(ch?.logo) { mutableStateOf(false) }
                    if (!err) {
                        Box(
                            Modifier.size(54.dp, 38.dp).clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = if (ok) 0.12f else 0f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            AsyncImage(
                                model = ch?.logo, contentDescription = null,
                                modifier = Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit,
                                onSuccess = { ok = true }, onError = { err = true },
                            )
                        }
                    }
                }
                Column(Modifier.weight(1f)) {
                    T("%02d · %s".format(chNo, groups.getOrNull(gi)?.name.orEmpty()), 11.sp, Palette.T3)
                    T(ch?.name.orEmpty(), 24.sp, weight = FontWeight.Bold)
                    val extra = listOfNotNull(
                        "信号 ${ui + 1}/${ch!!.urls.size}".takeIf { (ch.urls.size) > 1 },
                        "画面 ${aspect.label}".takeIf { aspect != AspectMode.FIT },
                    ).joinToString(" · ")
                    if (extra.isNotEmpty()) T(extra, 10.sp, Palette.T2, modifier = Modifier.padding(top = 2.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Hint("↑↓", "换台", 9.5.sp)
                    Hint("0-9", "数字选台", 9.5.sp)
                    Hint("←→", "换信号", 9.5.sp)
                    Hint("OK", "频道与画面", 9.5.sp)
                }
            }
        }
        if (overlay) ChannelPicker(gi, ci) { g, c ->
            overlay = false
            if (g != gi || c != ci) { gi = g; ci = c; ui = 0; autoSwitchTries = 0; tune() }
        }
    }
}

@OptIn(UnstableApi::class)
internal fun why(e: PlaybackException): String {
    var c: Throwable? = e
    while (c != null) {
        if (c is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) return "信号源返回 ${c.responseCode}"
        c = c.cause
    }
    return when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "连不上信号源"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> "格式不认识"
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "这台电视解不了这个编码"
        else -> e.errorCodeName.removePrefix("ERROR_CODE_").lowercase()
    }
}

/** 播放中的频道列表：左分组右频道，当前频道默认聚焦 */
@kotlin.OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ChannelPicker(curG: Int, curC: Int, onPick: (Int, Int) -> Unit) {
    val groups = Live.groups
    var g by remember { mutableIntStateOf(curG) }
    val cur = remember { FocusRequester() }
    val activeGroupReq = remember { FocusRequester() }
    var activeGroupAttached by remember(g) { mutableStateOf(false) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (curC - 3).coerceAtLeast(0))
    LaunchedEffect(g) {
        if (g != curG) listState.scrollToItem(0)
    }
    Column(
        Modifier.fillMaxHeight().width(480.dp).glassDrawer().padding(vertical = 26.dp, horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            T("频道列表", 15.sp, weight = FontWeight.Bold)
            val aspect = AspectMode.of(Prefs.aspectMode)
            Chip(
                "画面 · ${aspect.label}", aspect != AspectMode.FIT,
                { Prefs.aspectMode = (Prefs.aspectMode + 1) % AspectMode.entries.size },
                size = 10.sp, height = 26.dp, idleBg = Palette.Ghost,
            )
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LazyColumn(
                Modifier.width(150.dp).fillMaxHeight()
                    .focusProperties { enter = { if (activeGroupAttached) activeGroupReq else FocusRequester.Default } }
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(groups) { i, grp ->
                    if (i == g) {
                        DisposableEffect(g) {
                            activeGroupAttached = true
                            onDispose { activeGroupAttached = false }
                        }
                    }
                    Focusable(
                        onClick = { g = i },
                        modifier = Modifier.fillMaxWidth().then(if (i == g) Modifier.focusRequester(activeGroupReq) else Modifier),
                        corner = 9.dp, scale = 1.03f, ring = false, onFocus = { g = i },
                    ) { f ->
                        Box(
                            Modifier.fillMaxWidth().heightIn(min = 34.dp)
                                .then(
                                    when {
                                        f -> Modifier.focusBubbleSurface(9.dp)
                                        i == g -> Modifier.glassSurface(9.dp, GlassTone.LENS)
                                        else -> Modifier
                                    },
                                )
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) { T(grp.name, 11.5.sp, if (f) Palette.Bg else Palette.T1, if (i == g) FontWeight.Bold else FontWeight.Normal) }
                    }
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = listState, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val chs = groups.getOrNull(g)?.channels.orEmpty()
                itemsIndexed(chs, key = { i, c -> "$g:$i:${c.name}" }) { i, c ->
                    val playing = g == curG && i == curC
                    val no = LiveZapLogic.channelNumber(groups, g, i)
                    Focusable(
                        onClick = { onPick(g, i) },
                        modifier = Modifier.fillMaxWidth().then(if (playing) Modifier.focusRequester(cur) else Modifier),
                        corner = 9.dp, scale = 1.03f, ring = false,
                    ) { f ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 38.dp).then(if (f) Modifier.focusBubbleSurface(9.dp) else Modifier).padding(horizontal = 12.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            T("%02d".format(no), 10.sp, if (f) Palette.Bg.copy(alpha = 0.6f) else Palette.T3)
                            T(c.name, 12.5.sp, if (f) Palette.Bg else Palette.T1, if (playing) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
                            if (playing) StatusBadge("正在看", BadgeTone.POSITIVE, onLight = f, fontSize = 8.5.sp, horizontalPadding = 6.dp, verticalPadding = 1.5.dp)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { delay(60); runCatching { cur.requestFocus() } }
}
