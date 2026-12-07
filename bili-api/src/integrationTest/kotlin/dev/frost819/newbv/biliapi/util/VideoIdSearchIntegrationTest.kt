package dev.frost819.newbv.biliapi.util

import com.google.common.truth.Truth.assertThat
import dev.frost819.newbv.biliapi.entity.ApiType
import dev.frost819.newbv.biliapi.http.BiliHttpApi
import dev.frost819.newbv.biliapi.repositories.AuthRepository
import dev.frost819.newbv.biliapi.repositories.ChannelRepository
import dev.frost819.newbv.biliapi.repositories.CoinRepository
import dev.frost819.newbv.biliapi.repositories.FavoriteRepository
import dev.frost819.newbv.biliapi.repositories.LikeRepository
import dev.frost819.newbv.biliapi.repositories.VideoDetailRepository
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Paths
import java.util.Properties

/**
 * [VideoIdParser] 的集成测试。
 *
 * 单元测试只能证明「字符串解析成什么」，无法证明「解析出的 BV 号真的对应一条视频」。
 * 这里用真实网络回查：把各种形式的输入解析成 BV 号后，用详情接口取回视频，
 * 断言 aid 与标题与预期一致，覆盖「按 BV 号 / AV 号 / 链接搜索」整条链路。
 *
 * 需要 `local.properties` 中的测试凭证与可用网络。
 */
class VideoIdSearchIntegrationTest {
    companion object {
        private val localProperties =
            Properties().apply {
                val path = Paths.get("../local.properties").toAbsolutePath().toString()
                load(File(path).bufferedReader())
            }
        val SESSDATA: String =
            runCatching { localProperties.getProperty("test.sessdata") }.getOrNull() ?: ""
        val BILI_JCT: String =
            runCatching { localProperties.getProperty("test.bili_jct") }.getOrNull() ?: ""
        val UID: Long =
            runCatching { localProperties.getProperty("test.uid") }.getOrNull()?.toLongOrNull() ?: 2
        val ACCESS_TOKEN: String =
            runCatching { localProperties.getProperty("test.access_token") }.getOrNull() ?: ""
        val BUVID: String =
            runCatching { localProperties.getProperty("test.buvid") }.getOrNull() ?: ""

        /** 用于验证的稳定视频：av170001（BV17x411w7KC）。 */
        private const val KNOWN_AID = 170001L
        private const val KNOWN_BVID = "BV17x411w7KC"
    }

    private val authRepository = AuthRepository()
    private val channelRepository = ChannelRepository()
    private val videoDetailRepository =
        VideoDetailRepository(
            authRepository,
            channelRepository,
            FavoriteRepository(authRepository),
            LikeRepository(authRepository),
            CoinRepository(authRepository),
        )

    init {
        channelRepository.initDefaultChannel(ACCESS_TOKEN, BUVID)
        BiliHttpApi.init(buvid3 = BUVID, sessData = SESSDATA, biliJct = BILI_JCT, mid = UID, accessToken = ACCESS_TOKEN)
        authRepository.sessionData = SESSDATA
        authRepository.accessToken = ACCESS_TOKEN
        authRepository.biliJct = BILI_JCT
    }

    /**
     * 解析输入 → 得到 BV 号 → 请求详情，断言确实是同一支视频。
     *
     * @param input 用户在搜索框里输入的内容。
     */
    private suspend fun assertInputResolvesToKnownVideo(input: String) {
        val bvid = VideoIdParser.parseBvid(input)
        assertThat(bvid).isEqualTo(KNOWN_BVID)

        val aid = AvBvConverter.bv2av(bvid!!)
        assertThat(aid).isEqualTo(KNOWN_AID)

        val detail = videoDetailRepository.getVideoDetail(aid = aid, preferApiType = ApiType.Web)
        println("input=$input → bvid=$bvid aid=$aid title=${detail.title}")
        assertThat(detail.aid).isEqualTo(KNOWN_AID)
        assertThat(detail.title).isNotEmpty()
    }

    @Test
    fun `search by plain bvid resolves to real video`() =
        runBlocking {
            assertInputResolvesToKnownVideo("BV17x411w7KC")
        }

    @Test
    fun `search by lowercase bv prefix resolves to real video`() =
        runBlocking {
            assertInputResolvesToKnownVideo("bv17x411w7KC")
        }

    @Test
    fun `search by av number resolves to real video`() =
        runBlocking {
            assertInputResolvesToKnownVideo("av170001")
        }

    @Test
    fun `search by video link resolves to real video`() =
        runBlocking {
            assertInputResolvesToKnownVideo("https://www.bilibili.com/video/BV17x411w7KC")
        }

    @Test
    fun `search by video link with query params resolves to real video`() =
        runBlocking {
            assertInputResolvesToKnownVideo("https://www.bilibili.com/video/BV17x411w7KC?p=1&t=30")
        }

    @Test
    fun `search by av link resolves to real video`() =
        runBlocking {
            assertInputResolvesToKnownVideo("https://www.bilibili.com/video/av170001")
        }

    @Test
    fun `regular keyword does not resolve to video id`() {
        // 普通关键词必须回退到搜索，不能被当成视频 ID
        assertThat(VideoIdParser.parseBvid("bilibili")).isNull()
        assertThat(VideoIdParser.parseBvid("170001")).isNull()
    }
}
