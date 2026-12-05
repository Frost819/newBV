package dev.frost819.newbv.app.ui.navigation

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * [ExternalIntentParser] 外部 Intent / DeepLink 解析单元测试。
 */
class ExternalIntentParserTest {
    @Test
    fun `parseExternalParams returns VideoPlayerRoute for aid and cid`() {
        val route =
            parseExternalParams(
                aid = 117727805049775L,
                cid = 44165828575L,
                bvid = "BV1FVkszfEgZ",
                title = "测试视频",
            )
        assertThat(route).isEqualTo(
            VideoPlayerRoute(
                aid = 117727805049775L,
                cid = 44165828575L,
                bvid = "BV1FVkszfEgZ",
                title = "测试视频",
            ),
        )
    }

    @Test
    fun `parseExternalParams returns VideoDetailRoute when openDetail is true`() {
        val route = parseExternalParams(aid = 12345L, bvid = "BV1xx411c7mD", openDetail = true)
        assertThat(route).isEqualTo(VideoDetailRoute(aid = 12345L, bvid = "BV1xx411c7mD"))
    }

    @Test
    fun `parseExternalParams returns PgcFeatureRoute for bangumi without aid`() {
        val route = parseExternalParams(epid = 32374L, seasonId = 1733L)
        assertThat(route).isEqualTo(PgcFeatureRoute(seasonId = 1733L, epid = 32374L))
    }

    @Test
    fun `parseExternalParams returns LivePlayerRoute for roomId`() {
        val route = parseExternalParams(roomId = 21452505L, title = "直播间")
        assertThat(route).isEqualTo(LivePlayerRoute(roomId = 21452505L, title = "直播间"))
    }

    @Test
    fun `parseExternalUri parses newbv custom scheme`() {
        val route =
            parseExternalUri(
                "newbv://video?aid=117727805049775&cid=44165828575&bvid=BV1FVkszfEgZ&title=%E6%B5%8B%E8%AF%95",
            )
        assertThat(route).isEqualTo(
            VideoPlayerRoute(
                aid = 117727805049775L,
                cid = 44165828575L,
                bvid = "BV1FVkszfEgZ",
                title = "测试",
            ),
        )
    }

    @Test
    fun `parseExternalUri parses bilibili web video URLs`() {
        assertThat(parseExternalUri("https://www.bilibili.com/video/BV1FVkszfEgZ?p=1"))
            .isEqualTo(VideoPlayerRoute(aid = 0L, cid = 0L, bvid = "BV1FVkszfEgZ"))
        assertThat(parseExternalUri("https://m.bilibili.com/video/av80433022"))
            .isEqualTo(VideoPlayerRoute(aid = 80433022L, cid = 0L))
    }

    @Test
    fun `parseExternalUri parses bilibili web bangumi and live URLs`() {
        assertThat(parseExternalUri("https://www.bilibili.com/bangumi/play/ep32374"))
            .isEqualTo(PgcFeatureRoute(seasonId = 0L, epid = 32374L))
        assertThat(parseExternalUri("https://www.bilibili.com/bangumi/play/ss1733"))
            .isEqualTo(PgcFeatureRoute(seasonId = 1733L, epid = null))
        assertThat(parseExternalUri("https://live.bilibili.com/21452505"))
            .isEqualTo(LivePlayerRoute(roomId = 21452505L))
    }

    @Test
    fun `parseExternalUri parses bilibili app scheme`() {
        assertThat(parseExternalUri("bilibili://video/BV1FVkszfEgZ"))
            .isEqualTo(VideoPlayerRoute(aid = 0L, cid = 0L, bvid = "BV1FVkszfEgZ"))
        assertThat(parseExternalUri("bilibili://video/80433022"))
            .isEqualTo(VideoPlayerRoute(aid = 80433022L, cid = 0L))
        assertThat(parseExternalUri("bilibili://live/21452505"))
            .isEqualTo(LivePlayerRoute(roomId = 21452505L))
    }

    @Test
    fun `parseExternalUri ignores unknown hosts and invalid URLs`() {
        assertThat(parseExternalUri("https://example.com/video/BV1FVkszfEgZ")).isNull()
        assertThat(parseExternalUri("not a valid uri")).isNull()
        assertThat(parseExternalUri("")).isNull()
    }
}
