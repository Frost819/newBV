package dev.frost819.newbv.biliapi.repositories

import bilibili.app.playerunite.v1.PlayViewUniteReply
import bilibili.app.playerunite.v1.PlayViewUniteReq
import bilibili.app.playerunite.v1.PlayerGrpcKt
import bilibili.app.playerunite.v1.playViewUniteReq
import bilibili.community.service.dm.v1.DMGrpcKt
import bilibili.community.service.dm.v1.dmSegMobileReq
import bilibili.community.service.dm.v1.dmViewReq
import bilibili.pgc.gateway.player.v2.PlayViewReply
import bilibili.pgc.gateway.player.v2.playViewReq
import bilibili.playershared.dashVideoOrNull
import bilibili.playershared.videoVod
import dev.frost819.newbv.biliapi.entity.ApiType
import dev.frost819.newbv.biliapi.entity.CodeType
import dev.frost819.newbv.biliapi.entity.PlayData
import dev.frost819.newbv.biliapi.entity.PlayUrlFlags
import dev.frost819.newbv.biliapi.entity.danmaku.DanmakuMask
import dev.frost819.newbv.biliapi.entity.danmaku.DanmakuMaskType
import dev.frost819.newbv.biliapi.entity.danmaku.DanmakuMeta
import dev.frost819.newbv.biliapi.entity.danmaku.toDanmakuMeta
import dev.frost819.newbv.biliapi.entity.video.HeartbeatVideoType
import dev.frost819.newbv.biliapi.entity.video.Subtitle
import dev.frost819.newbv.biliapi.entity.video.VideoShot
import dev.frost819.newbv.biliapi.grpc.utils.handleGrpcException
import dev.frost819.newbv.biliapi.http.BiliHttpApi
import dev.frost819.newbv.biliapi.http.entity.BiliResponse
import dev.frost819.newbv.biliapi.http.entity.danmaku.DanmakuData
import dev.frost819.newbv.biliapi.http.entity.danmaku.toDanmakuDataList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import bilibili.pgc.gateway.player.v2.PlayURLGrpcKt as PgcPlayURLGrpcKt

/** playurl 接口「请求错误」的业务码：番剧接口带智能修复标志位的请求被服务端拒绝时返回它。 */
private const val CODE_BAD_REQUEST = -400

class VideoPlayRepository(
    private val authRepository: AuthRepository,
    private val channelRepository: ChannelRepository,
) {
    private val playerStub
        get() =
            runCatching {
                PlayerGrpcKt.PlayerCoroutineStub(channelRepository.requireDefaultChannel())
            }.getOrNull()
    private val pgcPlayUrlStub
        get() =
            runCatching {
                PgcPlayURLGrpcKt.PlayURLCoroutineStub(channelRepository.requireDefaultChannel())
            }.getOrNull()
    private val danmakuStub
        get() =
            runCatching {
                DMGrpcKt.DMCoroutineStub(channelRepository.requireDefaultChannel())
            }.getOrNull()

    /**
     * 服务端是否拒绝过智能修复标志位。
     *
     * 拒绝过一次后在进程内保持为 true，之后不再携带该标志位，见 [fetchWithRemasterFallback]。
     * 请求线程读写，故加 [Volatile]。
     */
    @Volatile
    private var remasterFlagRejected = false

    /**
     * 获取视频播放数据。
     *
     * 这个接口不需要「智能修复」标志位，请求里 `fnval` 始终是 4048：
     *
     * - App 接口（gRPC `PlayViewUnite`）在 `fnval=4048` 下就会下发 qn=100 的修复流，带上标志位
     *   （`12240`）返回的流逐项相同（2026-12-13 实测）。
     * - Web 接口（`/x/player/playurl`）带上标志位一律返回 `-400`，未登录和已登录的大会员账号
     *   都一样；番剧分集的修复流只从番剧接口下发，见 [getPgcPlayData]。
     *
     * 响应里带了修复流时由 [PlayData.remasterVideos] 分流。
     *
     * @param aid 视频 AV 号
     * @param cid 视频 CID
     * @param preferApiType 优先使用的接口类型
     */
    suspend fun getPlayData(
        aid: Long,
        cid: Long,
        preferApiType: ApiType,
    ): PlayData =
        when (preferApiType) {
            ApiType.Web -> {
                val playUrlData =
                    BiliHttpApi
                        .getVideoPlayUrl(
                            av = aid,
                            cid = cid,
                            fnval = PlayUrlFlags.FNVAL_ALL_DASH,
                            qn = 127,
                            fnver = 0,
                            fourk = 1,
                        ).getResponseData()
                PlayData.fromPlayUrlData(playUrlData)
            }

            ApiType.App -> {
                withContext(Dispatchers.IO) {
                    val codecTypes =
                        listOf(
                            CodeType.Code264,
                            CodeType.Code265,
                            CodeType.CodeAv1,
                        )
                    val replies =
                        codecTypes
                            .map { codecType ->
                                async {
                                    val playUniteReply =
                                        runCatching {
                                            playerStub?.playViewUnite(playViewUniteRequest(aid, cid, codecType))
                                                ?: throw IllegalStateException("Player stub is not initialized")
                                        }.onFailure {
                                            // dont throw
                                            runCatching { handleGrpcException(it) }
                                                .onFailure {
                                                    println(
                                                        "get play data failed: " +
                                                            "[aid=$aid, cid=$cid, codec=$codecType, api=$preferApiType]",
                                                    )
                                                    it.printStackTrace()
                                                }
                                        }.getOrNull()
                                    playUniteReply
                                }
                            }.awaitAll()
                    val result =
                        replies
                            .map {
                                it?.let { PlayData.fromPlayViewUniteReply(it) }
                            }.reduce { acc, playData ->
                                acc?.let { playData?.let { acc + playData } ?: acc } ?: playData
                            } ?: throw IllegalStateException("All codec types are failed to get play data")
                    result
                }
            }
        }

    /**
     * App 普通视频接口（`PlayViewUnite`）的取流请求。
     *
     * `fnval` 固定为 [PlayUrlFlags.FNVAL_ALL_DASH]，不带智能修复标志位，原因见 [getPlayData]。
     *
     * @param codecType 请求的编码；服务端返回它在这一编码下能给的最接近的一种
     */
    private fun playViewUniteRequest(
        aid: Long,
        cid: Long,
        codecType: CodeType,
    ): PlayViewUniteReq =
        playViewUniteReq {
            vod =
                videoVod {
                    this.aid = aid
                    this.cid = cid
                    fnval = PlayUrlFlags.FNVAL_ALL_DASH
                    qn = 127
                    fnver = 0
                    fourk = true
                    forceHost = 2
                    preferCodecType = codecType.toPlayerSharedCodeType()
                }
        }

    /**
     * 带「智能修复」标志位请求番剧的播放地址，服务端不接受时退回普通请求。
     *
     * 只有番剧接口（Web）用它。实测这个接口带上标志位时，未登录的请求也返回 `code=0`，只是不给
     * 可播放的修复流；但没有修复流权限的登录账号是否会被以 [CODE_BAD_REQUEST] 拒绝，没有条件验证。
     * 所以标志位仍然只在已登录时带，并且被拒一次就记住（[remasterFlagRejected]），本进程内不再携带，
     * 避免每个视频都多发一次注定失败的请求。
     *
     * 风控（-352）、未登录（-101）、网络异常、取消都不重试，按原样抛出：这类失败换成
     * 普通请求也好不了，重发只会放大风控。
     *
     * @param requestRemaster 调用方是否希望拿到智能修复流。
     * @param request 以给定 `fnval` 发出请求，返回原始响应体（不提取数据）。
     * @return 响应数据。
     */
    private suspend fun <T> fetchWithRemasterFallback(
        requestRemaster: Boolean,
        request: suspend (fnval: Int) -> BiliResponse<T>,
    ): T {
        val flagged = requestRemaster && !remasterFlagRejected && BiliHttpApi.sessData.isNotEmpty()
        if (!flagged) return request(PlayUrlFlags.FNVAL_ALL_DASH).getResponseData()

        val response = request(PlayUrlFlags.FNVAL_ALL_DASH_WITH_REMASTER)
        if (response.code != CODE_BAD_REQUEST) return response.getResponseData()

        remasterFlagRejected = true
        println(
            "playurl rejected the remaster flag (code=$CODE_BAD_REQUEST); " +
                "falling back and disabling the flag for this process",
        )
        return request(PlayUrlFlags.FNVAL_ALL_DASH).getResponseData()
    }

    /**
     * 获取番剧播放数据。
     *
     * 智能修复流（qn=100）在两个接口上的取法不同（2026-12-13 实测，已登录的大会员账号）：
     *
     * - **Web**：`/pgc/player/web/v2/playurl` 带上标志位（`fnval=12240`）才下发修复流，
     *   见 [fetchWithRemasterFallback]。
     * - **App**：gRPC `PlayView` 不下发修复流。带不带标志位、`qn` 取 127 还是 100，返回的流逐项相同，
     *   只是在 `video_info.quality` 里把 100 报成最高画质。同一集改用普通视频接口
     *   （`PlayViewUnite`）按 aid + cid 请求就能拿到，所以在它报了 100 却没有下发时，
     *   由 [fetchRemasterFromUnite] 补上。
     *
     * @param aid 视频 AV 号，可为空
     * @param cid 视频 CID，可为空
     * @param epid 分集 ID
     * @param preferCodec 偏好的编码
     * @param preferApiType 优先使用的接口类型
     * @param requestRemaster 是否请求智能修复流。App 接口下要同时有 [aid] 和 [cid] 才能补修复流
     */
    suspend fun getPgcPlayData(
        aid: Long?,
        cid: Long?,
        epid: Int,
        preferCodec: CodeType = CodeType.NoCode,
        preferApiType: ApiType,
        requestRemaster: Boolean = false,
    ): PlayData {
        println(
            "get pgc play data: " +
                "[aid=$aid, cid=$cid, epid=$epid, preferCodec=$preferCodec, preferApiType=$preferApiType]",
        )
        return when (preferApiType) {
            ApiType.Web -> {
                val playUrlData =
                    fetchWithRemasterFallback(requestRemaster) { fnval ->
                        BiliHttpApi.getPgcVideoPlayUrlV2(
                            av = aid,
                            cid = cid,
                            epid = epid,
                            fnval = fnval,
                            qn = 127,
                            fnver = 0,
                            fourk = 1,
                        )
                    }

                PlayData.fromPlayUrlV2Data(playUrlData)
            }

            ApiType.App -> {
                withContext(Dispatchers.IO) {
                    val codecTypes =
                        listOf(
                            CodeType.Code264,
                            CodeType.Code265,
                            CodeType.CodeAv1,
                        )
                    val replies =
                        codecTypes
                            .map { codecType ->
                                val req =
                                    playViewReq {
                                        this.epid = epid.toLong()
                                        cid?.let { this.cid = it }
                                        qn = 127
                                        fnver = 0
                                        fnval = 4048
                                        fourk = true
                                        forceHost = 0
                                        download = 0
                                        preferCodecType = codecType.toPgcPlayUrlCodeType()
                                    }
                                async {
                                    val playReply =
                                        runCatching {
                                            pgcPlayUrlStub?.playView(req)
                                                ?: throw IllegalStateException("Pgc play url stub is not initialized")
                                        }.onFailure {
                                            // dont throw
                                            runCatching { handleGrpcException(it) }
                                                .onFailure {
                                                    println(
                                                        "get pgc play data failed: " +
                                                            "[aid=$aid, cid=$cid, epid=$epid, codec=$codecType]",
                                                    )
                                                    it.printStackTrace()
                                                }
                                        }.getOrNull()
                                    playReply
                                }
                            }.awaitAll()
                    val result =
                        replies
                            .map {
                                it?.let { PlayData.fromPgcPlayViewReply(it) }
                            }.reduce { acc, playData ->
                                acc?.let { playData?.let { acc + playData } ?: acc } ?: playData
                            } ?: throw IllegalStateException("All codec types are failed to get play data")

                    if (requestRemaster && aid != null && cid != null && lacksRemaster(result, replies)) {
                        fetchRemasterFromUnite(aid, cid, codecTypes)?.let { supplement ->
                            // 只并入视频流，音频、试看状态等仍以番剧接口的为准
                            return@withContext result.copy(
                                dashVideos = result.dashVideos + supplement.dashVideos,
                                codec = result.codec + supplement.codec,
                            )
                        }
                    }
                    result
                }
            }
        }
    }

    /**
     * 番剧接口报了「智能修复」是最高画质（[PlayUrlFlags.REMASTER_QUALITY]），却没有下发这一条流。
     *
     * @param replies 番剧接口三种编码的回复，任何一回复了就算。
     */
    private fun lacksRemaster(
        result: PlayData,
        replies: List<PlayViewReply?>,
    ): Boolean =
        result.remasterVideos.isEmpty() &&
            replies.any { it?.videoInfo?.quality == PlayUrlFlags.REMASTER_QUALITY }

    /**
     * 从普通视频接口取番剧分集的智能修复流。
     *
     * 番剧接口（gRPC `PlayView`）不下发修复流，见 [getPgcPlayData]。三种编码各请求一次，与 [getPlayData]
     * 的 App 分支一致：修复流在 AVC 的请求里是 AVC、在 HEVC 的请求里是 HEVC，AV1 的请求拿到的也是
     * HEVC 那条，所以同一个编码只留一条。任何一次失败只是少一种编码，不影响播放。
     *
     * @return 只含修复流的播放数据；aid 或 cid 缺失、没有拿到可播放的修复流时为 null。
     */
    private suspend fun fetchRemasterFromUnite(
        aid: Long,
        cid: Long,
        codecTypes: List<CodeType>,
    ): PlayData? =
        withContext(Dispatchers.IO) {
            codecTypes
                .map { codecType ->
                    async {
                        val reply =
                            runCatching {
                                playerStub?.playViewUnite(playViewUniteRequest(aid, cid, codecType))
                                    ?: throw IllegalStateException("Player stub is not initialized")
                            }.onFailure {
                                // dont throw
                                println(
                                    "get pgc remaster failed: [aid=$aid, cid=$cid, codec=$codecType]: $it",
                                )
                            }.getOrNull()
                        reply
                    }
                }.awaitAll()
                .mapNotNull { reply -> reply?.let { remasterOnly(it) } }
                .reduceOrNull { acc, playData -> acc + playData }
        }

    /**
     * 取出 [PlayViewUniteReply] 里可播放的修复流。
     *
     * 只认 DASH 的流：回复里只有试看流（`segmentVideo`）时不是 DASH，不能当修复流用。
     *
     * @return 只含修复流的播放数据；没有可播放的修复流时为 null。
     */
    private fun remasterOnly(reply: PlayViewUniteReply): PlayData? {
        if (reply.vodInfo.streamListList.none { it.dashVideoOrNull != null }) return null
        val playData = PlayData.fromPlayViewUniteReply(reply)
        val remaster = playData.remasterVideos.filter { it.baseUrl.isNotBlank() }
        if (remaster.isEmpty()) return null
        return PlayData(
            dashVideos = remaster,
            dashAudios = emptyList(),
            codec = playData.codec.filterKeys { it == PlayUrlFlags.REMASTER_QUALITY },
        )
    }

    suspend fun getSubtitle(
        aid: Long,
        cid: Long,
        preferApiType: ApiType,
    ): List<Subtitle> =
        when (preferApiType) {
            ApiType.Web -> {
                val response =
                    BiliHttpApi
                        .getVideoMoreInfo(
                            avid = aid,
                            cid = cid,
                        ).getResponseData()
                response.subtitle
                    ?.subtitles
                    ?.map { Subtitle.fromSubtitleItem(it) }
                    ?: emptyList()
            }

            ApiType.App -> {
                val dmViewReply =
                    runCatching {
                        danmakuStub?.dmView(
                            dmViewReq {
                                pid = aid
                                oid = cid
                                type = 1
                            },
                        )
                    }.onFailure { handleGrpcException(it) }.getOrThrow()
                dmViewReply
                    ?.subtitle
                    ?.subtitlesList
                    ?.map { Subtitle.fromSubtitleItem(it) }
                    ?: emptyList()
            }
        }

    suspend fun sendHeartbeat(
        aid: Long,
        cid: Long,
        time: Int,
        type: HeartbeatVideoType = HeartbeatVideoType.Video,
        subType: Int? = null,
        epid: Int? = null,
        seasonId: Int? = null,
        preferApiType: ApiType,
    ) {
        val result =
            when (preferApiType) {
                ApiType.Web ->
                    BiliHttpApi.sendHeartbeat(
                        avid = aid,
                        cid = cid,
                        playedTime = time,
                        type = type.value,
                        subType = subType,
                        epid = epid,
                        sid = seasonId,
                        csrf = authRepository.biliJct,
                    )

                ApiType.App ->
                    BiliHttpApi.sendHeartbeatApp(
                        avid = aid,
                        cid = cid,
                        playedTime = time,
                        type = type.value,
                        subType = subType,
                        epid = epid,
                        sid = seasonId,
                        mid = authRepository.mid,
                        accessKey = authRepository.accessToken,
                    )
            }
        println("send heartbeat result: $result")
    }

    /**
     * 获取弹幕元数据（分段配置）。
     *
     * 固定走 Web dm/view 通道：App gRPC 的 DmViewReply 不含 dmSge 字段，
     * 且该接口未登录可用，单一数据源最简（参考 blbl 项目做法）。
     *
     * @param aid 视频 AV 号
     * @param cid 视频 CID
     * @return 弹幕元数据（分段大小、分段总数、弹幕是否关闭）
     * @throws Exception 网络失败或响应解析失败时抛出，由调用方决定兜底策略
     */
    suspend fun getDanmakuMeta(
        aid: Long,
        cid: Long,
    ): DanmakuMeta = BiliHttpApi.getDanmakuView(cid = cid, avid = aid).toDanmakuMeta()

    /**
     * 获取指定 6 分钟分段的弹幕。
     *
     * @param aid 视频 AV 号
     * @param cid 视频 CID
     * @param segmentIndex 从 1 开始的分段索引
     * @param preferApiType 优先使用的接口类型
     * @return 该分段的弹幕列表
     */
    suspend fun getDanmakuSegment(
        aid: Long,
        cid: Long,
        segmentIndex: Int,
        preferApiType: ApiType,
    ): List<DanmakuData> =
        when (preferApiType) {
            ApiType.Web ->
                BiliHttpApi.getDanmakuSeg(
                    cid = cid,
                    avid = aid,
                    segmentIndex = segmentIndex,
                )

            ApiType.App ->
                withContext(Dispatchers.IO) {
                    val reply =
                        runCatching {
                            danmakuStub?.dmSegMobile(
                                dmSegMobileReq {
                                    pid = aid
                                    oid = cid
                                    type = 1
                                    this.segmentIndex = segmentIndex.toLong()
                                },
                            ) ?: throw IllegalStateException("Danmaku stub is not initialized")
                        }.onFailure { handleGrpcException(it) }.getOrThrow()
                    reply.toDanmakuDataList()
                }
        }

    suspend fun getDanmakuMask(
        aid: Long,
        cid: Long,
        preferApiType: ApiType,
    ): DanmakuMask? {
        val danmakuMaskUrl =
            when (preferApiType) {
                ApiType.Web -> {
                    val response =
                        BiliHttpApi
                            .getVideoMoreInfo(
                                avid = aid,
                                cid = cid,
                            ).getResponseData()
                    response.dmMask?.maskUrl
                }

                ApiType.App -> {
                    val dmViewReply =
                        runCatching {
                            danmakuStub?.dmView(
                                dmViewReq {
                                    pid = aid
                                    oid = cid
                                    type = 1
                                },
                            )
                        }.onFailure { handleGrpcException(it) }.getOrThrow()
                    dmViewReply?.mask?.maskUrl
                }
            } ?: return null

        val maskUrl =
            when (preferApiType) {
                ApiType.Web -> danmakuMaskUrl.replace("mobmask", "webmask")
                ApiType.App -> danmakuMaskUrl.replace("webmask", "mobmask")
            }
        val danmakuMaskType =
            when (preferApiType) {
                ApiType.Web -> DanmakuMaskType.WebMask
                ApiType.App -> DanmakuMaskType.MobMask
            }
        // 蒙版流是阻塞式 InputStream，且解析要按段做 gzip 解压（纯 CPU + 阻塞读），
        // 统一切到 IO 线程，保证调用方可在主线程安全调用而不卡 UI
        return withContext(Dispatchers.IO) {
            // 直接拿流，不缓冲到 ByteArray
            val maskStream = BiliHttpApi.downloadAsStream(maskUrl)
            DanmakuMask.fromStream(maskStream, danmakuMaskType)
        }
    }

    suspend fun getVideoShot(
        aid: Long,
        cid: Long,
        preferApiType: ApiType,
    ): VideoShot? {
        val videoShortResponse =
            when (preferApiType) {
                ApiType.Web -> BiliHttpApi.getWebVideoShot(aid = aid, cid = cid)
                ApiType.App -> BiliHttpApi.getAppVideoShot(aid = aid, cid = cid)
            }
        val videoShot = VideoShot.fromVideoShot(videoShortResponse.getResponseData())
        return videoShot
    }
}
