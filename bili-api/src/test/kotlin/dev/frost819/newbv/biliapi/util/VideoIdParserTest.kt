package dev.frost819.newbv.biliapi.util

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * [VideoIdParser] 的单元测试。
 *
 * 覆盖 BV 号、AV 号、视频链接的识别，以及「普通搜索词不应被误判为视频 ID」的负向用例。
 */
class VideoIdParserTest {
    @Test
    fun `parses plain bvid`() {
        assertThat(VideoIdParser.parseBvid("BV17x411w7KC")).isEqualTo("BV17x411w7KC")
    }

    @Test
    fun `parses plain bvid with surrounding whitespace`() {
        assertThat(VideoIdParser.parseBvid("  BV17x411w7KC\n")).isEqualTo("BV17x411w7KC")
    }

    @Test
    fun `normalizes lowercase bv prefix`() {
        assertThat(VideoIdParser.parseBvid("bv17x411w7KC")).isEqualTo("BV17x411w7KC")
    }

    @Test
    fun `parses av number and converts to bvid`() {
        assertThat(VideoIdParser.parseBvid("av170001")).isEqualTo("BV17x411w7KC")
    }

    @Test
    fun `parses av number with uppercase prefix`() {
        assertThat(VideoIdParser.parseBvid("AV170001")).isEqualTo("BV17x411w7KC")
    }

    @Test
    fun `parses bvid from video link`() {
        assertThat(VideoIdParser.parseBvid("https://www.bilibili.com/video/BV17x411w7KC"))
            .isEqualTo("BV17x411w7KC")
    }

    @Test
    fun `parses bvid from video link with query params`() {
        assertThat(VideoIdParser.parseBvid("https://www.bilibili.com/video/BV17x411w7KC?p=2&t=30"))
            .isEqualTo("BV17x411w7KC")
    }

    @Test
    fun `parses av from video link`() {
        assertThat(VideoIdParser.parseBvid("https://www.bilibili.com/video/av170001"))
            .isEqualTo("BV17x411w7KC")
    }

    @Test
    fun `returns null for regular keyword`() {
        assertThat(VideoIdParser.parseBvid("原神")).isNull()
    }

    @Test
    fun `returns null for lone bv text`() {
        assertThat(VideoIdParser.parseBvid("BV")).isNull()
        assertThat(VideoIdParser.parseBvid("bv号怎么用")).isNull()
    }

    @Test
    fun `returns null for bvid with wrong length`() {
        assertThat(VideoIdParser.parseBvid("BV17x411w7K")).isNull()
        assertThat(VideoIdParser.parseBvid("BV17x411w7KCX")).isNull()
    }

    @Test
    fun `returns null for bvid containing ambiguous characters`() {
        // 0 与 O 不在 BV 号字符集中，属于常见手误
        assertThat(VideoIdParser.parseBvid("BV10x411w7KC")).isNull()
        assertThat(VideoIdParser.parseBvid("BV1Ox411w7KC")).isNull()
    }

    @Test
    fun `returns null for bare digits`() {
        // 裸数字更可能是想搜索的关键词，不做 AV 号解析
        assertThat(VideoIdParser.parseBvid("170001")).isNull()
    }

    @Test
    fun `returns null for av without digits`() {
        assertThat(VideoIdParser.parseBvid("av")).isNull()
    }

    @Test
    fun `returns null for av zero`() {
        assertThat(VideoIdParser.parseBvid("av0")).isNull()
    }

    @Test
    fun `returns null for out of range av number`() {
        assertThat(VideoIdParser.parseBvid("av${1L shl 51}")).isNull()
    }

    @Test
    fun `isVideoId agrees with parseBvid`() {
        assertThat(VideoIdParser.isVideoId("BV17x411w7KC")).isTrue()
        assertThat(VideoIdParser.isVideoId("原神")).isFalse()
    }
}
