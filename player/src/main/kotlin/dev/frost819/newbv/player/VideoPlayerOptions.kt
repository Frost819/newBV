package dev.frost819.newbv.player

/**
 * 播放器配置选项。
 *
 * @param userAgent 自定义 User-Agent，用于 HTTP 请求
 * @param referer 媒体请求 Referer 的初值，用于 B 站防盗链验证。该不该带取决于地址由哪个接口签发，
 *   点播每次起播前会按实际来源重新下发（见 `ExoMediaPlayer.setHeader`），这里只决定一开始的取值
 * @param enableSoftwareVideoDecoder 是否强制使用软件视频解码（用于不支持硬解的编码）
 */
data class VideoPlayerOptions(
    val userAgent: String? = null,
    val referer: String? = null,
    val enableSoftwareVideoDecoder: Boolean = false,
)
