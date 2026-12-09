package dev.frost819.newbv.app.viewmodel.player

import androidx.compose.runtime.MutableState
import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import dev.frost819.newbv.app.data.VideoInfoRepository
import dev.frost819.newbv.app.data.VideoSharedState
import dev.frost819.newbv.app.entity.player.VideoAspectRatio
import dev.frost819.newbv.app.entity.player.VideoListItem
import dev.frost819.newbv.app.ui.action.player.MediaProfileSettingAction
import dev.frost819.newbv.app.ui.state.player.MediaProfileState
import dev.frost819.newbv.app.ui.state.player.PlayerState
import dev.frost819.newbv.app.ui.state.player.PlayerUiEffect
import dev.frost819.newbv.app.ui.state.player.PlayerUiState
import dev.frost819.newbv.app.util.PlaybackCandidate
import dev.frost819.newbv.app.util.PlayerConstants
import dev.frost819.newbv.app.util.VideoCapabilityProvider
import dev.frost819.newbv.biliapi.entity.DashAudio
import dev.frost819.newbv.biliapi.entity.DashVideo
import dev.frost819.newbv.biliapi.entity.PlayData
import dev.frost819.newbv.biliapi.entity.user.Author
import dev.frost819.newbv.biliapi.entity.video.Dimension
import dev.frost819.newbv.biliapi.entity.video.RelatedVideo
import dev.frost819.newbv.biliapi.entity.video.VideoDetail
import dev.frost819.newbv.biliapi.entity.video.VideoPage
import dev.frost819.newbv.biliapi.repositories.AuthRepository
import dev.frost819.newbv.biliapi.repositories.CoinRepository
import dev.frost819.newbv.biliapi.repositories.FavoriteRepository
import dev.frost819.newbv.biliapi.repositories.LikeRepository
import dev.frost819.newbv.biliapi.repositories.OneClickTripleActionRepository
import dev.frost819.newbv.biliapi.repositories.VideoPlayRepository
import dev.frost819.newbv.data.datastore.ActionAfterPlay
import dev.frost819.newbv.data.datastore.Audio
import dev.frost819.newbv.data.datastore.PlaySpeed
import dev.frost819.newbv.data.datastore.Prefs
import dev.frost819.newbv.data.datastore.Resolution
import dev.frost819.newbv.data.datastore.VideoCodec
import dev.frost819.newbv.player.AbstractVideoPlayer
import dev.frost819.newbv.player.CdnSelector
import dev.frost819.newbv.player.VideoPlayerListener
import dev.frost819.newbv.player.impl.exo.ExoPlayerFactory
import dev.frost819.newbv.player.impl.exo.MediaRequestHeaders
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.suspendCoroutine
import dev.frost819.newbv.biliapi.entity.ApiType as BiliApiType
import dev.frost819.newbv.data.datastore.ApiType as DataApiType

/**
 * [PlayerViewModel] 的单元测试。
 *
 * 验证播放器状态管理、播放控制、切集逻辑、播放结束动作、
 * 监听器回调等核心功能。
 *
 * 使用 MockK mock 所有 Repository 和播放器实例，
 * Prefs 通过 mockkObject 模拟。videoPlayer 和 videoPlayerListener
 * 通过反射设置/获取（因为它们有 private setter / 是 private 字段）。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PlayerViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var videoPlayRepository: VideoPlayRepository
    private lateinit var videoInfoRepository: VideoInfoRepository
    private lateinit var authRepository: AuthRepository
    private lateinit var exoPlayerFactory: ExoPlayerFactory
    private lateinit var videoCapabilityProvider: VideoCapabilityProvider
    private lateinit var likeRepository: LikeRepository
    private lateinit var coinRepository: CoinRepository
    private lateinit var favoriteRepository: FavoriteRepository
    private lateinit var oneClickTripleActionRepository: OneClickTripleActionRepository
    private lateinit var cdnSelector: CdnSelector
    private lateinit var viewModel: PlayerViewModel
    private lateinit var mockPlayer: AbstractVideoPlayer

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        videoPlayRepository = mockk(relaxed = true)
        videoInfoRepository = mockk(relaxed = true)
        authRepository = mockk(relaxed = true)
        exoPlayerFactory = mockk()
        videoCapabilityProvider = mockk()
        every { videoCapabilityProvider.isDecodable(any()) } returns true
        likeRepository = mockk(relaxed = true)
        coinRepository = mockk(relaxed = true)
        favoriteRepository = mockk(relaxed = true)
        oneClickTripleActionRepository = mockk(relaxed = true)
        cdnSelector = mockk(relaxed = true)

        mockkObject(Prefs)
        every { Prefs.apiType } returns DataApiType.Web
        every { Prefs.defaultQuality } returns Resolution.R1080P
        every { Prefs.defaultVideoCodec } returns VideoCodec.AVC
        every { Prefs.defaultAudio } returns Audio.A192K
        every { Prefs.incognitoMode } returns true
        every { Prefs.actionAfterPlay } returns ActionAfterPlay.Pause
        every { Prefs.defaultPlaySpeed } returns PlaySpeed.X1
        every { Prefs.enableSoftwareVideoDecoder } returns false
        every { Prefs.autoSelectCdn } returns false

        mockPlayer = mockk(relaxed = true)

        every { videoInfoRepository.videoList } returns MutableStateFlow(emptyList())
        every { videoInfoRepository.relatedVideos } returns MutableStateFlow(emptyList())
        every { videoInfoRepository.videoDetail } returns MutableStateFlow(null)
        every { videoInfoRepository.videoSharedState } returns MutableStateFlow(null)

        viewModel =
            PlayerViewModel(
                videoPlayRepository = videoPlayRepository,
                videoInfoRepository = videoInfoRepository,
                authRepository = authRepository,
                exoPlayerFactory = exoPlayerFactory,
                videoCapabilityProvider = videoCapabilityProvider,
                likeRepository = likeRepository,
                coinRepository = coinRepository,
                favoriteRepository = favoriteRepository,
                oneClickTripleActionRepository = oneClickTripleActionRepository,
                cdnSelector = cdnSelector,
            )
    }

    @AfterEach
    fun tearDown() {
        runCatching { viewModel.viewModelScope.cancel() }
        unmockkObject(Prefs)
        Dispatchers.resetMain()
    }

    // ── Helpers ──────────────────────────────────────────────

    /**
     * Set the videoPlayer field via reflection.
     *
     * videoPlayer is `var by mutableStateOf(null) private set`,
     * so we access the Compose delegate field and set its value directly.
     */
    private fun setVideoPlayer(player: AbstractVideoPlayer?) {
        val field = PlayerViewModel::class.java.getDeclaredField("videoPlayer${'$'}delegate")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val delegate = field.get(viewModel) as MutableState<AbstractVideoPlayer?>
        delegate.value = player
    }

    /**
     * Get the private videoPlayerListener field via reflection.
     *
     * The listener is a `private val` anonymous object implementing [VideoPlayerListener].
     */
    private fun getVideoPlayerListener(): VideoPlayerListener {
        val field = PlayerViewModel::class.java.getDeclaredField("videoPlayerListener")
        field.isAccessible = true
        return field.get(viewModel) as VideoPlayerListener
    }

    /**
     * Update _uiState directly via reflection, for test setup.
     */
    private fun updateUiState(transform: (PlayerUiState) -> PlayerUiState) {
        val field = PlayerViewModel::class.java.getDeclaredField("_uiState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val state = field.get(viewModel) as MutableStateFlow<PlayerUiState>
        state.value = transform(state.value)
    }

    // ── init tests ───────────────────────────────────────────

    @Test
    fun `init sets uiState with correct values`() {
        // init's state update is synchronous; no runTest needed to avoid
        // the infinite clock updater coroutine hanging runTest's scheduler drain
        viewModel.init(
            aid = 100L,
            cid = 200L,
            epid = 300,
            title = "Test Video",
            lastPlayed = 60,
            fromSeason = false,
            subType = 0,
            seasonId = 0,
            authorMid = 999L,
            authorName = "TestUP",
        )

        val state = viewModel.uiState.value
        assertThat(state.aid).isEqualTo(100L)
        assertThat(state.cid).isEqualTo(200L)
        assertThat(state.epid).isEqualTo(300)
        assertThat(state.title).isEqualTo("Test Video")
        assertThat(state.lastPlayed).isEqualTo(60)
        assertThat(state.fromSeason).isFalse()
        assertThat(state.authorMid).isEqualTo(999L)
        assertThat(state.authorName).isEqualTo("TestUP")
    }

    @Test
    fun `init with zero epid sets epid to null`() {
        viewModel.init(
            aid = 1L,
            cid = 2L,
            epid = 0,
            title = "Test",
            lastPlayed = 0,
            fromSeason = false,
            subType = 0,
            seasonId = 0,
            authorName = "UP",
        )

        assertThat(viewModel.uiState.value.epid).isNull()
    }

    @Test
    fun `init with null epid keeps epid null`() {
        viewModel.init(
            aid = 1L,
            cid = 2L,
            epid = null,
            title = "Test",
            lastPlayed = 0,
            fromSeason = false,
            subType = 0,
            seasonId = 0,
            authorName = "UP",
        )

        assertThat(viewModel.uiState.value.epid).isNull()
    }

    // ── togglePlayPause tests ────────────────────────────────

    @Test
    fun `togglePlayPause pauses when playing`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { mockPlayer.isPlaying } returns true

            viewModel.togglePlayPause()

            verify { mockPlayer.pause() }
        }

    @Test
    fun `togglePlayPause starts when paused`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { mockPlayer.isPlaying } returns false

            viewModel.togglePlayPause()

            verify { mockPlayer.start() }
        }

    @Test
    fun `togglePlayPause does nothing when player is null`() =
        runTest(testDispatcher) {
            viewModel.togglePlayPause()
        }

    // ── seekToTime test ──────────────────────────────────────

    @Test
    fun `seekToTime updates seekerState`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)

            viewModel.seekToTime(5000L)

            verify { mockPlayer.seekTo(5000L) }
            assertThat(viewModel.seekerState.value.currentTime).isEqualTo(5000L)
        }

    // ── backToStart test ─────────────────────────────────────

    @Test
    fun `backToStart seeks to 0 and clears showBackToStart`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            updateUiState { it.copy(showBackToStart = true) }

            viewModel.backToStart()

            verify { mockPlayer.seekTo(0) }
            assertThat(viewModel.uiState.value.showBackToStart).isFalse()
        }

    // ── playNewVideo tests ──────────────────────────────────

    @Test
    fun `playNewVideo clears playData and resets UI state`() =
        runTest(testDispatcher) {
            coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } coAnswers {
                delay(Long.MAX_VALUE)
                error("unreachable")
            }

            viewModel.playNewVideo(VideoListItem(aid = 10, cid = 20, title = "New Video"))

            val state = viewModel.uiState.value
            assertThat(state.aid).isEqualTo(10L)
            assertThat(state.cid).isEqualTo(20L)
            assertThat(state.title).isEqualTo("New Video")
            assertThat(state.isBuffering).isTrue()
            assertThat(state.availableQuality).isEmpty()
            assertThat(state.videoShot).isNull()
            assertThat(state.lastPlayed).isEqualTo(0)
        }

    @Test
    fun `playNewVideo emits videoSwitchEvent`() =
        runTest(testDispatcher) {
            coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } coAnswers {
                delay(Long.MAX_VALUE)
                error("unreachable")
            }

            viewModel.videoSwitchEvent.test {
                viewModel.playNewVideo(VideoListItem(aid = 10, cid = 20, title = "New Video"))
                advanceUntilIdle()

                val event = awaitItem()
                assertThat(event.aid).isEqualTo(10L)
                assertThat(event.cid).isEqualTo(20L)
            }
        }

    @Test
    fun `playNewVideo pauses old player`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } coAnswers {
                delay(Long.MAX_VALUE)
                error("unreachable")
            }

            viewModel.playNewVideo(VideoListItem(aid = 10, cid = 20, title = "New"))

            verify { mockPlayer.pause() }
        }

    @Test
    fun `playNewVideo applies author from list item immediately`() =
        runTest(testDispatcher) {
            coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } coAnswers {
                delay(Long.MAX_VALUE)
                error("unreachable")
            }

            viewModel.playNewVideo(
                VideoListItem(
                    aid = 10,
                    cid = 20,
                    title = "New",
                    authorMid = 555L,
                    authorName = "卡片UP",
                ),
            )

            val state = viewModel.uiState.value
            assertThat(state.authorMid).isEqualTo(555L)
            assertThat(state.authorName).isEqualTo("卡片UP")
        }

    @Test
    fun `playNewVideo overrides author with loaded detail`() =
        runTest(testDispatcher) {
            coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } coAnswers {
                delay(Long.MAX_VALUE)
                error("unreachable")
            }
            val detail = fakeVideoDetail(cid = 20L)
            every { detail.aid } returns 10L
            every { detail.author } returns Author(mid = 777L, name = "详情UP", face = "")
            every { videoInfoRepository.videoDetail } returns MutableStateFlow(detail)

            viewModel.playNewVideo(
                VideoListItem(
                    aid = 10,
                    cid = 20,
                    title = "New",
                    authorMid = 555L,
                    authorName = "卡片UP",
                ),
            )
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.authorMid).isEqualTo(777L)
            assertThat(state.authorName).isEqualTo("详情UP")
        }

    @Test
    fun `playNewVideo clears stale author when list item has none`() =
        runTest(testDispatcher) {
            coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } coAnswers {
                delay(Long.MAX_VALUE)
                error("unreachable")
            }
            initSession(aid = 1, cid = 2)

            viewModel.playNewVideo(VideoListItem(aid = 10, cid = 20, title = "New"))

            // 详情返回前不能沿用上一个视频的 UP 主，否则“UP 主页”会跳错人
            val state = viewModel.uiState.value
            assertThat(state.authorMid).isEqualTo(0L)
            assertThat(state.authorName).isEmpty()
            viewModel.viewModelScope.cancel()
        }

    // ── online watching polling tests ────────────────────────

    /**
     * 初始化 ViewModel 并进入播放会话（会启动时钟与在线人数观察者任务）。
     */
    private fun initSession(
        aid: Long,
        cid: Long,
    ) {
        viewModel.init(
            aid = aid,
            cid = cid,
            epid = null,
            title = "Video",
            lastPlayed = 0,
            fromSeason = false,
            subType = 0,
            seasonId = 0,
            authorMid = 1L,
            authorName = "UP",
        )
    }

    @Test
    fun `init fetches online watching immediately when cid ready`() =
        runTest(testDispatcher) {
            coEvery { videoInfoRepository.getOnlineWatchingText(any(), any(), any()) } returns "9.4万+"

            initSession(aid = 10, cid = 20)
            runCurrent()

            assertThat(viewModel.uiState.value.onlineWatching).isEqualTo("9.4万+")
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `online watching refreshes periodically every 60s`() =
        runTest(testDispatcher) {
            var calls = 0
            coEvery { videoInfoRepository.getOnlineWatchingText(any(), any(), any()) } coAnswers {
                calls++
                "count$calls"
            }

            initSession(aid = 10, cid = 20)
            runCurrent()
            assertThat(viewModel.uiState.value.onlineWatching).isEqualTo("count1")

            advanceTimeBy(60_000L)
            runCurrent()
            assertThat(viewModel.uiState.value.onlineWatching).isEqualTo("count2")

            advanceTimeBy(60_000L)
            runCurrent()
            assertThat(viewModel.uiState.value.onlineWatching).isEqualTo("count3")
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `online watching keeps previous text on refresh failure`() =
        runTest(testDispatcher) {
            var calls = 0
            coEvery { videoInfoRepository.getOnlineWatchingText(any(), any(), any()) } coAnswers {
                calls++
                if (calls == 1) "9.4万+" else throw RuntimeException("network error")
            }

            initSession(aid = 10, cid = 20)
            runCurrent()
            assertThat(viewModel.uiState.value.onlineWatching).isEqualTo("9.4万+")

            advanceTimeBy(60_000L)
            runCurrent()
            assertThat(viewModel.uiState.value.onlineWatching).isEqualTo("9.4万+")
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `playNewVideo clears online watching then refetches for new cid instantly`() =
        runTest(testDispatcher) {
            coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } coAnswers {
                delay(Long.MAX_VALUE)
                error("unreachable")
            }
            var calls = 0
            coEvery { videoInfoRepository.getOnlineWatchingText(any(), any(), any()) } coAnswers {
                calls++
                "count$calls"
            }

            initSession(aid = 10, cid = 20)
            runCurrent()
            assertThat(viewModel.uiState.value.onlineWatching).isEqualTo("count1")

            // 切集时同步清空旧文案；cid 变化触发观察者立即拉取，无需等待刷新周期
            viewModel.playNewVideo(VideoListItem(aid = 11, cid = 21, title = "Second"))
            assertThat(viewModel.uiState.value.onlineWatching).isEmpty()

            runCurrent()
            assertThat(viewModel.uiState.value.onlineWatching).isEqualTo("count2")

            // 验证第二次请求使用的是新视频的 aid/cid
            coVerify {
                videoInfoRepository.getOnlineWatchingText(aid = 11L, cid = 21L, preferApiType = any())
            }
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `online watching skips fetch while cid not ready and fetches once it becomes valid`() =
        runTest(testDispatcher) {
            var calls = 0
            coEvery { videoInfoRepository.getOnlineWatchingText(any(), any(), any()) } coAnswers {
                calls++
                "text$calls"
            }

            initSession(aid = 10, cid = 0)
            runCurrent()
            advanceTimeBy(6_000L)
            runCurrent()
            assertThat(calls).isEqualTo(0)

            // 详情返回、cid 就绪 → 立即拉取（无固定等待）
            updateUiState { it.copy(cid = 20L) }
            runCurrent()

            assertThat(calls).isEqualTo(1)
            assertThat(viewModel.uiState.value.onlineWatching).isEqualTo("text1")
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `online watching does not refetch when unrelated state changes`() =
        runTest(testDispatcher) {
            var calls = 0
            coEvery { videoInfoRepository.getOnlineWatchingText(any(), any(), any()) } coAnswers {
                calls++
                ""
            }

            initSession(aid = 10, cid = 20)
            runCurrent()
            assertThat(calls).isEqualTo(1)

            // 标题等无关字段变化不影响 cid 去重，不应重新拉取
            updateUiState { it.copy(title = "Changed") }
            runCurrent()
            assertThat(calls).isEqualTo(1)
            viewModel.viewModelScope.cancel()
        }

    // ── updatePlaySpeed tests ────────────────────────────────

    @Test
    fun `updatePlaySpeed updates state and player`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)

            viewModel.updatePlaySpeed(1.5f)

            assertThat(viewModel.uiState.value.playSpeed).isEqualTo(1.5f)
            verify { mockPlayer.speed = 1.5f }
        }

    @Test
    fun `updatePlaySpeed with forceUpdate applies even when unchanged`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)

            viewModel.updatePlaySpeed(1f, forceUpdate = true)

            assertThat(viewModel.uiState.value.playSpeed).isEqualTo(1f)
            verify { mockPlayer.speed = 1f }
        }

    @Test
    fun `updatePlaySpeed does nothing when speed unchanged and not forced`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)

            viewModel.updatePlaySpeed(1f)

            assertThat(viewModel.uiState.value.playSpeed).isEqualTo(1f)
            verify(exactly = 0) { mockPlayer.speed = any() }
        }

    // ── toggleLoop test ──────────────────────────────────────

    @Test
    fun `toggleLoop toggles isLooping`() =
        runTest(testDispatcher) {
            assertThat(viewModel.uiState.value.isLooping).isFalse()

            viewModel.toggleLoop()
            assertThat(viewModel.uiState.value.isLooping).isTrue()

            viewModel.toggleLoop()
            assertThat(viewModel.uiState.value.isLooping).isFalse()
        }

    // ── updateVideoAspectRatio test ──────────────────────────

    @Test
    fun `updateVideoAspectRatio updates state`() =
        runTest(testDispatcher) {
            viewModel.updateVideoAspectRatio(VideoAspectRatio.FourToThree)

            assertThat(viewModel.uiState.value.aspectRatio).isEqualTo(VideoAspectRatio.FourToThree)
        }

    // ── Listener callback tests ──────────────────────────────

    @Test
    fun `onError sets PlayerState Error with user facing message`() =
        runTest(testDispatcher) {
            val listener = getVideoPlayerListener()
            updateUiState { it.copy(isBuffering = true) }

            listener.onError(RuntimeException("test error"))

            val state = viewModel.uiState.value
            assertThat(state.playerState).isInstanceOf(PlayerState.Error::class.java)
            // 面向用户的提示不再透传原始英文异常信息
            assertThat((state.playerState as PlayerState.Error).message).isEqualTo("播放失败，请稍后重试")
            assertThat(state.isBuffering).isFalse()
        }

    @Test
    fun `onError for audio sink failure asks user to switch track`() =
        runTest(testDispatcher) {
            val listener = getVideoPlayerListener()
            val audioError =
                RuntimeException(
                    "Unexpected runtime error",
                    IllegalArgumentException("Buffer too small").apply {
                        stackTrace =
                            arrayOf(
                                StackTraceElement(
                                    "androidx.media3.exoplayer.audio.DefaultAudioSink",
                                    "handleBuffer",
                                    "DefaultAudioSink.java",
                                    954,
                                ),
                            )
                    },
                )

            listener.onError(audioError)

            val state = viewModel.uiState.value
            assertThat((state.playerState as PlayerState.Error).message)
                .isEqualTo("音频解码失败，请尝试切换音轨")
        }

    @Test
    fun `onPause after error keeps error state`() =
        runTest(testDispatcher) {
            // Given: 出错后 ExoPlayer 会立刻回调 isPlaying=false
            val listener = getVideoPlayerListener()
            listener.onError(RuntimeException("boom"))

            // When
            listener.onPause()

            // Then: 错误提示不能被暂停态覆盖
            assertThat(viewModel.uiState.value.playerState).isInstanceOf(PlayerState.Error::class.java)
        }

    @Test
    fun `onPlay sets PlayerState Playing and clears isBuffering`() =
        runTest(testDispatcher) {
            val listener = getVideoPlayerListener()
            updateUiState { it.copy(isBuffering = true) }

            listener.onPlay()

            val state = viewModel.uiState.value
            assertThat(state.playerState).isEqualTo(PlayerState.Playing)
            assertThat(state.isBuffering).isFalse()
        }

    @Test
    fun `onPlay with lastPlayed greater than zero seeks and clears lastPlayed`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            val listener = getVideoPlayerListener()
            updateUiState { it.copy(lastPlayed = 30, isBuffering = true) }

            listener.onPlay()

            verify { mockPlayer.seekTo(30_000L) }
            assertThat(viewModel.uiState.value.lastPlayed).isEqualTo(0)
            assertThat(viewModel.uiState.value.showBackToStart).isTrue()
        }

    @Test
    fun `onPause sets PlayerState Paused`() =
        runTest(testDispatcher) {
            val listener = getVideoPlayerListener()

            listener.onPause()

            assertThat(viewModel.uiState.value.playerState).isEqualTo(PlayerState.Paused)
        }

    @Test
    fun `onBuffering sets isBuffering true`() =
        runTest(testDispatcher) {
            val listener = getVideoPlayerListener()

            listener.onBuffering()

            assertThat(viewModel.uiState.value.isBuffering).isTrue()
        }

    @Test
    fun `onEnd sets PlayerState Ended and emits PlayEnded effect`() =
        runTest(testDispatcher) {
            val listener = getVideoPlayerListener()

            viewModel.uiEffect.test {
                listener.onEnd()
                advanceUntilIdle()

                val effect = awaitItem()
                assertThat(effect).isEqualTo(PlayerUiEffect.PlayEnded)
            }

            assertThat(viewModel.uiState.value.playerState).isEqualTo(PlayerState.Ended)
        }

    // ── onPlaybackEnded tests ────────────────────────────────

    @Test
    fun `onPlaybackEnded with looping calls backToStart`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            updateUiState { it.copy(isLooping = true) }

            viewModel.onPlaybackEnded()

            verify { mockPlayer.seekTo(0) }
            assertThat(viewModel.uiState.value.showBackToStart).isFalse()
        }

    @Test
    fun `onPlaybackEnded without looping calls checkAndPlayNext`() =
        runTest(testDispatcher) {
            every { Prefs.actionAfterPlay } returns ActionAfterPlay.Pause
            updateUiState { it.copy(isLooping = false) }

            viewModel.onPlaybackEnded()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.showSkipToNextEp).isFalse()
        }

    // ── checkAndPlayNext tests ────────────────────────────────

    @Test
    fun `checkAndPlayNext with Pause action does nothing`() =
        runTest(testDispatcher) {
            every { Prefs.actionAfterPlay } returns ActionAfterPlay.Pause

            viewModel.checkAndPlayNext()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.showSkipToNextEp).isFalse()
        }

    @Test
    fun `checkAndPlayNext with Exit action emits FinishActivity`() =
        runTest(testDispatcher) {
            every { Prefs.actionAfterPlay } returns ActionAfterPlay.Exit

            viewModel.uiEffect.test {
                viewModel.checkAndPlayNext()
                advanceUntilIdle()

                val effect = awaitItem()
                assertThat(effect).isEqualTo(PlayerUiEffect.FinishActivity)
            }
        }

    @Test
    fun `checkAndPlayNext with PlayNext and no next target emits FinishActivity`() =
        runTest(testDispatcher) {
            every { Prefs.actionAfterPlay } returns ActionAfterPlay.PlayNext

            viewModel.uiEffect.test {
                viewModel.checkAndPlayNext()
                advanceUntilIdle()

                val effect = awaitItem()
                assertThat(effect).isEqualTo(PlayerUiEffect.FinishActivity)
            }
        }

    @Test
    fun `checkAndPlayNext with PlayRelated shows countdown`() =
        runTest(testDispatcher) {
            every { Prefs.actionAfterPlay } returns ActionAfterPlay.PlayRelated
            every { videoInfoRepository.relatedVideos } returns
                MutableStateFlow(
                    listOf(
                        RelatedVideo(
                            aid = 999L,
                            cid = 888L,
                            cover = "",
                            title = "Related Video",
                            duration = 0,
                            author = null,
                            jumpToSeason = false,
                            epid = null,
                            view = 0,
                            danmaku = 0,
                        ),
                    ),
                )

            viewModel.checkAndPlayNext()
            runCurrent()

            assertThat(viewModel.uiState.value.showSkipToNextEp).isTrue()
        }

    @Test
    fun `checkAndPlayNext with PlayRelated and no related videos falls through to PlayNext`() =
        runTest(testDispatcher) {
            every { Prefs.actionAfterPlay } returns ActionAfterPlay.PlayRelated
            every { videoInfoRepository.relatedVideos } returns MutableStateFlow(emptyList())

            viewModel.uiEffect.test {
                viewModel.checkAndPlayNext()
                advanceUntilIdle()

                val effect = awaitItem()
                assertThat(effect).isEqualTo(PlayerUiEffect.FinishActivity)
            }
        }

    // ── cancelPlayNext test ───────────────────────────────────

    @Test
    fun `cancelPlayNext clears showSkipToNextEp`() =
        runTest(testDispatcher) {
            updateUiState { it.copy(showSkipToNextEp = true) }
            assertThat(viewModel.uiState.value.showSkipToNextEp).isTrue()

            viewModel.cancelPlayNext()

            assertThat(viewModel.uiState.value.showSkipToNextEp).isFalse()
        }

    // ── onPlayerPageInactive (#346) ───────────────────────────

    /** 构造一条相关视频（用于触发「播放首个相关视频」连播）。 */
    private fun relatedVideo(
        aid: Long,
        cid: Long,
    ) = RelatedVideo(
        aid = aid,
        cid = cid,
        cover = "",
        title = "Related Video",
        duration = 0,
        author = null,
        jumpToSeason = false,
        epid = null,
        view = 0,
        danmaku = 0,
    )

    @Test
    fun `onPlayerPageInactive cancels pending related video auto play`() =
        runTest(testDispatcher) {
            // Given: 播放已结束，「播放首个相关视频」倒计时进行中
            every { Prefs.actionAfterPlay } returns ActionAfterPlay.PlayRelated
            every { videoInfoRepository.relatedVideos } returns
                MutableStateFlow(listOf(relatedVideo(aid = 999L, cid = 888L)))
            coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } coAnswers {
                delay(Long.MAX_VALUE)
                error("unreachable")
            }
            setVideoPlayer(mockPlayer)
            viewModel.checkAndPlayNext()
            runCurrent()
            assertThat(viewModel.uiState.value.showSkipToNextEp).isTrue()

            // When: 用户点开视频详情/UP 主页，播放页离开
            viewModel.onPlayerPageInactive()

            // Then: 倒计时被取消，过点后也不会切换视频（否则详情页会只有声音）
            assertThat(viewModel.uiState.value.showSkipToNextEp).isFalse()
            advanceTimeBy(PlayerConstants.COUNTDOWN_DURATION_MS + 1_000L)
            runCurrent()

            assertThat(viewModel.uiState.value.aid).isNotEqualTo(999L)
            verify(exactly = 0) { mockPlayer.playUrl(any(), any()) }
        }

    @Test
    fun `onPlayerPageInactive pauses playing player`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { mockPlayer.isPlaying } returns true

            viewModel.onPlayerPageInactive()

            verify { mockPlayer.pause() }
        }

    // ── updateMediaProfile tests ──────────────────────────────

    @Test
    fun `updateMediaProfile updates quality in state`() =
        runTest(testDispatcher) {
            viewModel.updateMediaProfile(MediaProfileSettingAction.SetQuality(116))

            assertThat(viewModel.uiState.value.mediaProfileState.qualityId).isEqualTo(116)
        }

    @Test
    fun `updateMediaProfile updates videoCodec in state`() =
        runTest(testDispatcher) {
            viewModel.updateMediaProfile(MediaProfileSettingAction.SetVideoCodec(VideoCodec.HEVC))

            assertThat(viewModel.uiState.value.mediaProfileState.videoCodec).isEqualTo(VideoCodec.HEVC)
        }

    @Test
    fun `updateMediaProfile updates audio in state`() =
        runTest(testDispatcher) {
            viewModel.updateMediaProfile(MediaProfileSettingAction.SetAudio(Audio.A132K))

            assertThat(viewModel.uiState.value.mediaProfileState.audio).isEqualTo(Audio.A132K)
        }

    @Test
    fun `updateMediaProfile does nothing when state unchanged`() =
        runTest(testDispatcher) {
            val before = viewModel.uiState.value.mediaProfileState

            viewModel.updateMediaProfile(MediaProfileSettingAction.SetQuality(80))

            assertThat(viewModel.uiState.value.mediaProfileState).isEqualTo(before)
        }

    @Test
    fun `updateMediaProfile with player pauses and re-resolves`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { mockPlayer.currentPosition } returns 5000L

            viewModel.updateMediaProfile(MediaProfileSettingAction.SetQuality(116))
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.mediaProfileState.qualityId).isEqualTo(116)
            verify { mockPlayer.pause() }
        }

    @Test
    fun `updateMediaProfile replays at current position after resolving`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { mockPlayer.currentPosition } returns 42_000L
            setPlayData(
                PlayData(
                    dashVideos = listOf(dashVideo(120, 7, "avc1.640034", 2160, 3840)),
                    dashAudios = listOf(dashAudio(30280)),
                ),
            )

            viewModel.updateMediaProfile(MediaProfileSettingAction.SetQuality(120))
            advanceUntilIdle()

            // 解析成功后从当前位置续播，并进入缓冲态
            verify { mockPlayer.playUrl(any(), any()) }
            verify { mockPlayer.seekTo(42_000L) }
            assertThat(viewModel.uiState.value.isBuffering).isTrue()
        }

    @Test
    fun `updateMediaProfile reports failure when media urls cannot be resolved`() =
        runTest(testDispatcher) {
            // Given: playData 为空（首次加载失败 / 未加载），解析必然返回 null
            setVideoPlayer(mockPlayer)
            updateUiState { it.copy(playerState = PlayerState.Playing, isBuffering = false) }

            // When
            viewModel.updateMediaProfile(MediaProfileSettingAction.SetQuality(116))
            advanceUntilIdle()

            // Then: 不再静默无操作，而是给出可见错误
            val state = viewModel.uiState.value
            assertThat(state.playerState).isInstanceOf(PlayerState.Error::class.java)
            assertThat((state.playerState as PlayerState.Error).message)
                .isEqualTo("视频源解析失败，请稍后重试")
            assertThat(state.isBuffering).isFalse()
        }

    // ── detachPlayer test ─────────────────────────────────────

    @Test
    fun `detachPlayer releases player and sets videoPlayer to null`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)

            viewModel.detachPlayer()

            verify { mockPlayer.release() }
            assertThat(viewModel.videoPlayer).isNull()
        }

    @Test
    fun `detachPlayer does nothing when player is null`() =
        runTest(testDispatcher) {
            viewModel.detachPlayer()

            assertThat(viewModel.videoPlayer).isNull()
        }

    // ── session flag test ─────────────────────────────────────

    @Test
    fun `markSessionStarted flips isSessionStarted from false to true`() =
        runTest(testDispatcher) {
            assertThat(viewModel.isSessionStarted).isFalse()

            viewModel.markSessionStarted()

            assertThat(viewModel.isSessionStarted).isTrue()
        }

    // ── trySendHeartbeat test ─────────────────────────────────

    @Test
    fun `trySendHeartbeat does not update local history`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { mockPlayer.currentPosition } returns 5000L
            every { mockPlayer.duration } returns 60000L

            viewModel.trySendHeartbeat()

            verify(exactly = 0) { videoInfoRepository.updateHistory(any(), any()) }
        }

    // ── 解码回退 (#288) ───────────────────────────────────────

    private fun setPlayData(data: PlayData) {
        val field = PlayerViewModel::class.java.getDeclaredField("playData")
        field.isAccessible = true
        field.set(viewModel, data)
    }

    private fun setCdnCandidates(
        video: List<String>,
        audio: List<String>,
    ) {
        PlayerViewModel::class.java
            .getDeclaredField("videoCdnCandidates")
            .apply {
                isAccessible = true
                set(viewModel, video)
            }
        PlayerViewModel::class.java
            .getDeclaredField("audioCdnCandidates")
            .apply {
                isAccessible = true
                set(viewModel, audio)
            }
    }

    @Test
    fun `onError falls back to next CDN candidate when autoSelectCdn enabled`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { Prefs.autoSelectCdn } returns true
            every { mockPlayer.currentPosition } returns 5000L
            setCdnCandidates(
                video = listOf("https://cdn1.example/v.m4s", "https://cdn2.example/v.m4s"),
                audio = listOf("https://cdn1.example/a.m4s"),
            )

            getVideoPlayerListener().onError(IOException("source error"))

            verify { mockPlayer.playUrl("https://cdn2.example/v.m4s", "https://cdn1.example/a.m4s") }
            verify { mockPlayer.prepare() }
            verify { mockPlayer.seekTo(5000L) }
            verify { mockPlayer.start() }
            // 重播统一由 replayMedia 进入缓冲态
            assertThat(viewModel.uiState.value.playerState).isNotInstanceOf(PlayerState.Error::class.java)
            assertThat(viewModel.uiState.value.isBuffering).isTrue()
        }

    @Test
    fun `onError sets error when no remaining CDN candidate`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { Prefs.autoSelectCdn } returns true
            setCdnCandidates(
                video = listOf("https://cdn1.example/v.m4s"),
                audio = emptyList(),
            )

            getVideoPlayerListener().onError(IOException("boom"))

            assertThat(viewModel.uiState.value.playerState).isInstanceOf(PlayerState.Error::class.java)
        }

    @Test
    fun `onError sets error when autoSelectCdn disabled`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { Prefs.autoSelectCdn } returns false
            setCdnCandidates(
                video = listOf("https://cdn1.example/v.m4s", "https://cdn2.example/v.m4s"),
                audio = emptyList(),
            )

            getVideoPlayerListener().onError(RuntimeException("boom"))

            verify(exactly = 0) { mockPlayer.playUrl(any(), any()) }
            assertThat(viewModel.uiState.value.playerState).isInstanceOf(PlayerState.Error::class.java)
        }

    @Test
    fun `onError CDN fallback toasts the line switch`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { Prefs.autoSelectCdn } returns true
            every { mockPlayer.currentPosition } returns 5000L
            setCdnCandidates(
                video = listOf("https://cdn1.example/v.m4s", "https://cdn2.example/v.m4s"),
                audio = listOf("https://cdn1.example/a.m4s"),
            )

            viewModel.uiEffect.test {
                getVideoPlayerListener().onError(IOException("source error"))
                advanceUntilIdle()

                val effect = awaitItem()
                assertThat(effect).isInstanceOf(PlayerUiEffect.ShowToast::class.java)
                assertThat((effect as PlayerUiEffect.ShowToast).message).contains("备用线路")
            }

            verify { mockPlayer.playUrl("https://cdn2.example/v.m4s", "https://cdn1.example/a.m4s") }
        }

    @Test
    fun `onError does not switch CDN for non network errors`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { Prefs.autoSelectCdn } returns true
            setCdnCandidates(
                video = listOf("https://cdn1.example/v.m4s", "https://cdn2.example/v.m4s"),
                audio = listOf("https://cdn1.example/a.m4s"),
            )

            // 解码 / 音频管线类错误换源地址不会改善，不应白白重播
            getVideoPlayerListener().onError(IllegalArgumentException("Buffer too small"))

            verify(exactly = 0) { mockPlayer.playUrl(any(), any()) }
            assertThat(viewModel.uiState.value.playerState).isInstanceOf(PlayerState.Error::class.java)
        }

    private fun dashVideo(
        quality: Int,
        codecId: Int,
        codecs: String,
        width: Int = 1920,
        height: Int = 1080,
    ) = DashVideo(
        quality = quality,
        baseUrl = "https://example.com/$quality-$codecId.m4s",
        bandwidth = 1_000_000,
        codecId = codecId,
        width = width,
        height = height,
        frameRate = "30",
        backUrl = emptyList(),
        codecs = codecs,
    )

    /** 构造音轨（codecId 对应 B 站音频 ID，如 30280 = 192K）。 */
    private fun dashAudio(codecId: Int) =
        DashAudio(
            baseUrl = "https://example.com/audio-$codecId.m4s",
            bandwidth = 192_000,
            codecId = codecId,
            backUrl = emptyList(),
        )

    @Test
    fun `onVideoDecodeUnsupported falls back to next decodable codec and toasts`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { mockPlayer.currentPosition } returns 1000L
            setPlayData(
                PlayData(
                    dashVideos =
                        listOf(
                            dashVideo(120, 7, "avc1.640034", 2160, 3840),
                            dashVideo(120, 12, "hev1.1.6.L153.90", 2160, 3840),
                        ),
                    dashAudios = emptyList(),
                ),
            )
            updateUiState {
                it.copy(
                    mediaProfileState =
                        MediaProfileState(
                            qualityId = 120,
                            videoCodec = VideoCodec.AVC,
                            audio = Audio.A192K,
                        ),
                )
            }
            every { videoCapabilityProvider.isDecodable(match { it.codec == VideoCodec.AVC }) } returns false
            every { videoCapabilityProvider.isDecodable(match { it.codec == VideoCodec.HEVC }) } returns true

            viewModel.uiEffect.test {
                getVideoPlayerListener().onVideoDecodeUnsupported()
                advanceUntilIdle()

                val effect = awaitItem()
                assertThat(effect).isInstanceOf(PlayerUiEffect.ShowToast::class.java)
                assertThat((effect as PlayerUiEffect.ShowToast).message).contains("HEVC/H.265")
            }

            assertThat(viewModel.uiState.value.mediaProfileState.videoCodec).isEqualTo(VideoCodec.HEVC)
            assertThat(viewModel.uiState.value.mediaProfileState.qualityId).isEqualTo(120)
            verify { mockPlayer.playUrl(any(), any()) }
        }

    @Test
    fun `onVideoDecodeUnsupported falls back to untried combo even if capability rejects all`() =
        runTest(testDispatcher) {
            // 能力判定认为全部不可解，但仍有未尝试组合 → 应兜底尝试而非直接报错
            setVideoPlayer(mockPlayer)
            every { mockPlayer.currentPosition } returns 1000L
            setPlayData(
                PlayData(
                    dashVideos =
                        listOf(
                            dashVideo(120, 7, "avc1.640034", 2160, 3840),
                            dashVideo(80, 7, "avc1.640028"),
                        ),
                    dashAudios = emptyList(),
                ),
            )
            updateUiState {
                it.copy(
                    mediaProfileState =
                        MediaProfileState(qualityId = 120, videoCodec = VideoCodec.AVC, audio = Audio.A192K),
                )
            }
            every { videoCapabilityProvider.isDecodable(any()) } returns false

            viewModel.uiEffect.test {
                getVideoPlayerListener().onVideoDecodeUnsupported()
                advanceUntilIdle()
                awaitItem()
            }

            assertThat(viewModel.uiState.value.mediaProfileState.qualityId).isEqualTo(80)
            assertThat(viewModel.uiState.value.mediaProfileState.videoCodec).isEqualTo(VideoCodec.AVC)
            verify { mockPlayer.playUrl(any(), any()) }
        }

    @Test
    fun `playNewVideo resets media profile from prefs`() =
        runTest(testDispatcher) {
            coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } coAnswers {
                delay(Long.MAX_VALUE)
                error("unreachable")
            }
            updateUiState {
                it.copy(
                    mediaProfileState =
                        MediaProfileState(
                            qualityId = 120,
                            videoCodec = VideoCodec.HEVC,
                            audio = Audio.ADolbyAtoms,
                        ),
                )
            }

            viewModel.playNewVideo(VideoListItem(aid = 10, cid = 20, title = "New"))

            val profile = viewModel.uiState.value.mediaProfileState
            assertThat(profile.qualityId).isEqualTo(Resolution.R1080P.code)
            assertThat(profile.videoCodec).isEqualTo(VideoCodec.AVC)
            assertThat(profile.audio).isEqualTo(Audio.A192K)
        }

    @Test
    fun `init resets media profile from prefs`() {
        updateUiState {
            it.copy(
                mediaProfileState =
                    MediaProfileState(qualityId = 120, videoCodec = VideoCodec.HEVC, audio = Audio.ADolbyAtoms),
            )
        }

        viewModel.init(
            aid = 1L,
            cid = 2L,
            epid = null,
            title = "t",
            lastPlayed = 0,
            fromSeason = false,
            subType = 0,
            seasonId = 0,
            authorName = "",
        )

        val profile = viewModel.uiState.value.mediaProfileState
        assertThat(profile.qualityId).isEqualTo(Resolution.R1080P.code)
        assertThat(profile.videoCodec).isEqualTo(VideoCodec.AVC)
        assertThat(profile.audio).isEqualTo(Audio.A192K)
    }

    @Test
    fun `updateMediaProfile refreshes available codecs for new quality`() =
        runTest(testDispatcher) {
            setPlayData(
                PlayData(
                    dashVideos =
                        listOf(
                            dashVideo(116, 12, "hev1.1.6.L120.90"),
                            dashVideo(80, 7, "avc1.640028"),
                        ),
                    dashAudios = emptyList(),
                ),
            )

            viewModel.updateMediaProfile(MediaProfileSettingAction.SetQuality(116))

            assertThat(viewModel.uiState.value.availableVideoCodec).containsExactly(VideoCodec.HEVC)
        }

    @Test
    fun `updateMediaProfile resolves url by target codec`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { mockPlayer.currentPosition } returns 0L
            setPlayData(
                PlayData(
                    dashVideos =
                        listOf(
                            dashVideo(80, 7, "avc1.640028"),
                            dashVideo(80, 12, "hev1.1.6.L120.90"),
                        ),
                    dashAudios = emptyList(),
                ),
            )
            updateUiState {
                it.copy(
                    mediaProfileState =
                        MediaProfileState(qualityId = 80, videoCodec = VideoCodec.AVC, audio = Audio.A192K),
                )
            }

            viewModel.updateMediaProfile(MediaProfileSettingAction.SetVideoCodec(VideoCodec.HEVC))
            advanceUntilIdle()

            // baseUrl 形如 https://example.com/<quality>-<codecId>.m4s
            verify { mockPlayer.playUrl(match { it.contains("80-12") }, any()) }
        }

    @Test
    fun `onVideoDecodeUnsupported fails when no candidate left`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { mockPlayer.currentPosition } returns 1000L
            setPlayData(
                PlayData(
                    dashVideos = listOf(dashVideo(120, 7, "avc1.640034", 2160, 3840)),
                    dashAudios = emptyList(),
                ),
            )
            updateUiState {
                it.copy(
                    mediaProfileState =
                        MediaProfileState(qualityId = 120, videoCodec = VideoCodec.AVC, audio = Audio.A192K),
                )
            }
            every { videoCapabilityProvider.isDecodable(any()) } returns false

            getVideoPlayerListener().onVideoDecodeUnsupported()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.playerState).isInstanceOf(PlayerState.Error::class.java)
        }

    // ── 音频解码回退 ─────────────────────────────────────────

    @Test
    fun `onAudioDecodeUnsupported falls back to AAC track and toasts`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { mockPlayer.currentPosition } returns 30_000L
            setPlayData(
                PlayData(
                    dashVideos = listOf(dashVideo(80, 7, "avc1.640028")),
                    dashAudios = listOf(dashAudio(30280), dashAudio(30232)),
                    dolby = dashAudio(30250),
                ),
            )
            updateUiState {
                it.copy(
                    mediaProfileState =
                        MediaProfileState(qualityId = 80, videoCodec = VideoCodec.AVC, audio = Audio.ADolbyAtoms),
                    availableAudio = listOf(Audio.A192K, Audio.A132K, Audio.ADolbyAtoms),
                )
            }

            viewModel.uiEffect.test {
                getVideoPlayerListener().onAudioDecodeUnsupported()
                advanceUntilIdle()

                val effect = awaitItem()
                assertThat(effect).isInstanceOf(PlayerUiEffect.ShowToast::class.java)
                assertThat((effect as PlayerUiEffect.ShowToast).message).contains("192K")
            }

            // 音轨状态同步到最低可用 AAC 档，并从出错位置续播
            assertThat(viewModel.uiState.value.mediaProfileState.audio).isEqualTo(Audio.A192K)
            assertThat(viewModel.uiState.value.isBuffering).isTrue()
            verify { mockPlayer.playUrl(any(), any()) }
            verify { mockPlayer.seekTo(30_000L) }
        }

    @Test
    fun `onAudioDecodeUnsupported skips already tried tracks`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            every { mockPlayer.currentPosition } returns 0L
            setPlayData(
                PlayData(
                    dashVideos = listOf(dashVideo(80, 7, "avc1.640028")),
                    dashAudios = listOf(dashAudio(30280), dashAudio(30232)),
                    dolby = dashAudio(30250),
                ),
            )
            updateUiState {
                it.copy(
                    mediaProfileState =
                        MediaProfileState(qualityId = 80, videoCodec = VideoCodec.AVC, audio = Audio.ADolbyAtoms),
                    availableAudio = listOf(Audio.A192K, Audio.A132K, Audio.ADolbyAtoms),
                )
            }

            // 第一次回退到 192K，第二次应继续降到 132K（不重复尝试 192K）
            getVideoPlayerListener().onAudioDecodeUnsupported()
            advanceUntilIdle()
            getVideoPlayerListener().onAudioDecodeUnsupported()
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.mediaProfileState.audio).isEqualTo(Audio.A132K)
        }

    @Test
    fun `onAudioDecodeUnsupported fails when no other audio available`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            setPlayData(
                PlayData(
                    dashVideos = listOf(dashVideo(80, 7, "avc1.640028")),
                    dashAudios = listOf(dashAudio(30280)),
                ),
            )
            updateUiState {
                it.copy(
                    mediaProfileState =
                        MediaProfileState(qualityId = 80, videoCodec = VideoCodec.AVC, audio = Audio.A192K),
                    availableAudio = listOf(Audio.A192K),
                )
            }

            getVideoPlayerListener().onAudioDecodeUnsupported()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.playerState).isInstanceOf(PlayerState.Error::class.java)
            assertThat((state.playerState as PlayerState.Error).message)
                .isEqualTo("音频解码失败，请在播放器菜单中切换音轨")
        }

    // ── 起播自动降档提示 ─────────────────────────────────────

    /**
     * 反射调用私有 suspend 方法 `loadPlaybackConfig`。
     *
     * Kotlin 的 suspend 方法编译后末尾多一个 [Continuation] 参数，这里手动补齐后
     * 把调用方协程的续体交进去，避免依赖额外反射库。
     */
    private suspend fun loadPlaybackConfigForTest(
        aid: Long,
        cid: Long,
    ) {
        suspendCoroutine<Any?> { continuation ->
            val method =
                PlayerViewModel::class.java.getDeclaredMethod(
                    "loadPlaybackConfig",
                    java.lang.Long.TYPE,
                    java.lang.Long.TYPE,
                    java.lang.Integer.TYPE,
                    Continuation::class.java,
                )
            method.isAccessible = true
            try {
                val result = method.invoke(viewModel, aid, cid, 0, continuation)
                // 未发生挂起时（如 mock 直接返回）不会回调续体，这里手动恢复，避免测试永久挂住
                if (result !== COROUTINE_SUSPENDED) continuation.resumeWith(Result.success(result))
            } catch (e: Throwable) {
                continuation.resumeWith(Result.failure(e))
            }
        }
    }

    @Test
    fun `decodeFallbackNotice reports quality downgrade only`() {
        val notice =
            decodeFallbackNotice(
                requestedQualityId = Resolution.R4K.code,
                selected = PlaybackCandidate(Resolution.R1080P.code, VideoCodec.AVC),
                preferredCodec = VideoCodec.AVC,
                targetQualityCodecs = listOf(VideoCodec.AVC),
            )

        assertThat(notice).isEqualTo("当前设备不支持 4K，已切换到 1080P")
    }

    @Test
    fun `decodeFallbackNotice reports codec downgrade only`() {
        val notice =
            decodeFallbackNotice(
                requestedQualityId = Resolution.R1080P.code,
                selected = PlaybackCandidate(Resolution.R1080P.code, VideoCodec.HEVC),
                preferredCodec = VideoCodec.AVC,
                targetQualityCodecs = listOf(VideoCodec.AVC, VideoCodec.HEVC),
            )

        assertThat(notice).isEqualTo("当前设备不支持 AVC/H.264，已切换到 HEVC/H.265")
    }

    @Test
    fun `decodeFallbackNotice reports both quality and codec downgrade`() {
        val notice =
            decodeFallbackNotice(
                requestedQualityId = Resolution.R4K.code,
                selected = PlaybackCandidate(Resolution.R1080P.code, VideoCodec.AVC),
                preferredCodec = VideoCodec.HEVC,
                targetQualityCodecs = listOf(VideoCodec.AVC, VideoCodec.HEVC),
            )

        assertThat(notice).isEqualTo("当前设备不支持 4K · HEVC/H.265，已切换到 1080P · AVC/H.264")
    }

    @Test
    fun `decodeFallbackNotice stays silent when preferred codec absent on server`() {
        // 偏好 HEVC 但该画质只有 AVC：服务端缺档，不算设备限制
        val notice =
            decodeFallbackNotice(
                requestedQualityId = Resolution.R1080P.code,
                selected = PlaybackCandidate(Resolution.R1080P.code, VideoCodec.AVC),
                preferredCodec = VideoCodec.HEVC,
                targetQualityCodecs = listOf(VideoCodec.AVC),
            )

        assertThat(notice).isNull()
    }

    @Test
    fun `decodeFallbackNotice stays silent when quality upgraded instead of lowered`() {
        // 目标 720P 但服务端只有更高画质：属于服务端缺档，不提示
        val notice =
            decodeFallbackNotice(
                requestedQualityId = Resolution.R720P.code,
                selected = PlaybackCandidate(Resolution.R1080P.code, VideoCodec.AVC),
                preferredCodec = VideoCodec.AVC,
                targetQualityCodecs = listOf(VideoCodec.AVC),
            )

        assertThat(notice).isNull()
    }

    @Test
    fun `decodeFallbackNotice stays silent when capability rejects every profile`() {
        // selected == null 表示能力判定无可用组合，交由运行时回退提示
        val notice =
            decodeFallbackNotice(
                requestedQualityId = Resolution.R4K.code,
                selected = null,
                preferredCodec = VideoCodec.AVC,
                targetQualityCodecs = listOf(VideoCodec.AVC),
            )

        assertThat(notice).isNull()
    }

    @Test
    fun `loadPlaybackConfig toasts when device cannot decode requested quality`() =
        runTest(testDispatcher) {
            every { Prefs.defaultQuality } returns Resolution.R4K
            coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } returns
                PlayData(
                    dashVideos =
                        listOf(
                            dashVideo(Resolution.R4K.code, 7, "avc1.640034", 2160, 3840),
                            dashVideo(Resolution.R1080P.code, 7, "avc1.640028"),
                        ),
                    dashAudios = emptyList(),
                )
            // 本机只能解到 1080P
            every { videoCapabilityProvider.isDecodable(match { it.height > 1080 }) } returns false

            viewModel.uiEffect.test {
                loadPlaybackConfigForTest(aid = 1L, cid = 2L)
                advanceUntilIdle()

                val effect = awaitItem()
                assertThat(effect).isInstanceOf(PlayerUiEffect.ShowToast::class.java)
                assertThat((effect as PlayerUiEffect.ShowToast).message)
                    .isEqualTo("当前设备不支持 4K，已切换到 1080P")
            }

            assertThat(viewModel.uiState.value.mediaProfileState.qualityId)
                .isEqualTo(Resolution.R1080P.code)
        }

    @Test
    fun `loadPlaybackConfig does not toast when server lacks requested quality and codec`() =
        runTest(testDispatcher) {
            every { Prefs.defaultQuality } returns Resolution.R4K
            every { Prefs.defaultVideoCodec } returns VideoCodec.HEVC
            coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } returns
                PlayData(
                    dashVideos = listOf(dashVideo(Resolution.R1080P.code, 7, "avc1.640028")),
                    dashAudios = emptyList(),
                )

            viewModel.uiEffect.test {
                loadPlaybackConfigForTest(aid = 1L, cid = 2L)
                advanceUntilIdle()

                expectNoEvents()
            }

            assertThat(viewModel.uiState.value.mediaProfileState.qualityId)
                .isEqualTo(Resolution.R1080P.code)
            assertThat(viewModel.uiState.value.mediaProfileState.videoCodec).isEqualTo(VideoCodec.AVC)
        }

    // ── loadVideoDetail cid tests ────────────────────────────

    private fun fakeVideoDetail(
        cid: Long,
        pages: List<VideoPage> = emptyList(),
    ): VideoDetail {
        val detail = mockk<VideoDetail>()
        every { detail.aid } returns 10L
        every { detail.cid } returns cid
        every { detail.title } returns "详情标题"
        every { detail.author } returns Author(mid = 42L, name = "UP", face = "face")
        every { detail.pages } returns pages
        // 普通视频：不重定向到番剧分集
        every { detail.redirectToEp } returns false
        every { detail.epid } returns null
        return detail
    }

    @Test
    fun `loadVideoDetail preserves clicked part cid`() =
        runTest(testDispatcher) {
            // 回归：点击指定分P进入播放器时，详情接口返回的默认分P cid（第一个分P）
            // 不得覆盖传入的 cid，否则播放的不是所选分P
            every { videoInfoRepository.videoDetail } returns MutableStateFlow(fakeVideoDetail(cid = 111L))
            initSession(aid = 10, cid = 333L)

            viewModel.loadVideoDetail(aid = 10)
            runCurrent()

            val state = viewModel.uiState.value
            assertThat(state.cid).isEqualTo(333L)
            assertThat(state.authorMid).isEqualTo(42L)
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `loadVideoDetail fills default cid when entry cid is zero`() =
        runTest(testDispatcher) {
            // 直进播放器（route.cid = 0）时用详情返回的默认分P补齐
            every { videoInfoRepository.videoDetail } returns MutableStateFlow(fakeVideoDetail(cid = 111L))
            initSession(aid = 10, cid = 0L)

            viewModel.loadVideoDetail(aid = 10)
            runCurrent()

            assertThat(viewModel.uiState.value.cid).isEqualTo(111L)
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `loadVideoDetail without cid adopts history cid and applies lastPlayed`() =
        runTest(testDispatcher) {
            // 与 BV 直进逻辑一致：未指定分P时采用历史分P并断点续播
            every { videoInfoRepository.videoDetail } returns MutableStateFlow(fakeVideoDetail(cid = 111L))
            every { videoInfoRepository.videoSharedState } returns
                MutableStateFlow(VideoSharedState(aid = 10, lastPlayedCid = 333L, lastPlayedTime = 120))
            initSession(aid = 10, cid = 0L)

            viewModel.loadVideoDetail(aid = 10)
            runCurrent()

            val state = viewModel.uiState.value
            assertThat(state.cid).isEqualTo(333L)
            assertThat(state.lastPlayed).isEqualTo(120)
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `loadVideoDetail with clicked cid ignores other part history`() =
        runTest(testDispatcher) {
            // 指定了分P（222）时不得被历史分P（333）覆盖，也不应用其进度
            every { videoInfoRepository.videoDetail } returns MutableStateFlow(fakeVideoDetail(cid = 111L))
            every { videoInfoRepository.videoSharedState } returns
                MutableStateFlow(VideoSharedState(aid = 10, lastPlayedCid = 333L, lastPlayedTime = 120))
            initSession(aid = 10, cid = 222L)

            viewModel.loadVideoDetail(aid = 10)
            runCurrent()

            val state = viewModel.uiState.value
            assertThat(state.cid).isEqualTo(222L)
            assertThat(state.lastPlayed).isEqualTo(0)
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `loadVideoDetail applies lastPlayed when clicked cid equals history cid`() =
        runTest(testDispatcher) {
            every { videoInfoRepository.videoDetail } returns MutableStateFlow(fakeVideoDetail(cid = 111L))
            every { videoInfoRepository.videoSharedState } returns
                MutableStateFlow(VideoSharedState(aid = 10, lastPlayedCid = 222L, lastPlayedTime = 90))
            initSession(aid = 10, cid = 222L)

            viewModel.loadVideoDetail(aid = 10)
            runCurrent()

            val state = viewModel.uiState.value
            assertThat(state.cid).isEqualTo(222L)
            assertThat(state.lastPlayed).isEqualTo(90)
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `loadVideoDetail ignores history belonging to another aid`() =
        runTest(testDispatcher) {
            every { videoInfoRepository.videoDetail } returns MutableStateFlow(fakeVideoDetail(cid = 111L))
            every { videoInfoRepository.videoSharedState } returns
                MutableStateFlow(VideoSharedState(aid = 999, lastPlayedCid = 333L, lastPlayedTime = 120))
            initSession(aid = 10, cid = 0L)

            viewModel.loadVideoDetail(aid = 10)
            runCurrent()

            val state = viewModel.uiState.value
            assertThat(state.cid).isEqualTo(111L)
            assertThat(state.lastPlayed).isEqualTo(0)
            viewModel.viewModelScope.cancel()
        }

    // ── ensureVideoList (直进播放兜底分集列表) ────────────────

    private val seededVideoList = MutableStateFlow<List<VideoListItem>>(emptyList())

    /** 让 repository 的 videoList 真实可写，便于断言兜底写入结果。 */
    private fun stubWritableVideoList() {
        seededVideoList.value = emptyList()
        every { videoInfoRepository.videoList } returns seededVideoList
        every { videoInfoRepository.updateVideoList(any()) } answers {
            seededVideoList.value = firstArg()
        }
    }

    @Test
    fun `loadVideoDetail seeds video list for direct play`() =
        runTest(testDispatcher) {
            // 回归：不经过详情页直进播放时列表为空，方向键上的分集面板空白
            stubWritableVideoList()
            every { videoInfoRepository.videoDetail } returns MutableStateFlow(fakeVideoDetail(cid = 111L))
            initSession(aid = 10, cid = 0L)

            viewModel.loadVideoDetail(aid = 10)
            runCurrent()

            val list = seededVideoList.value
            assertThat(list).hasSize(1)
            assertThat(list[0].aid).isEqualTo(10L)
            assertThat(list[0].cid).isEqualTo(111L)
            assertThat(list[0].title).isEqualTo("详情标题")
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `loadVideoDetail seeds video list with detail pages for multi part video`() =
        runTest(testDispatcher) {
            stubWritableVideoList()
            val pages =
                listOf(
                    VideoPage(cid = 111L, index = 1, title = "P1", duration = 60, dimension = Dimension(1920, 1080)),
                    VideoPage(cid = 222L, index = 2, title = "P2", duration = 60, dimension = Dimension(1920, 1080)),
                )
            every { videoInfoRepository.videoDetail } returns
                MutableStateFlow(fakeVideoDetail(cid = 111L, pages = pages))
            initSession(aid = 10, cid = 0L)

            viewModel.loadVideoDetail(aid = 10)
            runCurrent()

            val list = seededVideoList.value
            assertThat(list).hasSize(1)
            assertThat(list[0].ugcPages).hasSize(2)
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `loadVideoDetail keeps existing list prepared by detail page`() =
        runTest(testDispatcher) {
            // 详情页已写入的合集/单视频列表不得被兜底覆盖
            val prepared =
                listOf(
                    VideoListItem(aid = 10, cid = 111, title = "合集第一集"),
                    VideoListItem(aid = 20, cid = 222, title = "合集第二集"),
                )
            seededVideoList.value = prepared
            every { videoInfoRepository.videoList } returns seededVideoList
            every { videoInfoRepository.videoDetail } returns MutableStateFlow(fakeVideoDetail(cid = 111L))
            initSession(aid = 10, cid = 111L)

            viewModel.loadVideoDetail(aid = 10)
            runCurrent()

            assertThat(seededVideoList.value).isEqualTo(prepared)
            coVerify(exactly = 0) { videoInfoRepository.updateVideoList(any()) }
            viewModel.viewModelScope.cancel()
        }

    @Test
    fun `loadVideoDetail seeds video list even when detail load failed`() =
        runTest(testDispatcher) {
            // 详情失败时也要有单项兜底，保证选集入口存在
            stubWritableVideoList()
            every { videoInfoRepository.videoDetail } returns MutableStateFlow(null)
            initSession(aid = 10, cid = 222L)

            viewModel.loadVideoDetail(aid = 10)
            runCurrent()

            val list = seededVideoList.value
            assertThat(list).hasSize(1)
            assertThat(list[0].cid).isEqualTo(222L)
            assertThat(list[0].title).isEqualTo("Video")
            viewModel.viewModelScope.cancel()
        }

    // ── 拉流请求头 ──────────────────────────────────────────────

    private val webMediaHeaders =
        mapOf(MediaRequestHeaders.REFERER_HEADER to PlayerConstants.WEB_REFERER)

    /** 准备一次换档重播：播放数据由 [signedBy] 签发，含 1080P / 720P 两档。 */
    private fun stubReplaySignedBy(signedBy: BiliApiType) {
        setVideoPlayer(mockPlayer)
        every { mockPlayer.currentPosition } returns 0L
        setPlayData(
            PlayData(
                dashVideos =
                    listOf(
                        dashVideo(80, 7, "avc1.640028", 1920, 1080),
                        dashVideo(64, 7, "avc1.64001F", 1280, 720),
                    ),
                dashAudios = listOf(dashAudio(30280)),
                urlSignedBy = signedBy,
            ),
        )
    }

    @Test
    fun `web-signed urls are played with the bilibili referer`() =
        runTest(testDispatcher) {
            // App 接口模式下遇到 DRM 番剧会借用 Web 接口取流：设置是 App，地址却是 Web 签发的。
            // Web 签发的地址不带 Referer 会 403
            every { Prefs.apiType } returns DataApiType.App
            stubReplaySignedBy(BiliApiType.Web)

            // 默认就是 1080P，切到 720P 才会触发重播
            viewModel.updateMediaProfile(MediaProfileSettingAction.SetQuality(64))
            advanceUntilIdle()

            verifyOrder {
                mockPlayer.setHeader(webMediaHeaders)
                mockPlayer.playUrl(any(), any())
            }
        }

    @Test
    fun `app-signed urls are played without a referer`() =
        runTest(testDispatcher) {
            // App 签发的地址带了 Referer 反而会 403
            every { Prefs.apiType } returns DataApiType.Web
            stubReplaySignedBy(BiliApiType.App)

            // 默认就是 1080P，切到 720P 才会触发重播
            viewModel.updateMediaProfile(MediaProfileSettingAction.SetQuality(64))
            advanceUntilIdle()

            verifyOrder {
                mockPlayer.setHeader(emptyMap())
                mockPlayer.playUrl(any(), any())
            }
        }

    @Test
    fun `replaying a stream re-applies the headers of its signer`() =
        runTest(testDispatcher) {
            // 切档会重新取流：换档后下发给播放器的请求头必须跟着当前地址的签发接口走
            every { Prefs.apiType } returns DataApiType.App
            stubReplaySignedBy(BiliApiType.Web)
            viewModel.updateMediaProfile(MediaProfileSettingAction.SetQuality(64))
            advanceUntilIdle()
            clearMocks(mockPlayer, answers = false, recordedCalls = true)

            viewModel.updateMediaProfile(MediaProfileSettingAction.SetQuality(80))
            advanceUntilIdle()

            verifyOrder {
                mockPlayer.setHeader(webMediaHeaders)
                mockPlayer.playUrl(any(), any())
            }
        }

    // ── 取流接口的选择 ──────────────────────────────────────────

    /**
     * 等真实 IO 线程上的工作切回主线程。
     *
     * 测试调度器管不到 `Dispatchers.IO`：`advanceUntilIdle()` 返回时 IO 协程可能还没跑到切回主线程那一步。
     * 这里隔一小会儿就跑一遍主线程队列，直到 [done] 成立；超过 10 秒放弃，交给后面的断言报错。
     */
    private suspend fun TestScope.awaitOnMain(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!done() && System.currentTimeMillis() < deadline) {
            withContext(Dispatchers.Default) { delay(20) }
            runCurrent()
        }
    }

    /** 让两个接口返回可区分的流：番剧接口给 1080P+，普通视频接口给 1080P。 */
    private fun stubApiSpecificStreams() {
        coEvery { videoPlayRepository.getPgcPlayData(any(), any(), any(), any(), any()) } returns
            PlayData(
                dashVideos = listOf(dashVideo(112, 7, "avc1.640028", 1920, 1080)),
                dashAudios = listOf(dashAudio(30280)),
            )
        coEvery { videoPlayRepository.getPlayData(any(), any(), any()) } returns
            PlayData(
                dashVideos = listOf(dashVideo(80, 7, "avc1.640028", 1920, 1080)),
                dashAudios = listOf(dashAudio(30280)),
            )
    }

    /** 加载一次 [epid] 对应的视频并等取流返回、起播。 */
    private suspend fun TestScope.loadVideo(epid: Int?) {
        setVideoPlayer(mockPlayer)
        every { mockPlayer.currentPosition } returns 0L
        stubApiSpecificStreams()
        updateUiState { it.copy(aid = 1L, cid = 2L, epid = epid) }

        viewModel.loadVideoWithResources()
        awaitOnMain {
            viewModel.uiState.value.availableQuality
                .isNotEmpty()
        }
        runCurrent()
    }

    @Test
    fun `bangumi episodes get their streams from the pgc api`() =
        runTest(testDispatcher) {
            // 普通视频接口对 DRM 番剧不提供流（Web 返回 -404，App 只到 720P），必须走番剧接口
            loadVideo(epid = 469110)

            coVerify(exactly = 1) {
                videoPlayRepository.getPgcPlayData(
                    aid = 1L,
                    cid = 2L,
                    epid = 469110,
                    preferCodec = any(),
                    preferApiType = BiliApiType.Web,
                )
            }
            coVerify(exactly = 0) { videoPlayRepository.getPlayData(any(), any(), any()) }
        }

    @Test
    fun `ugc videos keep using the video api`() =
        runTest(testDispatcher) {
            loadVideo(epid = null)

            coVerify(exactly = 1) {
                videoPlayRepository.getPlayData(
                    aid = 1L,
                    cid = 2L,
                    preferApiType = BiliApiType.Web,
                )
            }
            coVerify(exactly = 0) { videoPlayRepository.getPgcPlayData(any(), any(), any(), any(), any()) }
        }

    @Test
    fun `first playback applies the headers of the signer`() =
        runTest(testDispatcher) {
            // 设置是 App，取回的地址却是 Web 签发的：起播时就要带上 Referer
            every { Prefs.apiType } returns DataApiType.App

            loadVideo(epid = null)

            verifyOrder {
                mockPlayer.setHeader(webMediaHeaders)
                mockPlayer.playUrl(any(), any())
            }
        }

    // ── 番剧分集的分集 ID ───────────────────────────────────────

    /** 一个重定向到番剧分集 [epid] 的视频详情（aid = 10）。 */
    private fun detailRedirectingToEpisode(epid: Int?): VideoDetail {
        val detail = fakeVideoDetail(cid = 111L)
        every { detail.redirectToEp } returns true
        every { detail.epid } returns epid
        return detail
    }

    /** 让仓库里现成的视频详情是 [detail]。 */
    private fun currentDetailIs(detail: VideoDetail?) {
        every { videoInfoRepository.videoDetail } returns MutableStateFlow(detail)
    }

    /** 让仓库在 `loadVideoDetail` 返回之后才有 [detail]（播放器内切集时不等详情）。 */
    private fun detailArrivesWithLoad(detail: VideoDetail) {
        val detailFlow = MutableStateFlow<VideoDetail?>(null)
        every { videoInfoRepository.videoDetail } returns detailFlow
        coEvery { videoInfoRepository.loadVideoDetail(any(), any(), any()) } coAnswers {
            detailFlow.value = detail
        }
    }

    /**
     * 进会话、加载一次详情并返回播放状态里的分集 ID。
     *
     * [initSession] 会启动时钟、在线人数这类周期任务，断言失败时也必须取消 `viewModelScope`，
     * 否则 `runTest` 收尾时会沿着虚拟时间无限推进。
     */
    private suspend fun TestScope.epidAfterLoadingDetail(epidFromRoute: Int? = null): Int? {
        initSession(aid = 10, cid = 111L)
        epidFromRoute?.let { routeEpid -> updateUiState { it.copy(epid = routeEpid) } }
        return try {
            viewModel.loadVideoDetail(aid = 10)
            runCurrent()
            viewModel.uiState.value.epid
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun `loadVideoDetail adopts the episode id of a detail redirecting to a bangumi episode`() =
        runTest(testDispatcher) {
            // 经视频详情页、搜索、历史打开的番剧分集，路由里没有分集 ID；详情的 redirect_url 里有。
            // 补上之后取流才会走番剧接口，否则 DRM 番剧在普通视频接口上拿不到流
            currentDetailIs(detailRedirectingToEpisode(epid = 5127858))

            assertThat(epidAfterLoadingDetail()).isEqualTo(5127858)
        }

    @Test
    fun `loadVideoDetail keeps the episode id given by the route`() =
        runTest(testDispatcher) {
            currentDetailIs(detailRedirectingToEpisode(epid = 5127858))

            assertThat(epidAfterLoadingDetail(epidFromRoute = 7)).isEqualTo(7)
        }

    @Test
    fun `loadVideoDetail leaves the episode id unset for a plain video`() =
        runTest(testDispatcher) {
            currentDetailIs(fakeVideoDetail(cid = 111L))

            assertThat(epidAfterLoadingDetail()).isNull()
        }

    @Test
    fun `loadVideoDetail ignores the episode id of a detail that does not redirect`() =
        runTest(testDispatcher) {
            // 分集 ID 只在详情确实重定向到番剧页时才算数
            val detail = fakeVideoDetail(cid = 111L)
            every { detail.epid } returns 5127858
            currentDetailIs(detail)

            assertThat(epidAfterLoadingDetail()).isNull()
        }

    @Test
    fun `playNewVideo refetches from the pgc api once the detail reveals a bangumi episode`() =
        runTest(testDispatcher) {
            // UGC 合集的列表项不带分集 ID：切过去时只能先按普通视频取流，详情回来才发现是番剧分集。
            // 不重新取的话 DRM 番剧在 Web 接口上直接报错，App 接口上只到 720P
            setVideoPlayer(mockPlayer)
            stubApiSpecificStreams()
            detailArrivesWithLoad(detailRedirectingToEpisode(epid = 5127858))

            viewModel.playNewVideo(VideoListItem(aid = 10, cid = 111L, title = "ep"))
            awaitOnMain {
                viewModel.uiState.value.availableQuality
                    .containsKey(112)
            }
            runCurrent()

            assertThat(viewModel.uiState.value.epid).isEqualTo(5127858)
            coVerify(exactly = 1) {
                videoPlayRepository.getPgcPlayData(
                    aid = 10L,
                    cid = 111L,
                    epid = 5127858,
                    preferCodec = any(),
                    preferApiType = BiliApiType.Web,
                )
            }
        }

    @Test
    fun `playNewVideo keeps the video api for a plain video`() =
        runTest(testDispatcher) {
            setVideoPlayer(mockPlayer)
            stubApiSpecificStreams()
            val detail = fakeVideoDetail(cid = 111L)
            every { detail.epid } returns 5127858
            detailArrivesWithLoad(detail)

            viewModel.playNewVideo(VideoListItem(aid = 10, cid = 111L, title = "video"))
            awaitOnMain {
                viewModel.uiState.value.availableQuality
                    .isNotEmpty()
            }
            runCurrent()

            assertThat(viewModel.uiState.value.epid).isNull()
            coVerify(exactly = 1) {
                videoPlayRepository.getPlayData(
                    aid = 10L,
                    cid = 111L,
                    preferApiType = BiliApiType.Web,
                )
            }
            coVerify(exactly = 0) { videoPlayRepository.getPgcPlayData(any(), any(), any(), any(), any()) }
        }

    @Test
    fun `playNewVideo fetches once when the list item already carries the episode id`() =
        runTest(testDispatcher) {
            // 番剧详情页填的播放列表自带分集 ID：取流一开始就走番剧接口，详情回来不必重来
            setVideoPlayer(mockPlayer)
            stubApiSpecificStreams()
            detailArrivesWithLoad(detailRedirectingToEpisode(epid = 5127858))

            viewModel.playNewVideo(VideoListItem(aid = 10, cid = 111L, epid = 5127858, title = "ep"))
            awaitOnMain {
                viewModel.uiState.value.availableQuality
                    .containsKey(112)
            }
            runCurrent()

            coVerify(exactly = 1) {
                videoPlayRepository.getPgcPlayData(
                    aid = 10L,
                    cid = 111L,
                    epid = 5127858,
                    preferCodec = any(),
                    preferApiType = BiliApiType.Web,
                )
            }
            coVerify(exactly = 0) { videoPlayRepository.getPlayData(any(), any(), any()) }
        }

    @Test
    fun `playNewVideo keeps the episode id when switching to another page of the same video`() =
        runTest(testDispatcher) {
            // 分 P 列表项不带分集 ID；番剧分集的各个分 P 共用同一个分集 ID，丢了就会退回普通视频接口
            setVideoPlayer(mockPlayer)
            stubApiSpecificStreams()
            initSession(aid = 10, cid = 111L)
            updateUiState { it.copy(epid = 5127858) }

            try {
                viewModel.playNewVideo(VideoListItem(aid = 10, cid = 222L, title = "P2"))
                awaitOnMain {
                    viewModel.uiState.value.availableQuality
                        .isNotEmpty()
                }

                coVerify(exactly = 1) {
                    videoPlayRepository.getPgcPlayData(
                        aid = 10L,
                        cid = 222L,
                        epid = 5127858,
                        preferCodec = any(),
                        preferApiType = BiliApiType.Web,
                    )
                }
                coVerify(exactly = 0) { videoPlayRepository.getPlayData(any(), any(), any()) }
            } finally {
                viewModel.viewModelScope.cancel()
            }
        }

    @Test
    fun `playNewVideo does not refetch for a video switched away from`() =
        runTest(testDispatcher) {
            // 连续切换时上一个视频的详情才回来：既不能把它的分集 ID 记到当前视频上，也不能为它重新取流
            setVideoPlayer(mockPlayer)
            stubApiSpecificStreams()
            val second = fakeVideoDetail(cid = 222L)
            every { second.aid } returns 20L
            val firstDetail = CompletableDeferred<Unit>()
            val detailFlow = MutableStateFlow<VideoDetail?>(null)
            every { videoInfoRepository.videoDetail } returns detailFlow
            coEvery { videoInfoRepository.loadVideoDetail(eq(10L), any(), any()) } coAnswers {
                firstDetail.await()
                detailFlow.value = detailRedirectingToEpisode(epid = 5127858)
            }
            coEvery { videoInfoRepository.loadVideoDetail(eq(20L), any(), any()) } coAnswers {
                detailFlow.value = second
            }

            viewModel.playNewVideo(VideoListItem(aid = 10, cid = 111L, title = "first"))
            viewModel.playNewVideo(VideoListItem(aid = 20, cid = 222L, title = "second"))
            awaitOnMain {
                viewModel.uiState.value.availableQuality
                    .isNotEmpty()
            }
            runCurrent()

            firstDetail.complete(Unit)
            runCurrent()

            assertThat(viewModel.uiState.value.epid).isNull()
            coVerify(exactly = 0) { videoPlayRepository.getPgcPlayData(any(), any(), any(), any(), any()) }
        }
}
