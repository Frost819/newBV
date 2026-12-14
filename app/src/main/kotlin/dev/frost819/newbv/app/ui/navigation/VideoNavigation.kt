package dev.frost819.newbv.app.ui.navigation

import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import dev.frost819.newbv.app.ui.component.videocard.VideoCardData
import dev.frost819.newbv.app.viewmodel.player.isPlayerSuperseded
import dev.frost819.newbv.app.viewmodel.player.playerCurrentAid
import dev.frost819.newbv.app.viewmodel.player.playerCurrentCid
import dev.frost819.newbv.biliapi.util.AvBvConverter
import dev.frost819.newbv.biliapi.util.VideoIdParser
import dev.frost819.newbv.core.log.Loggers
import dev.frost819.newbv.data.datastore.Prefs

private val logger = Loggers.get("VideoNavigation")

/**
 * 视频卡统一导航入口。
 *
 * 按优先级决定目标：
 * 1. **番剧**（有有效 EP ID）→ 番剧详情页（[PgcFeatureRoute]）
 * 2. **普通视频** + `forceDetail || showVideoInfo` → 视频详情页（[VideoDetailRoute]）
 * 3. **普通视频** + 直进播放 → 播放器（[VideoPlayerRoute]，见 [navigateToVideoPlayer]）
 *
 * @param data 卡片数据（含 aid/cid/bvid/epid/title/cover）
 * @param forceDetail 强制进入详情页（用于卡片的“详情”操作，忽略 `showVideoInfo`）
 */
fun NavController.navigateFromVideoCard(
    data: VideoCardData,
    forceDetail: Boolean = false,
) {
    logger.info {
        "[CARD] click aid=${data.avid}, cid=${data.cid ?: 0L}, epid=${data.epid}, title=${data.title.take(80)}"
    }
    val epid = data.epid?.takeIf { it != 0 }
    when {
        epid != null -> {
            navigate(PgcFeatureRoute(epid = epid.toLong()))
        }

        forceDetail || Prefs.showVideoInfo -> {
            navigate(VideoDetailRoute(aid = data.avid, bvid = data.bvid))
        }

        else -> {
            navigateToVideoPlayer(
                VideoPlayerRoute(
                    aid = data.avid,
                    cid = data.cid ?: 0L,
                    bvid = data.bvid,
                    title = data.title,
                    cover = data.cover,
                ),
            )
        }
    }
}

/**
 * 打开视频播放器的统一入口，保证同一时刻只有一个活播放器。
 *
 * 1. 栈顶下方紧邻着未被取代、且正在播放同一视频的播放器时（典型：播放器 → 详情 → 点“播放”），
 *    直接 [NavController.popBackStack] 回到它，不新建播放器。
 * 2. 否则正常入栈新播放器。旧播放器条目留在栈中，由新播放器组合时打上“已取代”标记
 *    并释放资源，之后回退经过它会自动穿过（见 `SupersededPlayerPassThrough`）。
 *    不使用 `popUpTo`，避免把旧播放器上方的中间页面（详情页等）一并弹掉。
 *
 * @param route 目标播放器路由
 */
fun NavController.navigateToVideoPlayer(route: VideoPlayerRoute) {
    val below = currentBackStack.value.let { it.getOrNull(it.size - 2) }
    val belowPlayer =
        below?.takeIf { it.destination.hasRoute<VideoPlayerRoute>() }?.let {
            PlayerEntryInfo(
                superseded = it.isPlayerSuperseded(),
                aid = it.playerCurrentAid(),
                cid = it.playerCurrentCid(),
            )
        }
    if (canReturnToExistingPlayer(belowPlayer, route.aid, route.cid)) {
        logger.info { "[NAV] reuse live player aid=${route.aid}, cid=${route.cid}" }
        popBackStack()
        return
    }
    navigate(route) {
        launchSingleTop = true
    }
}

/**
 * 播放器条目的状态快照，供 [canReturnToExistingPlayer] 判定（与 Android 类型解耦以便单测）。
 *
 * @param superseded 是否已被新播放器取代
 * @param aid 当前播放的 aid
 * @param cid 当前播放的 cid
 */
internal data class PlayerEntryInfo(
    val superseded: Boolean,
    val aid: Long,
    val cid: Long,
)

/**
 * 判定能否直接返回到栈顶下方紧邻的播放器，而不是新建播放器。
 *
 * 仅限“紧邻栈顶下方”：再深的播放器要回去必须弹掉中间页面，会回到 `popUpTo` 的老问题。
 *
 * @param below 栈顶下方紧邻的条目；不是播放器时为 null
 * @param targetAid 目标视频 aid
 * @param targetCid 目标视频 cid，0 表示未指定分 P
 */
internal fun canReturnToExistingPlayer(
    below: PlayerEntryInfo?,
    targetAid: Long,
    targetCid: Long,
): Boolean {
    if (below == null || below.superseded) return false
    if (below.aid != targetAid) return false
    return targetCid == 0L || targetCid == below.cid
}

/**
 * 播放器内“打开视频详情”导航。
 *
 * 始终在播放器之上新建视频详情页并保留播放器，返回后可继续播放。
 * 无论播放器下层是什么页面（首页、详情页等），都再开一个详情页，
 * 避免回退到旧详情页而丢掉当前正在播放的播放器。
 *
 * @param aid 当前播放视频的 AV 号
 */
fun NavController.navigateToVideoDetailFromPlayer(aid: Long) {
    navigate(VideoDetailRoute(aid = aid)) {
        launchSingleTop = true
    }
}

/**
 * 尝试把用户输入当作视频 ID 直达详情页。
 *
 * 支持 BV 号、AV 号与 B 站视频链接（见 [VideoIdParser]）。命中时直接打开
 * 视频详情页，跳过搜索接口——这类输入用搜索结果反而要多点一次。
 *
 * @param input 搜索框中用户输入的内容。
 * @return true 表示已识别为视频 ID 并完成导航；false 表示应回退到普通搜索。
 */
fun NavController.navigateToVideoById(input: String): Boolean {
    val bvid = VideoIdParser.parseBvid(input) ?: return false
    val aid = AvBvConverter.bv2av(bvid)
    logger.info { "[CARD] search by video id input=${input.take(60)} bvid=$bvid aid=$aid" }
    navigate(VideoDetailRoute(aid = aid, bvid = bvid)) {
        launchSingleTop = true
    }
    return true
}
