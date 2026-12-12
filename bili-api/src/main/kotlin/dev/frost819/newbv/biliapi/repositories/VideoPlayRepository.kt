package dev.frost819.newbv.biliapi.repositories

import bilibili.app.playerunite.v1.PlayerGrpcKt
import bilibili.app.playerunite.v1.playViewUniteReq
import bilibili.community.service.dm.v1.DMGrpcKt
import bilibili.community.service.dm.v1.dmSegMobileReq
import bilibili.community.service.dm.v1.dmViewReq
import bilibili.pgc.gateway.player.v2.playViewReq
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

/** playurl 接口「请求错误」的业务码：带智能修复标志位的请求被服务端拒绝时返回它。 */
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
     * @param aid 视频 AV 号
     * @param cid 视频 CID
     * @param preferApiType 优先使用的接口类型
     * @param requestRemaster 是否请求智能修复流（仅 Web 接口生效）。App gRPC 接口收到该标志位后的
     *   行为没有验证过，而 gRPC 失败没有业务码可供回退，所以 App 接口保持 `fnval=4048` 不变
     */
    suspend fun getPlayData(
        aid: Long,
        cid: Long,
        preferApiType: ApiType,
        requestRemaster: Boolean = false,
    ): PlayData =
        when (preferApiType) {
            ApiType.Web -> {
                val playUrlData =
                    fetchWithRemasterFallback(requestRemaster) { fnval ->
                        BiliHttpApi.getVideoPlayUrl(
                            av = aid,
                            cid = cid,
                            fnval = fnval,
                            qn = 127,
                            fnver = 0,
                            fourk = 1,
                        )
                    }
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
                                            playerStub?.playViewUnite(
                                                playViewUniteReq {
                                                    vod =
                                                        videoVod {
                                                            this.aid = aid
                                                            this.cid = cid
                                                            fnval = 4048
                                                            qn = 127
                                                            fnver = 0
                                                            fourk = true
                                                            forceHost = 2
                                                            preferCodecType = codecType.toPlayerSharedCodeType()
                                                        }
                                                },
                                            ) ?: throw IllegalStateException("Player stub is not initialized")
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
     * 带「智能修复」标志位请求播放地址，服务端不接受时退回普通请求。
     *
     * 未登录的请求带上该标志位会被服务端以 [CODE_BAD_REQUEST] 拒绝（实测），所以匿名一律不带；
     * 已登录但账号没有修复流权限时是否同样拒绝未知，不能把标志位并进默认请求了事。这里失败一次
     * 就记住（[remasterFlagRejected]），本进程内不再携带，避免每个视频都多发一次注定失败的请求。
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
     * @param aid 视频 AV 号，可为空
     * @param cid 视频 CID，可为空
     * @param epid 分集 ID
     * @param preferCodec 偏好的编码
     * @param preferApiType 优先使用的接口类型
     * @param requestRemaster 是否请求智能修复流（仅 Web 接口生效），原因同 [getPlayData]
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
                    result
                }
            }
        }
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
