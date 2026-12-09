package dev.frost819.newbv.biliapi.entity

/** playurl 接口请求参数里用到的标识值。 */
object PlayUrlFlags {
    /**
     * 向服务端声明本端的 DRM 技术类型：Widevine。
     *
     * 番剧请求的 `drm_tech_type`。DRM 番剧（响应里的 `is_drm`）不声明时，服务端只下发到 720P 的
     * 明文流，大会员也一样。`/pgc/player/web/v2/playurl` 带上这个声明后，清晰度放行到
     * 1080P 高码率、HDR 真彩，下发的仍是明文流（init 段是普通的 `avc1` / `hvc1` / `mp4a`，
     * 没有 `pssh`、`tenc` 盒），本端不需要 DRM 能力。对非 DRM 番剧没有影响：带与不带，
     * 流列表逐项相同（2026-12 实测）。
     *
     * 只适用于上述旧端点。网页端的新端点 `/ogv/player/playview` 带上它返回的是真正加密的
     * Widevine 流，本端播放不了，不要换过去。
     */
    const val DRM_TECH_TYPE_WIDEVINE = 2
}
