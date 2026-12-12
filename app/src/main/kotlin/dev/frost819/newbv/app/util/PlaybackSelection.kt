package dev.frost819.newbv.app.util

import dev.frost819.newbv.biliapi.entity.DashVideo
import dev.frost819.newbv.biliapi.entity.PlayData
import dev.frost819.newbv.data.datastore.VideoCodec

/** 可选的「画质 + 编码」组合。 */
data class PlaybackCandidate(
    val quality: Int,
    val codec: VideoCodec,
)

/**
 * 汇总指定画质下可用的视频编码。
 *
 * Web 旧端点的 `support_formats[].codecs` 常为 null，导致编码表为空（表现为
 * 编码菜单空白，issue #263）；此时从 dash 流按 codec 字符串 / codecId 反推兜底。
 *
 * @param data 播放数据。
 * @param qualityId 画质 ID（qn）。
 * @return 该画质下可用编码，按 ordinal 排序。
 */
fun collectCodecs(
    data: PlayData,
    qualityId: Int,
): List<VideoCodec> {
    val fromTable = data.codec[qualityId]?.mapNotNull { VideoCodec.fromCodecString(it) } ?: emptyList()
    val fromTracks =
        data.dashVideos
            .filter { it.quality == qualityId }
            .mapNotNull { track ->
                track.codecs?.takeIf { it.isNotBlank() }?.let { VideoCodec.fromCodecString(it) }
                    ?: VideoCodec.fromCodecId(track.codecId)
            }
    return (fromTable + fromTracks).distinct().sortedBy { it.ordinal }
}

/**
 * 画质遍历顺序。
 *
 * - 存在不高于目标的画质时：只按**从高到低**遍历这些低档位。更高画质需求更大，
 *   低档位都解不了时更高档位更不可能成功，故不纳入。
 * - 可用画质**全部高于目标**时：按**从低到高**遍历，最低者最接近目标且解码风险最小。
 */
fun orderQualities(
    available: List<Int>,
    requested: Int,
): List<Int> {
    val sorted = available.filter { it > 0 }.distinct().sorted()
    val atOrBelow = sorted.filter { it <= requested }.sortedDescending()
    return atOrBelow.ifEmpty { sorted }
}

/** 判断某条 DASH 流是否属于指定编码（优先用 codecs 串，其次 codecId）。 */
fun trackMatchesCodec(
    track: DashVideo,
    codec: VideoCodec,
): Boolean {
    val codecStr = track.codecs
    return if (!codecStr.isNullOrBlank()) {
        codec.prefixes.any { codecStr.startsWith(it) }
    } else {
        VideoCodec.fromCodecId(track.codecId) == codec
    }
}

/** 查找指定画质 + 编码的 DASH 视频流。 */
fun findTrack(
    data: PlayData,
    quality: Int,
    codec: VideoCodec,
): DashVideo? = data.dashVideos.firstOrNull { it.quality == quality && trackMatchesCodec(it, codec) }

/**
 * 画质 ID（qn）对应的标称高度，用作自动选用智能修复流时的分辨率上限。
 *
 * 1080P+ 及以上的档位一律按「不限」处理：选这些档位的用户要的是最好画质。
 */
fun nominalHeight(qualityId: Int): Int =
    when (qualityId) {
        6 -> 240
        16 -> 360
        32 -> 480
        64, 74 -> 720
        80 -> 1080
        else -> Int.MAX_VALUE
    }

/**
 * 判断是否应自动选用智能修复流。
 *
 * 用户限定了较低的默认分辨率时多半是在限码率，修复流比它还高就不替他越过；
 * 这类视频的修复流仍在清晰度列表里，可以手动选。
 *
 * @param preferRemaster 用户是否开启「优先播放智能修复」。
 * @param remasterHeight 修复流的实际高度（像素）；未知（0）时不自动选用。
 * @param defaultQualityId 用户默认分辨率（qn），作为分辨率上限。
 * @return 是否自动选用。
 */
fun shouldPreferRemaster(
    preferRemaster: Boolean,
    remasterHeight: Int,
    defaultQualityId: Int,
): Boolean = preferRemaster && remasterHeight > 0 && remasterHeight <= nominalHeight(defaultQualityId)

/**
 * 按「目标画质优先、逐档降级 + 编码偏好」挑选首个本机可解码的组合。
 *
 * @param data 播放数据。
 * @param requestedQualityId 用户期望画质（qn）。
 * @param preferredCodec 用户偏好的编码，排在最前。
 * @param capabilityProvider 设备解码能力查询器。
 * @return 可解码组合；全部不可解码时返回 null（交由运行时回退兜底）。
 */
fun pickDecodableProfile(
    data: PlayData,
    requestedQualityId: Int,
    preferredCodec: VideoCodec,
    capabilityProvider: VideoCapabilityProvider,
): PlaybackCandidate? {
    val qualities = orderQualities(data.dashVideos.map { it.quality }, requestedQualityId)
    val codecOrder =
        listOf(
            preferredCodec,
            VideoCodec.HEVC,
            VideoCodec.AV1,
            VideoCodec.AVC,
            VideoCodec.DVH1,
        ).distinct()
    for (quality in qualities) {
        val available = collectCodecs(data, quality).toSet()
        for (codec in codecOrder.filter { it in available }) {
            val track = findTrack(data, quality, codec) ?: continue
            val profile =
                VideoDecodeProfile(
                    codec = codec,
                    width = track.width,
                    height = track.height,
                    frameRate = track.frameRate.toFloatOrNull(),
                    codecs = track.codecs,
                )
            if (capabilityProvider.isDecodable(profile)) {
                return PlaybackCandidate(quality, codec)
            }
        }
    }
    return null
}
