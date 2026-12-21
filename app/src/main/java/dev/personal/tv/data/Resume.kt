package dev.personal.tv.data

import dev.personal.tv.source.Episode
import dev.personal.tv.source.Eps

/**
 * 「继续观看」点进去放哪一集。首页、详情页都用这一个，免得两边算出来不一样。
 * [ep]：按序号的是集数；按名字的是 [Resume.target] 拿到的那条线路里的位置（只是提示）。
 * [name]：分集名，播放时按它到各条线路里找同一集；按豆瓣集数选的为 null。
 * [resume]：没看完，接着上次的位置。
 */
data class Target(val ep: Int, val name: String?, val resume: Boolean) {
    /** 按钮上的字：「第 3 集」「03.17 上」 */
    fun text(t: Title) = Eps.text(name, name?.let { Eps.number(it, t.name) } ?: ep, t.name)
}

/** 首页三选项浮层里第二项的交互类型 */
enum class HomeSecondKind {
    /** 存在下一集：点击直接从头起播下一集 */
    NEXT_EPISODE,
    /** 有观看记录且已无下一集（最后一集 / 单集完结 / 已追平最新 / 已看完电影）：点击进入移出继续观看确认引导 */
    REMOVE_RECORD,
    /** 不可用（无观看记录的热门卡片，或尚未看完的电影）：置灰不可聚焦 */
    DISABLED,
}

/** 首页三选项浮层里的单个动作描述（纯逻辑模型，方便单元测试覆盖边界） */
data class HomePlayOption(
    val label: String,
    val subtitle: String,
    val target: Target?,
    /** 显式起播位置（毫秒）；-1 表示交由播放器按记录处理 */
    val resumeAtMs: Long = -1L,
    val enabled: Boolean = true,
    val kind: HomeSecondKind = if (enabled) HomeSecondKind.NEXT_EPISODE else HomeSecondKind.DISABLED,
    /** 二次确认引导文案（仅 [HomeSecondKind.REMOVE_RECORD] 非空） */
    val confirmMessage: String? = null,
)

/** 首页卡片按 OK 弹出的三选项：继续播 / 下一集（或移出继续观看） / 详情 */
data class HomeActions(
    val continueOption: HomePlayOption,
    val nextOption: HomePlayOption,
    val detailSubtitle: String,
    /** 已看到片尾且存在下一集时，弹窗默认焦点落在「下一集」而非重放片尾 */
    val defaultFocusNext: Boolean = false,
)

object Resume {
    /**
     * [eps]：选集按哪条线路显示（线路还没搜过就是 null）。
     * 没看完：接着这一集。看完了：先在线路里按名字找下一集，再用存进度时算好的下一集；
     * 按序号的电视剧还可以按豆瓣集数 +1。都不知道（线路没搜过、已经是最后一集）返回 null，交给详情页。
     */
    fun target(t: Title, p: Progress, eps: List<Episode>?): Target? {
        if (!t.isEpisodic || !p.finishedEp) return Target(p.ep, p.epName, true)
        return nextEpisode(t, p, eps)
    }

    /**
     * 解析当前进度之后的「下一集」目标（不论本集是否已看到片尾）。
     * 优先级：已缓存线路按名/按号找下一集 -> 进度快照保存的 nextName -> 按序号剧集的 airedEps + 1。
     * 电影、单集、已到最后一集或无法确定下一集时返回 null。
     */
    fun nextEpisode(t: Title, p: Progress, eps: List<Episode>?): Target? {
        if (!t.isEpisodic) return null
        val name = p.epName
        if (!eps.isNullOrEmpty()) {
            val numeric = Eps.numeric(eps, t.name, t.isVariety)
            if (name != null) {
                val i = Eps.nextIndex(eps, name, t.name, numeric)
                if (i >= 0) return Target(Eps.number(eps[i].name, t.name) ?: (i + 1), eps[i].name, false)
            } else if (numeric) {
                val cur = p.episodeNo(t.name)
                if (cur != null) {
                    val i = Eps.indexOfNumber(eps, cur + 1, t.name)
                    if (i >= 0) return Target(cur + 1, eps[i].name, false)
                }
            }
        }
        val named = p.isNamed(t.name)
        p.nextName?.let { n -> return Target(Eps.number(n, t.name) ?: (p.ep + 1), n, false) }
        val curNo = p.episodeNo(t.name)
        if (!named && curNo != null && curNo < t.airedEps) return Target(curNo + 1, null, false)
        return null
    }

    /**
     * 构造首页三选项交互（继续播 / 下一集或移出继续观看 / 详情）的完整状态：
     * - 无历史进度（首页推荐/热门卡片）：「继续播」从头起播，「下一集」保持禁用并说明原因（不显示移除记录）；
     * - 有历史进度且存在下一集：「继续播」直达当前集上次进度，「下一集」独立从头起播下一集；
     * - 有历史进度且无下一集：
     *   - 剧集/综艺末集、单集作品、连载追平最新、或已看到片尾/看完的电影：第二项转为可聚焦的「移出继续观看」引导并附二次确认文案；
     *   - 尚未看完的电影（!finishedEp）：第二项保持禁用「电影无分集」，避免看一半误导移除。
     */
    fun homeActions(
        t: Title,
        p: Progress?,
        eps: List<Episode>?,
        formatTime: (Int) -> String,
    ): HomeActions {
        val detailSub = if (t.isEpisodic) "简介 · 选集 · 播放源" else "简介 · 评分 · 播放源"
        if (p == null) {
            val firstName = eps?.takeIf { it.isNotEmpty() && !Eps.numeric(it, t.name, t.isVariety) }?.first()?.name
            val startTarget = Target(1, firstName, false)
            val startSub = if (t.isEpisodic) "${startTarget.text(t)} · 从头播放" else "从头播放"
            val nextSub = when {
                !t.isEpisodic -> "电影无分集"
                isSingleEpisode(t, eps) -> "单集作品"
                else -> "尚未观看，请先从头开始"
            }
            return HomeActions(
                continueOption = HomePlayOption(
                    label = "继续播",
                    subtitle = startSub,
                    target = startTarget,
                    resumeAtMs = 0L,
                    enabled = true,
                ),
                nextOption = HomePlayOption(
                    label = "下一集",
                    subtitle = nextSub,
                    target = null,
                    enabled = false,
                    kind = HomeSecondKind.DISABLED,
                ),
                detailSubtitle = detailSub,
            )
        }

        val nearVeryEnd = p.durationSec > 0 && p.positionSec >= (p.durationSec - 5).coerceAtLeast(1)
        val resumeMs = if (nearVeryEnd || p.positionSec <= 0) 0L else p.positionSec * 1000L
        val epLabel = p.epText(t.name)
        val continueSub = when {
            nearVeryEnd && t.isEpisodic -> "$epLabel · 已播完，重播本集"
            nearVeryEnd -> "已播完 · 重新播放"
            p.finishedEp && t.isEpisodic -> "$epLabel · 片尾 ${formatTime(p.positionSec)}"
            p.finishedEp -> "片尾 ${formatTime(p.positionSec)}"
            p.positionSec > 0 && t.isEpisodic -> "$epLabel · 上次看到 ${formatTime(p.positionSec)}"
            p.positionSec > 0 -> "上次看到 ${formatTime(p.positionSec)}"
            t.isEpisodic -> "$epLabel · 从头播放"
            else -> "从头播放"
        }
        val continueOption = HomePlayOption(
            label = "继续播",
            subtitle = continueSub,
            target = Target(p.ep, p.epName, resume = resumeMs > 0L),
            resumeAtMs = resumeMs,
            enabled = true,
        )

        val next = nextEpisode(t, p, eps)
        val nextOption = when {
            next != null -> HomePlayOption(
                label = "下一集",
                subtitle = "${next.text(t)} · 从头播放",
                target = next,
                resumeAtMs = 0L,
                enabled = true,
                kind = HomeSecondKind.NEXT_EPISODE,
            )
            !t.isEpisodic && !p.finishedEp -> HomePlayOption(
                label = "下一集",
                subtitle = "电影无分集",
                target = null,
                enabled = false,
                kind = HomeSecondKind.DISABLED,
            )
            !t.isEpisodic -> HomePlayOption(
                label = "移出继续观看",
                subtitle = "电影已看完 · 没有下一集了",
                target = null,
                enabled = true,
                kind = HomeSecondKind.REMOVE_RECORD,
                confirmMessage = "本片已看完，确认移出首页「继续观看」？",
            )
            isSingleEpisode(t, eps) -> HomePlayOption(
                label = "移出继续观看",
                subtitle = "单集作品 · 没有下一集了",
                target = null,
                enabled = true,
                kind = HomeSecondKind.REMOVE_RECORD,
                confirmMessage = "本片为单集作品，确认移出首页「继续观看」？",
            )
            t.airing -> HomePlayOption(
                label = "移出继续观看",
                subtitle = "已追到最新更新 · 暂无下一集",
                target = null,
                enabled = true,
                kind = HomeSecondKind.REMOVE_RECORD,
                confirmMessage = "已追到最新更新，确认暂时移出「继续观看」？",
            )
            else -> HomePlayOption(
                label = "移出继续观看",
                subtitle = "已是最后一集 · 没有下一集了",
                target = null,
                enabled = true,
                kind = HomeSecondKind.REMOVE_RECORD,
                confirmMessage = "已到最后一集，确认移出首页「继续观看」？",
            )
        }
        return HomeActions(
            continueOption = continueOption,
            nextOption = nextOption,
            detailSubtitle = detailSub,
            defaultFocusNext = p.finishedEp && nextOption.kind == HomeSecondKind.NEXT_EPISODE,
        )
    }

    private fun isSingleEpisode(t: Title, eps: List<Episode>?): Boolean {
        val lineCount = eps?.size ?: 0
        if (lineCount > 1 || maxOf(t.totalEps, t.airedEps) > 1) return false
        return t.full || lineCount == 1
    }
}
