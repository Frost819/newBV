package dev.frost819.newbv.app.ui.screen.player

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.frost819.newbv.app.ui.component.PlaceholderScreen
import dev.frost819.newbv.app.ui.navigation.LivePlayerRoute
import dev.frost819.newbv.app.ui.navigation.SeasonPlayerRoute
import dev.frost819.newbv.app.ui.navigation.VideoPlayerRoute
import dev.frost819.newbv.app.ui.state.live.LivePlayerState
import dev.frost819.newbv.app.ui.state.player.PlayerState
import dev.frost819.newbv.app.viewmodel.player.DanmakuViewModel
import dev.frost819.newbv.app.viewmodel.player.PlayerViewModel
import dev.frost819.newbv.app.viewmodel.player.SubtitleViewModel
import dev.frost819.newbv.app.viewmodel.player.VideoListViewModel
import dev.frost819.newbv.app.viewmodel.player.isPlayerSuperseded
import dev.frost819.newbv.app.viewmodel.player.markPlayerSuperseded
import dev.frost819.newbv.app.viewmodel.player.recordPlayerCurrent
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * 视频播放器页面注册。
 *
 * 同一时刻只允许一个活播放器：新播放器入栈后会把栈中其它播放器条目标记为
 * 「已被取代」并释放其资源（见 `PlayerSupersede.kt`），已取代的条目再回到栈顶时
 * 由 [SupersededPlayerPassThrough] 直接穿过。活播放器走 [VideoPlayerEntry]。
 */
fun NavGraphBuilder.videoPlayerScreen(navController: NavController) {
    composable<VideoPlayerRoute>(
        popEnterTransition = { if (targetState.isPlayerSuperseded()) EnterTransition.None else null },
        popExitTransition = { if (initialState.isPlayerSuperseded()) ExitTransition.None else null },
    ) { backStackEntry ->
        // 标记检查必须先于任何 hiltViewModel()，避免进程恢复后为已取代条目白白创建 ViewModel
        if (backStackEntry.isPlayerSuperseded()) {
            SupersededPlayerPassThrough(navController, backStackEntry)
        } else {
            VideoPlayerEntry(navController, backStackEntry)
        }
    }
}

/**
 * 已被新播放器取代的播放器条目：不绘制任何内容，回到栈顶后立即弹出，等价于回退时跳过它。
 *
 * **不铺任何背景色**：这里只在弹出前短暂停一帧，铺色（无论是黑色还是主题色）都会让
 * 下层页面在浅色/深色主题下闪一下；留空则透出应用窗口背景，与前后页面同色。
 *
 * 不接入 [PlayerWindowEffect]，避免穿过时系统栏闪烁。仅当本条目确实位于栈顶才弹出，
 * 防止转场期间误弹其它条目。
 */
@Composable
internal fun SupersededPlayerPassThrough(
    navController: NavController,
    backStackEntry: NavBackStackEntry,
) {
    LaunchedEffect(backStackEntry.id) {
        if (navController.currentBackStackEntry?.id == backStackEntry.id) {
            navController.popBackStack()
        }
    }
}

/**
 * 把回退栈中除 [selfId] 外的所有播放器条目标记为已被取代，并触发它们登记的资源释放。
 *
 * @param selfId 保持存活的播放器条目 id
 */
internal fun NavController.markOtherPlayersSuperseded(selfId: String) {
    currentBackStack.value
        .filter { it.id != selfId && it.destination.hasRoute<VideoPlayerRoute>() }
        .forEach {
            it.markPlayerSuperseded()
            PlayerSessionRegistry.release(it)
        }
}

/** 活播放器条目：持有播放相关 ViewModel，初始化并渲染 [VideoPlayerScreen]。 */
@Composable
private fun VideoPlayerEntry(
    navController: NavController,
    backStackEntry: NavBackStackEntry,
) {
    val route = backStackEntry.toRoute<VideoPlayerRoute>()
    val context = LocalContext.current
    val playerViewModel: PlayerViewModel = hiltViewModel()
    val danmakuViewModel: DanmakuViewModel = hiltViewModel()
    val subtitleViewModel: SubtitleViewModel = hiltViewModel()
    val videoListViewModel: VideoListViewModel = hiltViewModel()

    // 登记本条目的释放回调，再取代栈中其它播放器。条目句柄与 ViewModel 的句柄不是同一份，
    // 写标记通知不到 ViewModel，旧条目的播放器与弹幕引擎只能经 PlayerSessionRegistry 释放。
    // 放在播放器侧而非 navigate 入口，可兜住任何绕过 navigateToVideoPlayer 的导航
    LaunchedEffect(backStackEntry.id) {
        PlayerSessionRegistry.register(backStackEntry) {
            playerViewModel.detachPlayer()
            danmakuViewModel.release()
        }
        navController.markOtherPlayersSuperseded(backStackEntry.id)
    }

    // 播放器内切集不改路由参数，当前 aid/cid 回写到条目供「同视频快捷返回」判定
    LaunchedEffect(backStackEntry.id) {
        backStackEntry.recordPlayerCurrent(route.aid, route.cid)
        playerViewModel.uiState
            .map { it.aid to it.cid }
            .filter { (aid, _) -> aid != 0L }
            .distinctUntilChanged()
            .collect { (aid, cid) -> backStackEntry.recordPlayerCurrent(aid, cid) }
    }

    // 初始化播放器状态 + 加载视频资源（顺序执行，避免竞态）
    LaunchedEffect(route.aid) {
        // 返回本页时播放器仍在 ViewModel 中，跳过重复加载以保留进度
        if (playerViewModel.isSessionStarted) return@LaunchedEffect
        // 1. 设置播放状态（aid/cid/title 等）
        playerViewModel.init(
            aid = route.aid,
            cid = route.cid,
            epid = route.epid?.toInt(),
            title = route.title,
            lastPlayed = 0,
            fromSeason = false,
            subType = 0,
            seasonId = 0,
            authorName = "",
        )
        // 2. 设置当前视频 aid（过滤 repository 数据，防止叠加打开错位）
        videoListViewModel.setCurrentAid(route.aid)
        // 3. 初始化 ExoPlayer（同步，确保 videoPlayer 就绪）
        playerViewModel.initVideoPlayer(context)
        // 4. 初始化弹幕播放器
        danmakuViewModel.init()
        // 5. 加载视频详情（获取正确 cid、相关视频、历史进度）
        //    仅当历史 cid 与当前 cid 一致时才应用断点续播
        playerViewModel.loadVideoDetail(route.aid, route.bvid)
        // 6. 使用正确的 cid 加载弹幕、字幕（route.cid 可能为 0，需从详情获取）
        //    弹幕分段加载按历史进度（秒 → 毫秒）定位初始分段
        val actualCid = playerViewModel.uiState.value.cid
        danmakuViewModel.loadDanmaku(
            aid = route.aid,
            cid = actualCid,
            initialPositionMs =
                playerViewModel.uiState.value.lastPlayed
                    .toLong() * 1000,
        )
        danmakuViewModel.loadDanmakuMask()
        subtitleViewModel.loadSubtitleList(route.aid, actualCid)
        // 7. 获取播放地址并开始播放
        playerViewModel.markSessionStarted()
        playerViewModel.loadVideoWithResources()
    }

    // 离开页面（如打开详情/UP 主空间）时暂停并取消待执行的自动连播；
    // 播放器与弹幕保留在 ViewModel 中，返回后保持暂停（issue #346）
    DisposableEffect(Unit) {
        onDispose {
            playerViewModel.onPlayerPageInactive()
            danmakuViewModel.pause()
        }
    }

    // 全屏 + 隐藏系统栏，并按播放状态保持屏幕常亮（issue #283）
    val playerUiState by playerViewModel.uiState.collectAsState()
    PlayerWindowEffect(
        keepScreenOn = playerUiState.playerState == PlayerState.Playing || playerUiState.isBuffering,
    )

    VideoPlayerScreen(
        navController = navController,
        playerViewModel = playerViewModel,
        danmakuViewModel = danmakuViewModel,
        subtitleViewModel = subtitleViewModel,
        videoListViewModel = videoListViewModel,
    )
}

fun NavGraphBuilder.seasonPlayerScreen(navController: NavController) {
    composable<SeasonPlayerRoute> { backStackEntry ->
        val route = backStackEntry.toRoute<SeasonPlayerRoute>()
        PlaceholderScreen(title = "Season Player (epid=${route.epid}, sid=${route.sid})")
    }
}

fun NavGraphBuilder.livePlayerScreen(navController: NavController) {
    composable<LivePlayerRoute> { backStackEntry ->
        val route = backStackEntry.toRoute<LivePlayerRoute>()
        val context = LocalContext.current
        val viewModel: dev.frost819.newbv.app.viewmodel.live.LivePlayerViewModel = hiltViewModel()
        val danmakuViewModel: DanmakuViewModel = hiltViewModel()

        LaunchedEffect(route.roomId) {
            viewModel.init(
                roomId = route.roomId,
                title = route.title,
                cover = route.cover,
            )
            danmakuViewModel.init()
            viewModel.initVideoPlayer(context)
            viewModel.loadLive(
                roomId = route.roomId,
                danmakuPlayer = danmakuViewModel.danmakuPlayer,
            )
        }

        DisposableEffect(Unit) {
            onDispose {
                viewModel.detachPlayer()
                danmakuViewModel.release()
            }
        }

        // 全屏 + 隐藏系统栏，并按播放状态保持屏幕常亮（issue #283）
        val liveUiState by viewModel.uiState.collectAsState()
        PlayerWindowEffect(
            keepScreenOn = liveUiState.playerState == LivePlayerState.Playing || liveUiState.isBuffering,
        )

        LivePlayerScreen(
            navController = navController,
            viewModel = viewModel,
            danmakuViewModel = danmakuViewModel,
        )
    }
}

/**
 * 播放器页面通用窗口效果。
 *
 * 进入时全屏 + 隐藏系统栏，离开时恢复系统栏；播放/缓冲期间
 * 添加 [WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON]，暂停/结束/出错后清除，
 * 使暂停后可正常进入系统屏保，且离开播放页时兜底清除避免常亮泄漏。
 *
 * 全屏与常亮拆成两个 [DisposableEffect]：全屏仅在进入/离开时切换，
 * 常亮随 [keepScreenOn] 变化，避免暂停时反复 show/hide 系统栏造成闪烁。
 *
 * @param keepScreenOn 是否需要保持屏幕常亮。
 */
@Composable
private fun PlayerWindowEffect(keepScreenOn: Boolean) {
    val window = (LocalContext.current as? Activity)?.window

    // 全屏 + 隐藏系统栏
    DisposableEffect(window) {
        window?.let {
            WindowCompat.setDecorFitsSystemWindows(it, false)
            WindowInsetsControllerCompat(it, it.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        onDispose {
            window?.let {
                WindowCompat.setDecorFitsSystemWindows(it, true)
                WindowInsetsControllerCompat(it, it.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // 播放/缓冲期间保持屏幕常亮
    DisposableEffect(window, keepScreenOn) {
        if (keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}
