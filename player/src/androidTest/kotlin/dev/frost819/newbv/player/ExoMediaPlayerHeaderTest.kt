package dev.frost819.newbv.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import dev.frost819.newbv.player.impl.exo.ExoMediaPlayer
import dev.frost819.newbv.player.impl.exo.MediaRequestHeaders
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * [ExoMediaPlayer.setHeader] 的插桩测试。
 *
 * 播放地址是否要带 Referer 取决于签发它的接口，同一台设备上两种地址都可能出现，
 * 所以请求头必须在每次起播前都能换掉。这里用本地 MockWebServer 当媒体源，
 * 从服务端收到的请求上核对 Referer，不依赖外部网络。
 */
@RunWith(AndroidJUnit4::class)
class ExoMediaPlayerHeaderTest {
    private companion object {
        private const val OPTIONS_REFERER = "https://www.bilibili.com"
        private const val LATCH_TIMEOUT_SEC = 30L

        /** 起播之后再留出这段时间，把后续的媒体请求也收进来一起核对。 */
        private const val SETTLE_MILLIS = 1000L
    }

    private lateinit var context: Context
    private lateinit var player: ExoMediaPlayer
    private lateinit var server: MockWebServer

    private fun runOnMain(block: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { block() }
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        val video = Buffer().write(context.assets.open("test_video.mp4").use { it.readBytes() })
        // 任何路径都返回这段视频：一次播放发出几个请求由加载器决定，不排固定数目的响应
        server =
            MockWebServer().apply {
                dispatcher =
                    object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest): MockResponse =
                            MockResponse().setBody(video.clone())
                    }
                start()
            }
        // ExoPlayer 只能在主线程上创建和访问
        runOnMain {
            player =
                ExoMediaPlayer(
                    context = context,
                    options = VideoPlayerOptions(userAgent = "test-agent", referer = OPTIONS_REFERER),
                    httpClient = OkHttpUtil.generateCustomSslOkHttpClient(context),
                )
        }
    }

    @After
    fun teardown() {
        runOnMain {
            if (this::player.isInitialized) player.release()
        }
        server.shutdown()
    }

    /** 播放 [path] 直到就绪，返回这次播放期间服务端收到的请求。 */
    private fun playUntilReady(path: String): List<RecordedRequest> {
        val readyLatch = CountDownLatch(1)
        val errorRef = AtomicReference<Exception?>(null)
        val listener =
            object : VideoPlayerListener {
                override fun onError(error: Exception) {
                    errorRef.set(error)
                }

                override fun onReady() {
                    readyLatch.countDown()
                }

                override fun onPlay() {}

                override fun onPause() {}

                override fun onBuffering() {}

                override fun onEnd() {}

                override fun onSeekBack(seekBackIncrementMs: Long) {}

                override fun onSeekForward(seekForwardIncrementMs: Long) {}
            }
        // MockWebServer.url 会做一次反向解析，主线程上不允许；地址在进来之前算好
        val url = server.url(path).toString()
        runOnMain {
            player.setPlayerEventListener(listener)
            player.playUrl(url, null)
            player.prepare()
        }
        check(readyLatch.await(LATCH_TIMEOUT_SEC, TimeUnit.SECONDS)) {
            // 播放器给的异常层层包着，根因（4xx、明文被拦、解码失败）只在链条末端
            val causes = generateSequence<Throwable>(errorRef.get()) { it.cause }.toList()
            "onReady not received within ${LATCH_TIMEOUT_SEC}s. Error: $causes"
        }
        Thread.sleep(SETTLE_MILLIS)
        runOnMain { player.stop() }

        return generateSequence { server.takeRequest(300, TimeUnit.MILLISECONDS) }.toList()
    }

    @Test
    fun mediaRequests_carryTheRefererFromOptionsByDefault() {
        val requests = playUntilReady("/default.m4s")

        assertThat(requests).isNotEmpty()
        requests.forEach { request ->
            assertThat(request.path).isEqualTo("/default.m4s")
            assertThat(request.getHeader("Referer")).isEqualTo(OPTIONS_REFERER)
        }
    }

    @Test
    fun setHeader_replacesTheRefererOfLaterMediaRequests() {
        val webSignedReferer = "https://example.com/signed-by-web"
        runOnMain { player.setHeader(mapOf(MediaRequestHeaders.REFERER_HEADER to webSignedReferer)) }

        val requests = playUntilReady("/web-signed.m4s")

        // 下发的是 setHeader 给的值，不是播放器选项里的初值
        assertThat(requests).isNotEmpty()
        requests.forEach { request ->
            assertThat(request.path).isEqualTo("/web-signed.m4s")
            assertThat(request.getHeader("Referer")).isEqualTo(webSignedReferer)
        }
    }

    @Test
    fun setHeader_withAnEmptyMapDropsTheRefererOfLaterMediaRequests() {
        // App 接口签发的地址带了 Referer 反而会 403：空表要把之前的头整体换掉
        runOnMain { player.setHeader(emptyMap()) }

        val requests = playUntilReady("/app-signed.m4s")

        assertThat(requests).isNotEmpty()
        requests.forEach { request ->
            assertThat(request.path).isEqualTo("/app-signed.m4s")
            assertThat(request.getHeader("Referer")).isNull()
        }
    }
}
