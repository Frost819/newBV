package dev.frost819.newbv.app.ui.screen.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.testing.TestNavHostController
import androidx.navigation.toRoute
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.frost819.newbv.app.ui.navigation.HomeRoute
import dev.frost819.newbv.app.ui.navigation.VideoDetailRoute
import dev.frost819.newbv.app.ui.navigation.VideoPlayerRoute
import dev.frost819.newbv.app.ui.navigation.navigateToVideoPlayer
import dev.frost819.newbv.app.viewmodel.player.isPlayerSuperseded
import dev.frost819.newbv.app.viewmodel.player.recordPlayerCurrent
import kotlinx.serialization.Serializable
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 播放器墓碑化路由的插桩测试（`TestNavHostController`，不依赖真实播放器）。
 *
 * 播放器目的地用 [FakePlayer] 代替：复用真实的 [markOtherPlayersSuperseded] /
 * [SupersededPlayerPassThrough] / [PlayerSessionRegistry] 与 [navigateToVideoPlayer]，
 * 释放动作换成计数器。
 */
@RunWith(AndroidJUnit4::class)
class PlayerSupersedeNavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var navController: TestNavHostController
    private val releasedCids = mutableListOf<Long>()
    private var probeViewModel: ProbeViewModel? = null

    @Before
    fun setup() {
        composeRule.setContent {
            navController =
                TestNavHostController(ApplicationProvider.getApplicationContext()).apply {
                    navigatorProvider.addNavigator(ComposeNavigator())
                }
            NavHost(navController = navController, startDestination = HomeRoute) {
                composable<HomeRoute> {}
                composable<VideoDetailRoute> {}
                composable<HandleProbeRoute> { probeViewModel = viewModel<ProbeViewModel>() }
                composable<VideoPlayerRoute> { entry ->
                    if (entry.isPlayerSuperseded()) {
                        SupersededPlayerPassThrough(navController, entry)
                    } else {
                        FakePlayer(navController, entry)
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun FakePlayer(
        navController: NavController,
        entry: NavBackStackEntry,
    ) {
        val route = entry.toRoute<VideoPlayerRoute>()
        LaunchedEffect(entry.id) {
            PlayerSessionRegistry.register(entry) { releasedCids += route.cid }
            entry.recordPlayerCurrent(route.aid, route.cid)
            navController.markOtherPlayersSuperseded(entry.id)
        }
    }

    private fun navigate(block: () -> Unit) {
        composeRule.runOnUiThread(block)
        composeRule.waitForIdle()
    }

    private fun playerEntries(): List<NavBackStackEntry> =
        navController.currentBackStack.value.filter { it.destination.hasRoute<VideoPlayerRoute>() }

    private fun backStackRoutes(): List<String> =
        navController.currentBackStack.value
            .filter { it.destination.hasRoute<VideoPlayerRoute>() || it.destination.hasRoute<VideoDetailRoute>() }
            .map { if (it.destination.hasRoute<VideoPlayerRoute>()) "player" else "detail" }

    @Test
    fun newPlayer_keepsMiddlePages_andSupersedesOnlyOldPlayer() {
        navigate { navController.navigate(VideoDetailRoute(aid = 1)) }
        navigate { navController.navigateToVideoPlayer(VideoPlayerRoute(aid = 1, cid = 10)) }
        navigate { navController.navigate(VideoDetailRoute(aid = 1)) }
        navigate { navController.navigate(VideoDetailRoute(aid = 2)) }
        navigate { navController.navigateToVideoPlayer(VideoPlayerRoute(aid = 2, cid = 20)) }

        assertThat(backStackRoutes()).containsExactly("detail", "player", "detail", "detail", "player").inOrder()
        val players = playerEntries()
        assertThat(players[0].isPlayerSuperseded()).isTrue()
        assertThat(players[1].isPlayerSuperseded()).isFalse()
    }

    @Test
    fun newPlayer_releasesOnlyTheSupersededPlayer() {
        navigate { navController.navigateToVideoPlayer(VideoPlayerRoute(aid = 1, cid = 10)) }
        assertThat(releasedCids).isEmpty()

        navigate { navController.navigate(VideoDetailRoute(aid = 2)) }
        navigate { navController.navigateToVideoPlayer(VideoPlayerRoute(aid = 2, cid = 20)) }

        assertThat(releasedCids).containsExactly(10L)
    }

    @Test
    fun back_passesThroughSupersededPlayer_andLeavesNoResidue() {
        navigate { navController.navigate(VideoDetailRoute(aid = 1)) }
        navigate { navController.navigateToVideoPlayer(VideoPlayerRoute(aid = 1, cid = 10)) }
        navigate { navController.navigate(VideoDetailRoute(aid = 2)) }
        navigate { navController.navigateToVideoPlayer(VideoPlayerRoute(aid = 2, cid = 20)) }

        navigate { navController.popBackStack() } // 播放器 B
        navigate { navController.popBackStack() } // 详情 A'

        // 回到已取代的播放器 A 后应自动穿过，落在详情 A
        assertThat(navController.currentBackStackEntry?.destination?.hasRoute<VideoDetailRoute>()).isTrue()
        assertThat(navController.currentBackStackEntry?.toRoute<VideoDetailRoute>()?.aid).isEqualTo(1L)
        assertThat(playerEntries()).isEmpty()
    }

    @Test
    fun sameVideo_fromDetailAboveLivePlayer_returnsWithoutNewEntry() {
        navigate { navController.navigateToVideoPlayer(VideoPlayerRoute(aid = 1, cid = 10)) }
        navigate { navController.navigate(VideoDetailRoute(aid = 1)) }
        val before = navController.currentBackStack.value.size

        navigate { navController.navigateToVideoPlayer(VideoPlayerRoute(aid = 1, cid = 10)) }

        assertThat(navController.currentBackStack.value.size).isEqualTo(before - 1)
        assertThat(navController.currentBackStackEntry?.destination?.hasRoute<VideoPlayerRoute>()).isTrue()
        assertThat(playerEntries().single().isPlayerSuperseded()).isFalse()
    }

    @Test
    fun sameAidDifferentCid_createsNewPlayer_andSupersedesOld() {
        navigate { navController.navigateToVideoPlayer(VideoPlayerRoute(aid = 1, cid = 10)) }
        navigate { navController.navigate(VideoDetailRoute(aid = 1)) }

        navigate { navController.navigateToVideoPlayer(VideoPlayerRoute(aid = 1, cid = 11)) }

        val players = playerEntries()
        assertThat(players).hasSize(2)
        assertThat(players[0].isPlayerSuperseded()).isTrue()
        assertThat(players[1].isPlayerSuperseded()).isFalse()
    }

    @Test
    fun entrySavedStateHandle_isNotTheViewModelSavedStateHandle() {
        navigate { navController.navigate(HandleProbeRoute) }
        val entryHandle = navController.currentBackStackEntry?.savedStateHandle
        val viewModelHandle = probeViewModel?.savedStateHandle

        // 条目句柄写入不会通知 ViewModel 句柄，释放不能靠 SavedStateHandle 中转
        assertThat(viewModelHandle).isNotNull()
        assertThat(viewModelHandle).isNotSameInstanceAs(entryHandle)
        entryHandle?.set(KEY_PROBE, true)
        assertThat(viewModelHandle?.get<Boolean>(KEY_PROBE)).isNull()
    }
}

private const val KEY_PROBE = "probe"

@Serializable
private data object HandleProbeRoute

private class ProbeViewModel(
    val savedStateHandle: SavedStateHandle,
) : ViewModel()
