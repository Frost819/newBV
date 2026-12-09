package dev.frost819.newbv.biliapi.repositories

import bilibili.pgc.gateway.player.v2.PlayURLGrpcKt
import bilibili.pgc.gateway.player.v2.PlayViewReply
import bilibili.pgc.gateway.player.v2.PlayViewReq
import bilibili.pgc.gateway.player.v2.dashItem
import bilibili.pgc.gateway.player.v2.dashVideo
import bilibili.pgc.gateway.player.v2.playViewBusinessInfo
import bilibili.pgc.gateway.player.v2.playViewReply
import bilibili.pgc.gateway.player.v2.stream
import bilibili.pgc.gateway.player.v2.streamInfo
import bilibili.pgc.gateway.player.v2.videoInfo
import com.google.common.truth.Truth.assertThat
import dev.frost819.newbv.biliapi.entity.ApiType
import dev.frost819.newbv.biliapi.entity.CodeType
import dev.frost819.newbv.biliapi.entity.PlayData
import dev.frost819.newbv.biliapi.entity.PlayUrlFlags
import dev.frost819.newbv.biliapi.entity.video.HeartbeatVideoType
import dev.frost819.newbv.biliapi.http.BiliHttpApi
import dev.frost819.newbv.biliapi.http.entity.BiliResponse
import dev.frost819.newbv.biliapi.http.entity.danmaku.DanmakuData
import dev.frost819.newbv.biliapi.http.entity.video.Dash
import dev.frost819.newbv.biliapi.http.entity.video.DashData
import dev.frost819.newbv.biliapi.http.entity.video.DashDolby
import dev.frost819.newbv.biliapi.http.entity.video.DashFlac
import dev.frost819.newbv.biliapi.http.entity.video.Durl
import dev.frost819.newbv.biliapi.http.entity.video.PlayUrlData
import dev.frost819.newbv.biliapi.http.entity.video.PlayUrlV2Data
import dev.frost819.newbv.biliapi.http.entity.video.SegmentBase
import dev.frost819.newbv.biliapi.http.entity.video.SupportFormat
import dev.frost819.newbv.biliapi.http.entity.video.VideoMoreInfo
import dev.frost819.newbv.biliapi.http.entity.video.VideoShot
import io.grpc.inprocess.InProcessChannelBuilder
import io.grpc.inprocess.InProcessServerBuilder
import io.mockk.MockKMatcherScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.concurrent.CopyOnWriteArrayList

/**
 * [VideoPlayRepository] 的单元测试。
 *
 * 通过 MockK 模拟 [BiliHttpApi] 单例，验证 Web 路径下的播放数据获取、
 * PGC 播放数据、字幕、心跳、弹幕蒙版、视频截图等功能。
 * gRPC 路径因 [ChannelRepository.defaultChannel] 为 null 而走 stub 为 null 的降级逻辑。
 */
class VideoPlayRepositoryUnitTest {
    private lateinit var repository: VideoPlayRepository
    private lateinit var authRepository: AuthRepository
    private lateinit var channelRepository: ChannelRepository

    companion object {
        private const val AID = 993403941L
        private const val CID = 1051761130L
        private const val EPID = 469110
        private const val BILI_JCT = "test-bili-jct"
        private const val ACCESS_TOKEN = "test-access-token"
    }

    @BeforeEach
    fun setUp() {
        mockkObject(BiliHttpApi)
        authRepository = AuthRepository()
        authRepository.biliJct = BILI_JCT
        authRepository.accessToken = ACCESS_TOKEN
        channelRepository = ChannelRepository()
        repository = VideoPlayRepository(authRepository, channelRepository)
    }

    @AfterEach
    fun tearDown() {
        unmockkObject(BiliHttpApi)
    }

    // ------------------------------------------------------------------
    // getPlayData - Web
    // ------------------------------------------------------------------

    @Test
    fun `getPlayData Web returns PlayData with dash videos`() =
        runTest {
            val playUrlData = fakePlayUrlDataWithDash()
            coEvery {
                BiliHttpApi.getVideoPlayUrl(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            } returns
                BiliResponse(code = 0, message = "", data = playUrlData)

            val result = repository.getPlayData(aid = AID, cid = CID, preferApiType = ApiType.Web)

            assertThat(result.dashVideos).hasSize(1)
            assertThat(result.dashVideos[0].quality).isEqualTo(80)
            assertThat(result.dashVideos[0].baseUrl).isEqualTo("https://video.example.com/80.m4s")
            assertThat(result.dashVideos[0].codecId).isEqualTo(7)
            assertThat(result.dashAudios).hasSize(1)
            assertThat(result.dashAudios[0].baseUrl).isEqualTo("https://audio.example.com/30280.m4s")
            assertThat(result.needPay).isFalse()
        }

    @Test
    fun `getPlayData Web maps preview durl when dash is null`() =
        runTest {
            val playUrlData = fakePlayUrlDataWithDurlOnly()
            coEvery {
                BiliHttpApi.getVideoPlayUrl(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            } returns
                BiliResponse(code = 0, message = "", data = playUrlData)

            val result = repository.getPlayData(aid = AID, cid = CID, preferApiType = ApiType.Web)

            assertThat(result.dashVideos).hasSize(1)
            assertThat(result.dashVideos[0].baseUrl).isEqualTo("https://video.example.com/preview.flv")
            assertThat(result.dashVideos[0].quality).isEqualTo(80)
            assertThat(result.needPay).isTrue()
        }

    @Test
    fun `getPlayData Web maps dolby and flac audio`() =
        runTest {
            val playUrlData = fakePlayUrlDataWithDolbyAndFlac()
            coEvery {
                BiliHttpApi.getVideoPlayUrl(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            } returns
                BiliResponse(code = 0, message = "", data = playUrlData)

            val result = repository.getPlayData(aid = AID, cid = CID, preferApiType = ApiType.Web)

            assertThat(result.dolby).isNotNull()
            assertThat(result.dolby!!.codecId).isEqualTo(30250)
            assertThat(result.flac).isNotNull()
            assertThat(result.flac!!.codecId).isEqualTo(30251)
        }

    @Test
    fun `getPlayData Web maps codec map from supportFormats`() =
        runTest {
            val playUrlData = fakePlayUrlDataWithDash()
            coEvery {
                BiliHttpApi.getVideoPlayUrl(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            } returns
                BiliResponse(code = 0, message = "", data = playUrlData)

            val result = repository.getPlayData(aid = AID, cid = CID, preferApiType = ApiType.Web)

            assertThat(result.codec).containsKey(80)
            assertThat(result.codec[80]).containsExactly("avc1.640032,mp4a.40.2")
        }

    @Test
    fun `getPlayData Web passes fnval 4048 and qn 127`() =
        runTest {
            coEvery {
                BiliHttpApi.getVideoPlayUrl(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            } returns
                BiliResponse(code = 0, message = "", data = fakePlayUrlDataWithDash())

            repository.getPlayData(aid = AID, cid = CID, preferApiType = ApiType.Web)

            coVerify {
                BiliHttpApi.getVideoPlayUrl(
                    av = eq(AID),
                    cid = eq(CID),
                    fnval = eq(4048),
                    qn = eq(127),
                    fnver = eq(0),
                    fourk = eq(1),
                )
            }
        }

    // ------------------------------------------------------------------
    // getPlayData - App (channel is null, stub is null)
    // ------------------------------------------------------------------

    @Test
    fun `getPlayData App throws when all codec types fail with null channel`() =
        runTest {
            assertThrows<IllegalStateException> {
                repository.getPlayData(aid = AID, cid = CID, preferApiType = ApiType.App)
            }
        }

    // ------------------------------------------------------------------
    // getPgcPlayData - Web
    // ------------------------------------------------------------------

    @Test
    fun `getPgcPlayData Web returns PlayData from PlayUrlV2Data`() =
        runTest {
            val playUrlV2Data = fakePlayUrlV2Data()
            coEvery {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            } returns
                BiliResponse(code = 0, message = "", data = playUrlV2Data)

            val result =
                repository.getPgcPlayData(
                    aid = AID,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.Web,
                )

            assertThat(result.dashVideos).hasSize(1)
            assertThat(result.dashVideos[0].quality).isEqualTo(80)
            assertThat(result.needPay).isFalse()
        }

    @Test
    fun `getPgcPlayData Web passes fnval 4048, qn 127 and the DRM flag`() =
        runTest {
            coEvery {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            } returns
                BiliResponse(code = 0, message = "", data = fakePlayUrlV2Data())

            val result =
                repository.getPgcPlayData(aid = AID, cid = CID, epid = EPID, preferApiType = ApiType.Web)

            // DRM 番剧不声明 DRM 能力只给到 720P，声明后放行到 1080P 高码率 / HDR 真彩；对普通番剧没有影响
            coVerify {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    av = eq(AID),
                    cid = eq(CID),
                    epid = eq(EPID),
                    fnval = eq(4048),
                    qn = eq(127),
                    fnver = eq(0),
                    fourk = eq(1),
                    drmTechType = eq(PlayUrlFlags.DRM_TECH_TYPE_WIDEVINE),
                )
            }
            assertThat(result.urlSignedBy).isEqualTo(ApiType.Web)
        }

    // ------------------------------------------------------------------
    // getPgcPlayData - App (channel is null, stub is null)
    // ------------------------------------------------------------------

    @Test
    fun `getPgcPlayData App throws when all codec types fail with null channel`() =
        runTest {
            assertThrows<IllegalStateException> {
                repository.getPgcPlayData(aid = AID, cid = CID, epid = EPID, preferApiType = ApiType.App)
            }
        }

    // ------------------------------------------------------------------
    // getPgcPlayData - Web（DRM 番剧）
    // ------------------------------------------------------------------

    @Test
    fun `getPgcPlayData Web retries without the DRM flag when served encrypted streams`() =
        runTest {
            // 第一条响应带 widevine_pssh：本端解不了密，必须换一份不带声明的请求
            stubPgcPlayUrlV2(ok(fakePlayUrlV2Data().withWidevinePssh()), ok(fakePlayUrlV2Data()))

            val result =
                repository.getPgcPlayData(aid = AID, cid = CID, epid = EPID, preferApiType = ApiType.Web)

            assertThat(result.dashVideos.single().baseUrl).isEqualTo("https://video.example.com/80.m4s")
            coVerify(exactly = 1) {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    eq(PlayUrlFlags.DRM_TECH_TYPE_WIDEVINE),
                    any(),
                )
            }
            coVerify(exactly = 1) {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    isNull(),
                    any(),
                )
            }
        }

    @Test
    fun `getPgcPlayData Web retries when the response only carries drm_type`() =
        runTest {
            val drmTyped =
                fakePlayUrlV2Data().let { it.copy(videoInfo = it.videoInfo.copy(drmType = "widevine")) }
            stubPgcPlayUrlV2(ok(drmTyped), ok(fakePlayUrlV2Data()))

            repository.getPgcPlayData(aid = AID, cid = CID, epid = EPID, preferApiType = ApiType.Web)

            verifyPgcPlayUrlCalls(times = 2)
        }

    @Test
    fun `getPgcPlayData Web does not retry when the streams are clear`() =
        runTest {
            stubPgcPlayUrlV2(ok(fakePlayUrlV2Data()))

            repository.getPgcPlayData(aid = AID, cid = CID, epid = EPID, preferApiType = ApiType.Web)

            verifyPgcPlayUrlCalls(times = 1)
        }

    // ------------------------------------------------------------------
    // getPgcPlayData - App（DRM 番剧借用 Web 取流；gRPC 走进程内假服务）
    // ------------------------------------------------------------------

    @Test
    fun `getPgcPlayData App borrows web streams for a DRM bangumi`() =
        withFakePgcServer(appReply(qn = 64)) { channelRepository, server ->
            every { BiliHttpApi.sessData } returns "test-sessdata"
            // Web 借来的流最高 1080P，高于 App 给的 720P
            stubPgcPlayUrlV2(ok(fakePlayUrlV2Data()))

            val result =
                appRepository(channelRepository).getPgcPlayData(
                    aid = AID,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.App,
                )

            assertThat(result.dashVideos.single().baseUrl).isEqualTo("https://video.example.com/80.m4s")
            assertThat(result.urlSignedBy).isEqualTo(ApiType.Web)
            // 借 Web 取流时同样声明 DRM 能力
            coVerify(exactly = 1) {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    eq(AID),
                    any(),
                    eq(EPID),
                    eq(CID),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    eq(PlayUrlFlags.DRM_TECH_TYPE_WIDEVINE),
                    any(),
                )
            }
            // 三种编码各请求一次
            assertThat(server.requests).hasSize(3)
            assertThat(server.requests.map { it.preferCodecType })
                .containsExactlyElementsIn(
                    listOf(CodeType.Code264, CodeType.Code265, CodeType.CodeAv1).map { it.toPgcPlayUrlCodeType() },
                )
        }

    @Test
    fun `getPgcPlayData App keeps the app streams when the web offers no higher quality`() =
        withFakePgcServer(appReply(qn = 80)) { channelRepository, _ ->
            every { BiliHttpApi.sessData } returns "test-sessdata"
            // 同样是 1080P：没有更高清晰度可拿，App 签发的地址更稳妥
            stubPgcPlayUrlV2(ok(fakePlayUrlV2Data()))

            val result = fetchPgcFromApp(channelRepository)

            assertThat(result.dashVideos.single().baseUrl).isEqualTo("https://app.example.com/video-80.m4s")
            assertThat(result.urlSignedBy).isEqualTo(ApiType.App)
        }

    @Test
    fun `getPgcPlayData App keeps the app streams when the web request fails`() =
        withFakePgcServer(appReply(qn = 64)) { channelRepository, _ ->
            every { BiliHttpApi.sessData } returns "test-sessdata"
            coEvery { anyPgcPlayUrlCall() } throws RuntimeException("risk control")

            val result = fetchPgcFromApp(channelRepository)

            // Web 被风控不影响播放：退回 App 的 720P
            assertThat(result.dashVideos.single().baseUrl).isEqualTo("https://app.example.com/video-64.m4s")
            assertThat(result.urlSignedBy).isEqualTo(ApiType.App)
        }

    @Test
    fun `getPgcPlayData App skips the web request when not logged in`() =
        withFakePgcServer(appReply(qn = 64)) { channelRepository, _ ->
            every { BiliHttpApi.sessData } returns ""

            val result = fetchPgcFromApp(channelRepository)

            // 匿名时 Web 拿不到比 App 更高的清晰度，不必多一次请求
            assertThat(result.dashVideos.single().baseUrl).isEqualTo("https://app.example.com/video-64.m4s")
            verifyPgcPlayUrlCalls(times = 0)
        }

    @Test
    fun `getPgcPlayData App never consults the web for a non-DRM bangumi`() =
        withFakePgcServer(appReply(qn = 112, drm = false)) { channelRepository, _ ->
            every { BiliHttpApi.sessData } returns "test-sessdata"

            val result = fetchPgcFromApp(channelRepository)

            assertThat(result.dashVideos.single().baseUrl).isEqualTo("https://app.example.com/video-112.m4s")
            verifyPgcPlayUrlCalls(times = 0)
        }

    // ------------------------------------------------------------------
    // getSubtitle - Web
    // ------------------------------------------------------------------

    @Test
    fun `getSubtitle Web maps subtitle items`() =
        runTest {
            val videoMoreInfo = fakeVideoMoreInfoWithSubtitles()
            coEvery { BiliHttpApi.getVideoMoreInfo(any(), any()) } returns
                BiliResponse(code = 0, message = "", data = videoMoreInfo)

            val result = repository.getSubtitle(aid = AID, cid = CID, preferApiType = ApiType.Web)

            assertThat(result).hasSize(2)
            assertThat(result[0].lang).isEqualTo("zh-Hans")
            assertThat(result[0].langDoc).isEqualTo("中文（简体）")
            assertThat(result[0].type).isEqualTo(dev.frost819.newbv.biliapi.entity.video.SubtitleType.CC)
            assertThat(result[1].lang).isEqualTo("ai-zh")
            assertThat(result[1].type).isEqualTo(dev.frost819.newbv.biliapi.entity.video.SubtitleType.AI)
        }

    @Test
    fun `getSubtitle Web returns empty list when subtitle is null`() =
        runTest {
            coEvery { BiliHttpApi.getVideoMoreInfo(any(), any()) } returns
                BiliResponse(code = 0, message = "", data = fakeVideoMoreInfoNoSubtitle())

            val result = repository.getSubtitle(aid = AID, cid = CID, preferApiType = ApiType.Web)

            assertThat(result).isEmpty()
        }

    @Test
    fun `getSubtitle Web returns empty list when subtitles list is empty`() =
        runTest {
            val videoMoreInfo =
                fakeVideoMoreInfoNoSubtitle().copy(
                    subtitle =
                        VideoMoreInfo.Subtitle(
                            allowSubmit = false,
                            lan = "",
                            lanDoc = "",
                            subtitles = emptyList(),
                        ),
                )
            coEvery { BiliHttpApi.getVideoMoreInfo(any(), any()) } returns
                BiliResponse(code = 0, message = "", data = videoMoreInfo)

            val result = repository.getSubtitle(aid = AID, cid = CID, preferApiType = ApiType.Web)

            assertThat(result).isEmpty()
        }

    // ------------------------------------------------------------------
    // getSubtitle - App (channel is null, stub is null)
    // ------------------------------------------------------------------

    @Test
    fun `getSubtitle App returns empty list when danmakuStub is null`() =
        runTest {
            val result = repository.getSubtitle(aid = AID, cid = CID, preferApiType = ApiType.App)

            assertThat(result).isEmpty()
        }

    // ------------------------------------------------------------------
    // sendHeartbeat
    // ------------------------------------------------------------------

    @Test
    fun `sendHeartbeat Web calls BiliHttpApi sendHeartbeat with csrf`() =
        runTest {
            coEvery {
                BiliHttpApi.sendHeartbeat(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            } returns
                "{\"code\":0}"

            repository.sendHeartbeat(
                aid = AID,
                cid = CID,
                time = 60,
                preferApiType = ApiType.Web,
            )

            coVerify {
                BiliHttpApi.sendHeartbeat(
                    avid = eq(AID),
                    cid = eq(CID),
                    playedTime = eq(60),
                    type = eq(HeartbeatVideoType.Video.value),
                    csrf = eq(BILI_JCT),
                )
            }
        }

    @Test
    fun `sendHeartbeat App uses HTTP App API not gRPC`() =
        runTest {
            coEvery {
                BiliHttpApi.sendHeartbeatApp(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            } returns "{\"code\":0}"

            repository.sendHeartbeat(aid = AID, cid = CID, time = 30, preferApiType = ApiType.App)

            coVerify {
                BiliHttpApi.sendHeartbeatApp(
                    avid = eq(AID),
                    cid = eq(CID),
                    playedTime = eq(30),
                    type = eq(HeartbeatVideoType.Video.value),
                    accessKey = any(),
                )
            }
        }

    @Test
    fun `sendHeartbeat Web uses null csrf when biliJct is null`() =
        runTest {
            authRepository.biliJct = null
            coEvery {
                BiliHttpApi.sendHeartbeat(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            } returns
                "{\"code\":0}"

            repository.sendHeartbeat(aid = AID, cid = CID, time = 10, preferApiType = ApiType.Web)

            coVerify {
                BiliHttpApi.sendHeartbeat(
                    avid = eq(AID),
                    cid = eq(CID),
                    playedTime = eq(10),
                    type = eq(HeartbeatVideoType.Video.value),
                    csrf = isNull(),
                )
            }
        }

    @Test
    fun `sendHeartbeat Web passes season type and subType`() =
        runTest {
            coEvery {
                BiliHttpApi.sendHeartbeat(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            } returns
                "{\"code\":0}"

            repository.sendHeartbeat(
                aid = AID,
                cid = CID,
                time = 100,
                type = HeartbeatVideoType.Season,
                subType = 4,
                epid = 706666,
                seasonId = 39707,
                preferApiType = ApiType.Web,
            )

            coVerify {
                BiliHttpApi.sendHeartbeat(
                    avid = eq(AID),
                    cid = eq(CID),
                    playedTime = eq(100),
                    type = eq(HeartbeatVideoType.Season.value),
                    subType = eq(4),
                    epid = eq(706666),
                    sid = eq(39707),
                    csrf = eq(BILI_JCT),
                )
            }
        }

    @Test
    fun `sendHeartbeat App passes accessKey from auth`() =
        runTest {
            coEvery {
                BiliHttpApi.sendHeartbeatApp(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            } returns "{\"code\":0}"

            repository.sendHeartbeat(aid = AID, cid = CID, time = 5, preferApiType = ApiType.App)

            coVerify {
                BiliHttpApi.sendHeartbeatApp(
                    avid = eq(AID),
                    cid = eq(CID),
                    playedTime = eq(5),
                    type = eq(HeartbeatVideoType.Video.value),
                    accessKey = eq(ACCESS_TOKEN),
                )
            }
        }

    // ------------------------------------------------------------------
    // getDanmakuMask - Web
    // ------------------------------------------------------------------

    @Test
    fun `getDanmakuMask Web returns null when dmMask is null`() =
        runTest {
            coEvery { BiliHttpApi.getVideoMoreInfo(any(), any()) } returns
                BiliResponse(code = 0, message = "", data = fakeVideoMoreInfoNoSubtitle())

            val result = repository.getDanmakuMask(aid = AID, cid = CID, preferApiType = ApiType.Web)

            assertThat(result).isNull()
        }

    // ------------------------------------------------------------------
    // getDanmakuMask - App (channel is null, stub is null)
    // ------------------------------------------------------------------

    @Test
    fun `getDanmakuMask App returns null when danmakuStub is null`() =
        runTest {
            val result = repository.getDanmakuMask(aid = AID, cid = CID, preferApiType = ApiType.App)

            assertThat(result).isNull()
        }

    // ------------------------------------------------------------------
    // getVideoShot - Web
    // ------------------------------------------------------------------

    @Test
    fun `getVideoShot Web returns null when pvData is null and images empty`() =
        runTest {
            val videoShot =
                dev.frost819.newbv.biliapi.http.entity.video.VideoShot(
                    pvData = null,
                    image = emptyList(),
                )
            coEvery { BiliHttpApi.getWebVideoShot(any(), any(), any(), any()) } returns
                BiliResponse(code = 0, message = "", data = videoShot)

            val result = repository.getVideoShot(aid = AID, cid = CID, preferApiType = ApiType.Web)

            assertThat(result).isNull()
        }

    @Test
    fun `getVideoShot Web returns null when image download fails`() =
        runTest {
            val videoShot =
                dev.frost819.newbv.biliapi.http.entity.video.VideoShot(
                    pvData = "https://pv.example.com/data.bin",
                    image = listOf("https://img.example.com/shot.jpg"),
                )
            coEvery { BiliHttpApi.getWebVideoShot(any(), any(), any(), any()) } returns
                BiliResponse(code = 0, message = "", data = videoShot)
            coEvery { BiliHttpApi.download(any()) } throws RuntimeException("network error")

            val result = repository.getVideoShot(aid = AID, cid = CID, preferApiType = ApiType.Web)

            assertThat(result).isNull()
        }

    // ------------------------------------------------------------------
    // getVideoShot - App
    // ------------------------------------------------------------------

    @Test
    @Disabled("Video shots are Web-only")
    fun `getVideoShot App returns null when pvData is null and images empty`() =
        runTest {
            val videoShot =
                dev.frost819.newbv.biliapi.http.entity.video.VideoShot(
                    pvData = null,
                    image = emptyList(),
                )
            coEvery { BiliHttpApi.getAppVideoShot(any(), any()) } returns
                BiliResponse(code = 0, message = "", data = videoShot)

            val result = repository.getVideoShot(aid = AID, cid = CID, preferApiType = ApiType.App)

            assertThat(result).isNull()
        }

    @Test
    fun `getVideoShot Web calls getWebVideoShot with aid and cid`() =
        runTest {
            coEvery { BiliHttpApi.getWebVideoShot(any(), any(), any(), any()) } returns
                BiliResponse(
                    code = 0,
                    message = "",
                    data =
                        dev.frost819.newbv.biliapi.http.entity.video
                            .VideoShot(),
                )

            repository.getVideoShot(aid = AID, cid = CID, preferApiType = ApiType.Web)

            coVerify {
                BiliHttpApi.getWebVideoShot(aid = eq(AID), cid = eq(CID))
            }
        }

    @Test
    @Disabled("Video shots are Web-only")
    fun `getVideoShot App calls getAppVideoShot with aid and cid`() =
        runTest {
            coEvery { BiliHttpApi.getAppVideoShot(any(), any()) } returns
                BiliResponse(
                    code = 0,
                    message = "",
                    data =
                        dev.frost819.newbv.biliapi.http.entity.video
                            .VideoShot(),
                )

            repository.getVideoShot(aid = AID, cid = CID, preferApiType = ApiType.App)

            coVerify {
                BiliHttpApi.getAppVideoShot(aid = eq(AID), cid = eq(CID))
            }
        }

    // ------------------------------------------------------------------
    // getDanmakuSegment
    // ------------------------------------------------------------------

    @Test
    fun `getDanmakuSegment Web calls HTTP seg API with aid cid and segmentIndex`() =
        runTest {
            val fake = listOf(fakeDanmakuData(61.5f), fakeDanmakuData(62f))
            coEvery {
                BiliHttpApi.getDanmakuSeg(cid = any(), avid = any(), segmentIndex = any())
            } returns fake

            val result =
                repository.getDanmakuSegment(
                    aid = AID,
                    cid = CID,
                    segmentIndex = 1,
                    preferApiType = ApiType.Web,
                )

            assertThat(result).hasSize(2)
            assertThat(result[0].dmid).isEqualTo(fake[0].dmid)
            coVerify {
                BiliHttpApi.getDanmakuSeg(
                    cid = eq(CID),
                    avid = eq(AID),
                    segmentIndex = eq(1),
                )
            }
        }

    @Test
    fun `getDanmakuSegment App throws when danmakuStub is null`() =
        runTest {
            assertThrows<IllegalStateException> {
                repository.getDanmakuSegment(
                    aid = AID,
                    cid = CID,
                    segmentIndex = 1,
                    preferApiType = ApiType.App,
                )
            }
        }

    @Test
    fun `getDanmakuSegment Web propagates network error`() =
        runTest {
            coEvery {
                BiliHttpApi.getDanmakuSeg(cid = any(), avid = any(), segmentIndex = any())
            } throws RuntimeException("network error")

            assertThrows<RuntimeException> {
                repository.getDanmakuSegment(
                    aid = AID,
                    cid = CID,
                    segmentIndex = 2,
                    preferApiType = ApiType.Web,
                )
            }
        }

    // ------------------------------------------------------------------
    // 测试夹具
    // ------------------------------------------------------------------

    private fun fakeDanmakuData(time: Float): DanmakuData =
        DanmakuData(
            time = time,
            type = 1,
            size = 25,
            color = 0xFFFFFF,
            timestamp = 1700000000,
            pool = 0,
            midHash = "hash",
            dmid = (time * 1000).toLong(),
            level = 5,
            text = "seg danmaku",
        )

    private fun fakePlayUrlDataWithDash(): PlayUrlData =
        PlayUrlData(
            from = "server",
            result = "suee",
            message = "",
            quality = 80,
            format = "flv",
            timeLength = 300000,
            acceptFormat = "flv,flv720,flv480",
            videoCodecId = 7,
            seekParam = "start",
            seekType = "offset",
            dash =
                Dash(
                    duration = 300,
                    minBufferTime = 1.5f,
                    video =
                        listOf(
                            DashData(
                                id = 80,
                                baseUrl = "https://video.example.com/80.m4s",
                                backupUrl = listOf("https://backup.example.com/80.m4s"),
                                bandwidth = 500000,
                                mimeType = "video/mp4",
                                codecs = "avc1.640032",
                                width = 1920,
                                height = 1080,
                                frameRate = "60",
                                sar = "1:1",
                                startWithSap = 1,
                                segmentBase = SegmentBase(initialization = "0-1000", indexRange = "1001-2000"),
                                codecId = 7,
                            ),
                        ),
                    audio =
                        listOf(
                            DashData(
                                id = 30280,
                                baseUrl = "https://audio.example.com/30280.m4s",
                                backupUrl = emptyList(),
                                bandwidth = 128000,
                                mimeType = "audio/mp4",
                                codecs = "mp4a.40.2",
                                width = 0,
                                height = 0,
                                frameRate = "",
                                sar = "",
                                startWithSap = 0,
                                segmentBase = SegmentBase(initialization = "0-500", indexRange = "501-1000"),
                                codecId = 0,
                            ),
                        ),
                    dolby = DashDolby(),
                    flac = null,
                ),
            supportFormats =
                listOf(
                    SupportFormat(
                        quality = 80,
                        format = "flv",
                        newDescription = "1080P",
                        description = "1080P",
                        displayDesc = "1080P",
                        superScript = "",
                        codecs = listOf("avc1.640032,mp4a.40.2"),
                    ),
                ),
        )

    private fun fakePlayUrlDataWithDolbyAndFlac(): PlayUrlData =
        PlayUrlData(
            from = "server",
            result = "suee",
            message = "",
            quality = 80,
            format = "flv",
            timeLength = 300000,
            acceptFormat = "flv",
            videoCodecId = 7,
            seekParam = "start",
            seekType = "offset",
            dash =
                Dash(
                    duration = 300,
                    minBufferTime = 1.5f,
                    video =
                        listOf(
                            DashData(
                                id = 80,
                                baseUrl = "https://video.example.com/80.m4s",
                                backupUrl = emptyList(),
                                bandwidth = 500000,
                                mimeType = "video/mp4",
                                codecs = "avc1.640032",
                                width = 1920,
                                height = 1080,
                                frameRate = "60",
                                sar = "1:1",
                                startWithSap = 1,
                                segmentBase = SegmentBase(initialization = "0-1000", indexRange = "1001-2000"),
                                codecId = 7,
                            ),
                        ),
                    audio =
                        listOf(
                            DashData(
                                id = 30280,
                                baseUrl = "https://audio.example.com/30280.m4s",
                                backupUrl = emptyList(),
                                bandwidth = 128000,
                                mimeType = "audio/mp4",
                                codecs = "mp4a.40.2",
                                width = 0,
                                height = 0,
                                frameRate = "",
                                sar = "",
                                startWithSap = 0,
                                segmentBase = SegmentBase(initialization = "0-500", indexRange = "501-1000"),
                                codecId = 0,
                            ),
                        ),
                    dolby =
                        DashDolby(
                            audio =
                                listOf(
                                    DashData(
                                        id = 30250,
                                        baseUrl = "https://audio.example.com/dolby.m4s",
                                        backupUrl = emptyList(),
                                        bandwidth = 256000,
                                        mimeType = "audio/mp4",
                                        codecs = "ec-3",
                                        width = 0,
                                        height = 0,
                                        frameRate = "",
                                        sar = "",
                                        startWithSap = 0,
                                        segmentBase = SegmentBase(initialization = "0-500", indexRange = "501-1000"),
                                        codecId = 0,
                                    ),
                                ),
                            type = 2,
                        ),
                    flac =
                        DashFlac(
                            display = true,
                            audio =
                                DashData(
                                    id = 30251,
                                    baseUrl = "https://audio.example.com/flac.m4s",
                                    backupUrl = emptyList(),
                                    bandwidth = 320000,
                                    mimeType = "audio/mp4",
                                    codecs = "fLaC",
                                    width = 0,
                                    height = 0,
                                    frameRate = "",
                                    sar = "",
                                    startWithSap = 0,
                                    segmentBase = SegmentBase(initialization = "0-500", indexRange = "501-1000"),
                                    codecId = 0,
                                ),
                        ),
                ),
            supportFormats = emptyList(),
        )

    private fun fakePlayUrlDataWithDurlOnly(): PlayUrlData =
        PlayUrlData(
            from = "server",
            result = "suee",
            message = "",
            quality = 80,
            format = "flv",
            timeLength = 300000,
            acceptFormat = "flv",
            videoCodecId = 7,
            seekParam = "start",
            seekType = "offset",
            durl =
                listOf(
                    Durl(
                        order = 1,
                        length = 300000,
                        size = 1000000,
                        ahead = "",
                        vhead = "",
                        url = "https://video.example.com/preview.flv",
                        backupUrl = listOf("https://backup.example.com/preview.flv"),
                    ),
                ),
            dash = null,
            supportFormats = emptyList(),
        )

    private fun fakePlayUrlV2Data(): PlayUrlV2Data {
        val videoInfo = fakePlayUrlDataWithDash()
        return PlayUrlV2Data(
            expInfo = PlayUrlV2Data.ExpInfo(buyVipDonatedSeason = 0),
            playCheck = PlayUrlV2Data.PlayCheck(playDetail = ""),
            playViewBusinessInfo =
                PlayUrlV2Data.PlayViewBusinessInfo(
                    episodeInfo =
                        PlayUrlV2Data.PlayViewBusinessInfo.EpisodeInfo(
                            aid = AID,
                            bvid = "BV1xx",
                            cid = CID,
                            deliveryBusinessFragmentVideo = false,
                            deliveryFragmentVideo = false,
                            epId = EPID,
                            epStatus = 0,
                            interaction =
                                PlayUrlV2Data.PlayViewBusinessInfo.EpisodeInfo.Interaction(
                                    interaction = false,
                                ),
                            longTitle = "EP1",
                            title = "第一集",
                        ),
                    seasonInfo =
                        PlayUrlV2Data.PlayViewBusinessInfo.SeasonInfo(
                            seasonId = 39707,
                            seasonType = 1,
                        ),
                    userStatus =
                        PlayUrlV2Data.PlayViewBusinessInfo.UserStatus(
                            followInfo =
                                PlayUrlV2Data.PlayViewBusinessInfo.UserStatus.FollowInfo(
                                    follow = 0,
                                    followStatus = 0,
                                ),
                            isLogin = 1,
                            payInfo =
                                PlayUrlV2Data.PlayViewBusinessInfo.UserStatus.PayInfo(
                                    payCheck = 0,
                                    payPackPaid = 0,
                                    sponsor = 0,
                                ),
                            vipInfo =
                                PlayUrlV2Data.PlayViewBusinessInfo.UserStatus.VipInfo(
                                    realVip = false,
                                ),
                            watchProgress =
                                PlayUrlV2Data.PlayViewBusinessInfo.UserStatus.WatchProgress(
                                    currentWatchProgress = 0,
                                    lastEpId = 0,
                                    lastTime = 0,
                                ),
                        ),
                ),
            videoInfo = videoInfo,
            viewInfo =
                PlayUrlV2Data.ViewInfo(
                    aiRepairQnTrialInfo = PlayUrlV2Data.ViewInfo.AiRepairQnTrialInfo(trialAble = false),
                    endPage = PlayUrlV2Data.ViewInfo.EndPage(hide = true),
                    extToast = kotlinx.serialization.json.JsonPrimitive(""),
                    qnTrialInfo = PlayUrlV2Data.ViewInfo.QnTrialInfo(trialAble = false),
                    report =
                        PlayUrlV2Data.ViewInfo.Report(
                            epId = "$EPID",
                            epStatus = "0",
                            seasonId = "39707",
                            seasonStatus = "0",
                            seasonType = "1",
                            vipStatus = "0",
                            vipType = "0",
                        ),
                ),
        )
    }

    private fun fakeVideoMoreInfoWithSubtitles(): VideoMoreInfo =
        fakeVideoMoreInfoNoSubtitle().copy(
            subtitle =
                VideoMoreInfo.Subtitle(
                    allowSubmit = false,
                    lan = "",
                    lanDoc = "",
                    subtitles =
                        listOf(
                            VideoMoreInfo.SubtitleItem(
                                id = 1L,
                                lan = "zh-Hans",
                                lanDoc = "中文（简体）",
                                isLock = false,
                                subtitleUrl = "https://subtitle.example.com/zh-Hans.json",
                                type = 0,
                                idStr = "1",
                                aiType = 0,
                                aiStatus = 0,
                            ),
                            VideoMoreInfo.SubtitleItem(
                                id = 2L,
                                lan = "ai-zh",
                                lanDoc = "AI中文",
                                isLock = false,
                                subtitleUrl = "https://subtitle.example.com/ai-zh.json",
                                type = 1,
                                idStr = "2",
                                aiType = 1,
                                aiStatus = 1,
                            ),
                        ),
                ),
        )

    private fun fakeVideoMoreInfoNoSubtitle(): VideoMoreInfo =
        VideoMoreInfo(
            aid = AID,
            bvid = "BV1xx",
            allowBp = false,
            noShare = false,
            cid = CID,
            maxLimit = 0,
            pageNo = 1,
            hasNext = false,
            ipInfo =
                VideoMoreInfo.IpInfo(
                    ip = "",
                    zoneIp = "",
                    zoneId = 0,
                    country = "",
                    province = "",
                    city = "",
                ),
            loginMid = 0L,
            loginMidHash = "",
            isOwner = false,
            name = "UP主",
            permission = "",
            levelInfo =
                dev.frost819.newbv.biliapi.http.entity.user.LevelInfo(
                    currentLevel = 0,
                    currentMin = 0,
                    currentExp = 0,
                    nextExp = 0,
                ),
            vip =
                dev.frost819.newbv.biliapi.http.entity.user.Vip(
                    type = 0,
                    status = 0,
                    dueDate = 0L,
                    vipPayType = 0,
                    themeType = 0,
                    label =
                        dev.frost819.newbv.biliapi.http.entity.user.Vip.Label(
                            path = "",
                            text = "",
                            labelTheme = "",
                            textColor = "",
                            bgStyle = 0,
                            bgColor = "",
                            borderColor = "",
                        ),
                    avatarSubscript = 0,
                    nicknameColor = "",
                    role = 0,
                    avatarSubscriptUrl = "",
                    tvVipStatus = 0,
                    tvVipPayType = 0,
                ),
            answerStatue = 0,
            blockTime = 0,
            role = "",
            lastPlayTime = 0,
            lastPlayCid = 0L,
            nowTime = 0,
            onlineCount = 0,
            dmMask = null,
            subtitle = null,
            playerIcon = null,
            viewPoints = kotlinx.serialization.json.JsonArray(emptyList()),
            isUgcPayPreview = false,
            previewToast = "",
            pcdnLoader = null,
            options = VideoMoreInfo.Options(is360 = false, withoutVip = false),
            guideAttention = kotlinx.serialization.json.JsonArray(emptyList()),
            jumpCard = kotlinx.serialization.json.JsonArray(emptyList()),
            operationCard = kotlinx.serialization.json.JsonArray(emptyList()),
            onlineSwitch =
                VideoMoreInfo.OnlineSwitch(
                    enableGrayDashPlayback = "",
                    newBroadcast = "",
                    realtimeDm = "",
                    subtitleSubmitSwitch = "",
                ),
            fawkes = VideoMoreInfo.Fawkes(configVersion = 0, ffVersion = 0),
            showSwitch = VideoMoreInfo.ShowSwitch(longProgress = false),
            toastBlock = false,
        )

    // ------------------------------------------------------------------
    // 测试夹具：DRM 番剧
    // ------------------------------------------------------------------

    private fun ok(data: PlayUrlV2Data): BiliResponse<PlayUrlV2Data> = BiliResponse(code = 0, message = "", data = data)

    /** 用 App 接口取一次番剧播放数据。 */
    private suspend fun fetchPgcFromApp(channelRepository: ChannelRepository): PlayData =
        appRepository(channelRepository).getPgcPlayData(
            aid = AID,
            cid = CID,
            epid = EPID,
            preferApiType = ApiType.App,
        )

    private fun appRepository(channelRepository: ChannelRepository) =
        VideoPlayRepository(authRepository, channelRepository)

    /**
     * 对 `/pgc/player/web/v2/playurl` 的一次调用，实参全部匹配任意值。
     *
     * 只能在 MockK 的 block（`coEvery` / `coVerify`）里调用：在别处调用会真的打到被 mock 的接口上。
     */
    private suspend fun MockKMatcherScope.anyPgcPlayUrlCall(): BiliResponse<PlayUrlV2Data> =
        BiliHttpApi.getPgcVideoPlayUrlV2(
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
            any(),
        )

    /** 让 `/pgc/player/web/v2/playurl` 按顺序返回 [responses]（最后一个可以重复给出）。 */
    private suspend fun stubPgcPlayUrlV2(vararg responses: BiliResponse<PlayUrlV2Data>) {
        coEvery { anyPgcPlayUrlCall() } returnsMany responses.toList()
    }

    /**
     * 断言 `/pgc/player/web/v2/playurl` 被调用的次数。
     *
     * 12 个形参都给了匹配器：只写一部分的话，其余形参按默认值（null）去匹配，`exactly = 0` 会空转成立。
     */
    private fun verifyPgcPlayUrlCalls(times: Int) {
        coVerify(exactly = times) { anyPgcPlayUrlCall() }
    }

    /** 给首条视频流加上 Widevine PSSH，模拟服务端下发的加密流。 */
    private fun PlayUrlV2Data.withWidevinePssh(): PlayUrlV2Data =
        copy(
            videoInfo =
                videoInfo.copy(
                    dash =
                        requireNotNull(videoInfo.dash).let { dash ->
                            dash.copy(video = dash.video.map { it.copy(widevinePssh = "AAAAT3Bzc2g") })
                        },
                ),
        )

    /** App 接口的 PlayView 响应：一条 [qn] 档的 AVC 视频流加一条伴音流。 */
    private fun appReply(
        qn: Int,
        drm: Boolean = true,
    ): PlayViewReply =
        playViewReply {
            videoInfo =
                videoInfo {
                    streamList +=
                        stream {
                            info = streamInfo { quality = qn }
                            dashVideo =
                                dashVideo {
                                    baseUrl = "https://app.example.com/video-$qn.m4s"
                                    bandwidth = 1_000_000
                                    codecid = 7
                                    width = 1280
                                    height = 720
                                    frameRate = "25"
                                }
                        }
                    dashAudio +=
                        dashItem {
                            id = 30280
                            baseUrl = "https://app.example.com/audio.m4s"
                            bandwidth = 100_000
                        }
                }
            business = playViewBusinessInfo { isDrm = drm }
        }

    /** 进程内的 PGC PlayView 假服务：记录收到的请求，每次都返回同一个响应。 */
    private class FakePgcPlayUrlServer(
        private val reply: PlayViewReply,
    ) : PlayURLGrpcKt.PlayURLCoroutineImplBase() {
        val requests = CopyOnWriteArrayList<PlayViewReq>()

        override suspend fun playView(request: PlayViewReq): PlayViewReply {
            requests += request
            return reply
        }
    }

    /** 起一个进程内的 PlayView 假服务，并把仓库的 gRPC channel 指向它。 */
    private fun withFakePgcServer(
        reply: PlayViewReply,
        block: suspend (ChannelRepository, FakePgcPlayUrlServer) -> Unit,
    ) = runTest {
        val serverName = "pgc-play-url-${System.nanoTime()}"
        val service = FakePgcPlayUrlServer(reply)
        val server =
            InProcessServerBuilder
                .forName(serverName)
                .directExecutor()
                .addService(service)
                .build()
                .start()
        val channel = InProcessChannelBuilder.forName(serverName).directExecutor().build()
        try {
            val channelRepository = mockk<ChannelRepository>()
            every { channelRepository.requireDefaultChannel() } returns channel
            block(channelRepository, service)
        } finally {
            channel.shutdownNow()
            server.shutdownNow()
        }
    }
}
