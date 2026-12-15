package dev.frost819.newbv.biliapi.repositories

import bilibili.app.playerunite.v1.PlayViewUniteReply
import bilibili.app.playerunite.v1.PlayViewUniteReq
import bilibili.app.playerunite.v1.playViewUniteReply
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
import dev.frost819.newbv.biliapi.entity.PlayData
import dev.frost819.newbv.biliapi.entity.video.HeartbeatVideoType
import dev.frost819.newbv.biliapi.http.BiliHttpApi
import dev.frost819.newbv.biliapi.http.entity.BiliResponse
import dev.frost819.newbv.biliapi.http.entity.RiskControlException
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
import io.grpc.ClientCall
import io.grpc.ManagedChannel
import io.grpc.Metadata
import io.grpc.MethodDescriptor
import io.grpc.Status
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
import java.util.concurrent.atomic.AtomicInteger
import bilibili.playershared.CodeType as SharedCodeType
import bilibili.playershared.dashItem as sharedDashItem
import bilibili.playershared.dashVideo as sharedDashVideo
import bilibili.playershared.responseUrl as sharedResponseUrl
import bilibili.playershared.segmentVideo as sharedSegmentVideo
import bilibili.playershared.stream as sharedStream
import bilibili.playershared.streamInfo as sharedStreamInfo
import bilibili.playershared.vodInfo as sharedVodInfo

/**
 * [VideoPlayRepository] 的单元测试。
 *
 * 通过 MockK 模拟 [BiliHttpApi] 单例，验证 Web 路径下的播放数据获取、
 * PGC 播放数据、字幕、心跳、弹幕蒙版、视频截图等功能。
 *
 * gRPC 路径有两种：多数用例里 [ChannelRepository.defaultChannel] 为 null，走 stub 为 null 的降级逻辑；
 * 取流相关的用例用假的 gRPC 通道（[repositoryWithChannel]）走完整的 App 分支。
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

        /** gRPC 方法的全名，假的通道按它分发。 */
        private const val PGC = "bilibili.pgc.gateway.player.v2.PlayURL/PlayView"
        private const val UNITE = "bilibili.app.playerunite.v1.Player/PlayViewUnite"

        /** 修复流一览：「编码:地址的主机之后那段」，用来同时核对编码和地址。 */
        private fun PlayData.remasters(): List<String> =
            remasterVideos.map { "${it.codecId}:${it.baseUrl.removePrefix("http://cdn.test/")}" }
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
    // getPlayData - Web（智能修复）
    // ------------------------------------------------------------------

    @Test
    fun `getPlayData Web keeps fnval 4048 even when logged in`() =
        runTest {
            every { BiliHttpApi.sessData } returns "test-sessdata"
            coEvery {
                BiliHttpApi.getVideoPlayUrl(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            } returns
                BiliResponse(code = 0, message = "", data = fakePlayUrlDataWithDash())

            repository.getPlayData(aid = AID, cid = CID, preferApiType = ApiType.Web)

            // 普通视频接口不认智能修复标志位：带上它一律 -400，已登录的大会员也一样，所以始终不带
            coVerify(exactly = 1) {
                BiliHttpApi.getVideoPlayUrl(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            }
            coVerify(exactly = 0) {
                BiliHttpApi.getVideoPlayUrl(
                    any(),
                    any(),
                    any(),
                    any(),
                    eq(12240),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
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
    // getPlayData - App（gRPC，用假的通道）
    // ------------------------------------------------------------------

    @Test
    fun `getPlayData App requests fnval 4048 and returns the remaster stream delivered without the flag`() =
        runTest {
            val requests = CopyOnWriteArrayList<PlayViewUniteReq>()
            val repository =
                repositoryWithChannel(
                    UNITE to { request ->
                        requests += request as PlayViewUniteReq
                        uniteReply((request as PlayViewUniteReq).vod.preferCodecType)
                    },
                )

            val result = repository.getPlayData(aid = AID, cid = CID, preferApiType = ApiType.App)

            // 三种编码各请求一次，都不带标志位：App 接口在 4048 下就下发修复流
            assertThat(requests.map { it.vod.aid to it.vod.cid }).containsExactly(AID to CID, AID to CID, AID to CID)
            assertThat(requests.map { it.vod.fnval }).containsExactly(4048, 4048, 4048)
            assertThat(result.remasters()).containsExactly("7:remaster-avc.m4s", "12:remaster-hevc.m4s")
            assertThat(result.regularVideos.map { "${it.codecId}:${it.baseUrl.removePrefix("http://cdn.test/")}" })
                .containsExactly("7:unite/video-7.m4s", "12:unite/video-12.m4s", "13:unite/video-13.m4s")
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
    fun `getPgcPlayData Web passes fnval 4048 and qn 127`() =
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

            repository.getPgcPlayData(aid = AID, cid = CID, epid = EPID, preferApiType = ApiType.Web)

            coVerify {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    av = eq(AID),
                    cid = eq(CID),
                    epid = eq(EPID),
                    fnval = eq(4048),
                    qn = eq(127),
                    fnver = eq(0),
                    fourk = eq(1),
                )
            }
        }

    @Test
    fun `getPgcPlayData Web with requestRemaster sends fnval 12240 when logged in`() =
        runTest {
            every { BiliHttpApi.sessData } returns "test-sessdata"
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

            repository.getPgcPlayData(
                aid = AID,
                cid = CID,
                epid = EPID,
                preferApiType = ApiType.Web,
                requestRemaster = true,
            )

            coVerify(exactly = 1) {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    av = eq(AID),
                    cid = eq(CID),
                    epid = eq(EPID),
                    fnval = eq(12240),
                    qn = eq(127),
                    fnver = eq(0),
                    fourk = eq(1),
                )
            }
        }

    @Test
    fun `getPgcPlayData Web with requestRemaster skips the flag when not logged in`() =
        runTest {
            every { BiliHttpApi.sessData } returns ""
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

            repository.getPgcPlayData(
                aid = AID,
                cid = CID,
                epid = EPID,
                preferApiType = ApiType.Web,
                requestRemaster = true,
            )

            coVerify(exactly = 1) {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    eq(4048),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            }
            coVerify(exactly = 0) {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    eq(12240),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            }
        }

    @Test
    fun `getPgcPlayData Web falls back to fnval 4048 after the server rejects the flag`() =
        runTest {
            every { BiliHttpApi.sessData } returns "test-sessdata"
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
            } returnsMany
                listOf(
                    BiliResponse(code = -400, message = "请求错误", data = null),
                    BiliResponse(code = 0, message = "", data = fakePlayUrlV2Data()),
                )

            val result =
                repository.getPgcPlayData(
                    aid = AID,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.Web,
                    requestRemaster = true,
                )

            assertThat(result.dashVideos).isNotEmpty()
            coVerify(exactly = 1) {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    eq(12240),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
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
                    eq(4048),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            }
        }

    @Test
    fun `getPgcPlayData Web remembers the rejected flag and stops sending it`() =
        runTest {
            every { BiliHttpApi.sessData } returns "test-sessdata"
            val ok = BiliResponse(code = 0, message = "", data = fakePlayUrlV2Data())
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
            } returnsMany
                listOf(BiliResponse(code = -400, message = "请求错误", data = null), ok, ok)

            // 第二个视频仍然请求智能修复：服务端已经拒绝过，不该再发一次注定失败的请求
            repository.getPgcPlayData(
                aid = AID,
                cid = CID,
                epid = EPID,
                preferApiType = ApiType.Web,
                requestRemaster = true,
            )
            repository.getPgcPlayData(
                aid = AID + 1,
                cid = CID,
                epid = EPID,
                preferApiType = ApiType.Web,
                requestRemaster = true,
            )

            coVerify(exactly = 1) {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    eq(12240),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            }
            coVerify(exactly = 2) {
                BiliHttpApi.getPgcVideoPlayUrlV2(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    eq(4048),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            }
        }

    @Test
    fun `getPgcPlayData Web does not retry when the flagged request hits risk control`() =
        runTest {
            every { BiliHttpApi.sessData } returns "test-sessdata"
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
                BiliResponse(code = -352, message = "risk control", data = null)

            assertThrows<RiskControlException> {
                repository.getPgcPlayData(
                    aid = AID,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.Web,
                    requestRemaster = true,
                )
            }

            // 风控换成普通请求也好不了，重发只会放大风控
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
                    any(),
                    any(),
                )
            }
        }

    // ------------------------------------------------------------------
    // getPgcPlayData - App（gRPC，用假的通道）
    // ------------------------------------------------------------------

    @Test
    fun `getPgcPlayData App throws when all codec types fail with null channel`() =
        runTest {
            assertThrows<IllegalStateException> {
                repository.getPgcPlayData(aid = AID, cid = CID, epid = EPID, preferApiType = ApiType.App)
            }
        }

    @Test
    fun `getPgcPlayData App supplements the remaster stream from PlayViewUnite`() =
        runTest {
            val pgcRequests = CopyOnWriteArrayList<PlayViewReq>()
            val uniteRequests = CopyOnWriteArrayList<PlayViewUniteReq>()
            val repository =
                repositoryWithChannel(
                    PGC to { request ->
                        pgcRequests += request as PlayViewReq
                        // 番剧接口的实测行为：最高画质报 100，流列表里却没有这一条
                        pgcReply(topQuality = 100)
                    },
                    UNITE to { request ->
                        uniteRequests += request as PlayViewUniteReq
                        uniteReply((request as PlayViewUniteReq).vod.preferCodecType)
                    },
                )

            val result =
                repository.getPgcPlayData(
                    aid = AID,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.App,
                    requestRemaster = true,
                )

            assertThat(pgcRequests).hasSize(3)
            assertThat(pgcRequests.map { it.fnval }).containsExactly(4048, 4048, 4048)
            // 按 aid + cid 向普通视频接口要三种编码；AV1 的回复里是 HEVC 那条，同一个编码只留一条
            assertThat(uniteRequests.map { it.vod.aid to it.vod.cid }).containsExactly(
                AID to CID,
                AID to CID,
                AID to CID,
            )
            assertThat(uniteRequests.map { it.vod.fnval }).containsExactly(4048, 4048, 4048)
            assertThat(result.remasters()).containsExactly("7:remaster-avc.m4s", "12:remaster-hevc.m4s")
            // 只并入修复流：普通流、音频仍是番剧接口的
            assertThat(result.regularVideos).hasSize(3)
            assertThat(
                result.regularVideos.map { it.baseUrl }.none { it.startsWith("http://cdn.test/unite/") },
            ).isTrue()
            assertThat(result.dashAudios.map { it.baseUrl }).containsExactly("http://cdn.test/pgc/audio.m4s")
            assertThat(result.needPay).isFalse()
            assertThat(result.codec[100]).hasSize(2)
            assertThat(result.codec[64]).hasSize(1)
        }

    @Test
    fun `getPgcPlayData App does not call PlayViewUnite when the pgc reply does not report quality 100`() =
        runTest {
            val uniteCalls = AtomicInteger()
            val repository =
                repositoryWithChannel(
                    PGC to { pgcReply(topQuality = 64) },
                    UNITE to {
                        uniteCalls.incrementAndGet()
                        uniteReply(SharedCodeType.CODE264)
                    },
                )

            val result =
                repository.getPgcPlayData(
                    aid = AID,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.App,
                    requestRemaster = true,
                )

            assertThat(uniteCalls.get()).isEqualTo(0)
            assertThat(result.remasters()).isEmpty()
            assertThat(result.regularVideos).hasSize(3)
        }

    @Test
    fun `getPgcPlayData App does not call PlayViewUnite when the caller does not request remaster`() =
        runTest {
            val uniteCalls = AtomicInteger()
            val repository =
                repositoryWithChannel(
                    PGC to { pgcReply(topQuality = 100) },
                    UNITE to {
                        uniteCalls.incrementAndGet()
                        uniteReply(SharedCodeType.CODE264)
                    },
                )

            val result =
                repository.getPgcPlayData(aid = AID, cid = CID, epid = EPID, preferApiType = ApiType.App)

            assertThat(uniteCalls.get()).isEqualTo(0)
            assertThat(result.remasters()).isEmpty()
        }

    @Test
    fun `getPgcPlayData App does not call PlayViewUnite without aid or cid`() =
        runTest {
            val uniteCalls = AtomicInteger()
            val repository =
                repositoryWithChannel(
                    PGC to { pgcReply(topQuality = 100) },
                    UNITE to {
                        uniteCalls.incrementAndGet()
                        uniteReply(SharedCodeType.CODE264)
                    },
                )

            val withoutAid =
                repository.getPgcPlayData(
                    aid = null,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.App,
                    requestRemaster = true,
                )
            val withoutCid =
                repository.getPgcPlayData(
                    aid = AID,
                    cid = null,
                    epid = EPID,
                    preferApiType = ApiType.App,
                    requestRemaster = true,
                )

            assertThat(uniteCalls.get()).isEqualTo(0)
            assertThat(withoutAid.remasters()).isEmpty()
            assertThat(withoutCid.remasters()).isEmpty()
        }

    @Test
    fun `getPgcPlayData App does not call PlayViewUnite when the pgc reply already delivers the remaster stream`() =
        runTest {
            val uniteCalls = AtomicInteger()
            val repository =
                repositoryWithChannel(
                    PGC to { pgcReply(topQuality = 100, withRemaster = true) },
                    UNITE to {
                        uniteCalls.incrementAndGet()
                        uniteReply(SharedCodeType.CODE264)
                    },
                )

            val result =
                repository.getPgcPlayData(
                    aid = AID,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.App,
                    requestRemaster = true,
                )

            assertThat(uniteCalls.get()).isEqualTo(0)
            assertThat(result.remasters()).containsExactly("7:pgc/remaster.m4s")
        }

    @Test
    fun `getPgcPlayData App keeps the pgc result when PlayViewUnite fails`() =
        runTest {
            val repository =
                repositoryWithChannel(
                    PGC to { pgcReply(topQuality = 100) },
                    UNITE to { throw IllegalStateException("unite unavailable") },
                )

            val result =
                repository.getPgcPlayData(
                    aid = AID,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.App,
                    requestRemaster = true,
                )

            assertThat(result.remasters()).isEmpty()
            assertThat(result.regularVideos).hasSize(3)
            assertThat(result.dashAudios).hasSize(1)
        }

    @Test
    fun `getPgcPlayData App keeps the other codecs when only some PlayViewUnite requests fail`() =
        runTest {
            val repository =
                repositoryWithChannel(
                    PGC to { pgcReply(topQuality = 100) },
                    UNITE to { request ->
                        val codec = (request as PlayViewUniteReq).vod.preferCodecType
                        // 实测 HEVC 的修复流是有的；这里让 AVC 那一次失败，验证失败只少一种编码
                        if (codec == SharedCodeType.CODE264) throw IllegalStateException("boom")
                        uniteReply(codec)
                    },
                )

            val result =
                repository.getPgcPlayData(
                    aid = AID,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.App,
                    requestRemaster = true,
                )

            assertThat(result.remasters()).containsExactly("12:remaster-hevc.m4s")
        }

    @Test
    fun `getPgcPlayData App ignores a remaster stream that has no address`() =
        runTest {
            val repository =
                repositoryWithChannel(
                    PGC to { pgcReply(topQuality = 100) },
                    UNITE to { uniteReply(SharedCodeType.CODE264, remasterUrl = "") },
                )

            val result =
                repository.getPgcPlayData(
                    aid = AID,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.App,
                    requestRemaster = true,
                )

            assertThat(result.remasters()).isEmpty()
            assertThat(result.codec).doesNotContainKey(100)
        }

    @Test
    fun `getPgcPlayData App does not take the preview stream as remaster`() =
        runTest {
            val repository =
                repositoryWithChannel(
                    PGC to { pgcReply(topQuality = 100) },
                    UNITE to { unitePreviewReply() },
                )

            val result =
                repository.getPgcPlayData(
                    aid = AID,
                    cid = CID,
                    epid = EPID,
                    preferApiType = ApiType.App,
                    requestRemaster = true,
                )

            assertThat(result.remasters()).isEmpty()
            assertThat(result.regularVideos).hasSize(3)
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

    /**
     * 用假的 gRPC 通道建 [VideoPlayRepository]。
     *
     * gRPC 在自己的发送线程上送出请求，应答也在那个线程上送回，所以处理函数会被多个线程同时调用：
     * 在里面记东西要用线程安全的容器。
     *
     * @param handlers 方法全名到处理函数的映射；处理函数收到请求对象，返回应答，抛异常即调用失败。
     */
    private fun repositoryWithChannel(vararg handlers: Pair<String, (Any) -> Any>): VideoPlayRepository {
        val routes = handlers.toMap()
        val channel = mockk<ManagedChannel>()
        every { channel.newCall<Any, Any>(any(), any()) } answers {
            FakeClientCall(routes.getValue(firstArg<MethodDescriptor<Any, Any>>().fullMethodName))
        }
        val channelRepository = mockk<ChannelRepository>()
        every { channelRepository.requireDefaultChannel() } returns channel
        return VideoPlayRepository(authRepository, channelRepository)
    }

    /** 番剧接口（gRPC `PlayView`）的应答。[topQuality] 是它报的最高画质，流列表里只有 64 / 32 / 16。 */
    private fun pgcReply(
        topQuality: Int,
        withRemaster: Boolean = false,
    ): PlayViewReply =
        playViewReply {
            videoInfo =
                videoInfo {
                    quality = topQuality
                    (if (withRemaster) listOf(100, 64, 32, 16) else listOf(64, 32, 16)).forEach { q ->
                        streamList +=
                            stream {
                                info = streamInfo { quality = q }
                                dashVideo =
                                    dashVideo {
                                        baseUrl =
                                            "http://cdn.test/pgc/" + (if (q == 100) "remaster" else "video-$q") + ".m4s"
                                        bandwidth = 1_000_000
                                        codecid = 7
                                        width = 1280
                                        height = 720
                                        frameRate = "30"
                                    }
                            }
                    }
                    dashAudio +=
                        dashItem {
                            id = 30280
                            baseUrl = "http://cdn.test/pgc/audio.m4s"
                            bandwidth = 500_000
                        }
                }
            business = playViewBusinessInfo { isPreview = false }
        }

    /**
     * 普通视频接口（gRPC `PlayViewUnite`）对番剧分集的应答，按实测的行为构造：
     * 修复流在 AVC 的请求里是 AVC、在 HEVC 和 AV1 的请求里是 HEVC；普通流是请求的那一种编码。
     */
    private fun uniteReply(
        codec: SharedCodeType,
        remasterUrl: String =
            "http://cdn.test/remaster-" +
                (if (codec == SharedCodeType.CODE264) "avc" else "hevc") + ".m4s",
    ): PlayViewUniteReply {
        val regularCodec =
            when (codec) {
                SharedCodeType.CODE264 -> 7
                SharedCodeType.CODE265 -> 12
                SharedCodeType.CODEAV1 -> 13
                else -> 0
            }
        return playViewUniteReply {
            vodInfo =
                sharedVodInfo {
                    streamList +=
                        sharedStream {
                            streamInfo = sharedStreamInfo { quality = 100 }
                            dashVideo =
                                sharedDashVideo {
                                    baseUrl = remasterUrl
                                    bandwidth = 900_000
                                    codecid = if (codec == SharedCodeType.CODE264) 7 else 12
                                    width = 720
                                    height = 576
                                }
                        }
                    streamList +=
                        sharedStream {
                            streamInfo = sharedStreamInfo { quality = 64 }
                            dashVideo =
                                sharedDashVideo {
                                    baseUrl = "http://cdn.test/unite/video-$regularCodec.m4s"
                                    bandwidth = 800_000
                                    codecid = regularCodec
                                    width = 1280
                                    height = 720
                                }
                        }
                    dashAudio +=
                        sharedDashItem {
                            id = 30280
                            baseUrl = "http://cdn.test/unite/audio.m4s"
                            bandwidth = 500_000
                        }
                }
        }
    }

    /** 普通视频接口只给试看流（`segmentVideo`）时的应答：不是 DASH，不能当修复流用。 */
    private fun unitePreviewReply(): PlayViewUniteReply =
        playViewUniteReply {
            vodInfo =
                sharedVodInfo {
                    streamList +=
                        sharedStream {
                            streamInfo = sharedStreamInfo { quality = 100 }
                            segmentVideo =
                                sharedSegmentVideo {
                                    segment +=
                                        sharedResponseUrl {
                                            url = "http://cdn.test/unite/preview.mp4"
                                            backupUrl += "http://cdn.test/unite/preview-backup.mp4"
                                        }
                                }
                        }
                }
        }

    /**
     * 假的 gRPC 客户端调用：请求交给 [handle]，应答直接送回。
     *
     * grpc-kotlin 的一元调用顺序是 start → request（先要一个应答的名额）→ sendMessage → halfClose，
     * 请求到 sendMessage 才拿得到，所以应答在 halfClose 时才送回，request 不做事。
     */
    @Suppress("UNCHECKED_CAST")
    private class FakeClientCall<ReqT, RespT>(
        private val handle: (ReqT) -> RespT,
    ) : ClientCall<ReqT, RespT>() {
        private var listener: ClientCall.Listener<RespT>? = null
        private var request: ReqT? = null

        override fun start(
            responseListener: ClientCall.Listener<RespT>,
            headers: Metadata,
        ) {
            listener = responseListener
        }

        override fun sendMessage(message: ReqT) {
            request = message
        }

        override fun request(numMessages: Int) = Unit

        override fun halfClose() {
            val target = listener ?: return
            listener = null
            val response = runCatching { handle(request as ReqT) }
            response.onSuccess { target.onMessage(it) }
            target.onClose(
                response.fold({ Status.OK }, { Status.UNKNOWN.withDescription(it.toString()) }),
                Metadata(),
            )
        }

        override fun cancel(
            message: String?,
            cause: Throwable?,
        ) = Unit
    }
}
