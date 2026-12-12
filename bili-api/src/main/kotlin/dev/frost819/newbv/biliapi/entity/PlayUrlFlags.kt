package dev.frost819.newbv.biliapi.entity

/**
 * playurl 接口的 `fnval`（视频流格式标识）位常量，以及「智能修复」流的标识。
 *
 * `fnval` 是二进制属性位，用 OR 组合。各比特含义见 bilibili-API-collect 的
 * `video/videostream_url.md` 与 `bangumi/videostream_url.md`。
 */
object PlayUrlFlags {
    /** 全部可用 DASH 流：DASH(16) | HDR(64) | 4K(128) | 杜比音频(256) | 杜比视界(512) | 8K(1024) | AV1(2048)。 */
    const val FNVAL_ALL_DASH = 4048

    /**
     * 请求智能修复流的标志位。
     *
     * 文档里写作 `fnval & 12240`，即 DASH 位与这一位同时置位；只对已登录的请求有效，
     * 未登录的请求带上它会被服务端以 -400 拒绝，所以不能并进默认请求。
     */
    const val FNVAL_REMASTER = 8192

    /** 全部 DASH 流 + 智能修复。 */
    const val FNVAL_ALL_DASH_WITH_REMASTER = FNVAL_ALL_DASH or FNVAL_REMASTER

    /**
     * 智能修复流的清晰度 ID（qn）。
     *
     * 服务端把修复后的画面转码成一个独立清晰度，与普通流一起出现在 `dash.video` 里，
     * 以 `id` 区分。它不是分辨率意义上的清晰度档位：同一个 ID 只表示「这条流经过修复」，
     * 实际分辨率以流自身的宽高为准。
     */
    const val REMASTER_QUALITY = 100

    /** 智能修复流在界面上的显示名称。 */
    const val REMASTER_LABEL = "智能修复"
}
