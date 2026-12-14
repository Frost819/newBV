package dev.frost819.newbv.app.ui.navigation

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * [canReturnToExistingPlayer] 的单元测试。
 *
 * 验证「播放器 → 详情 → 点播放」时同视频直接返回、其余情况新建播放器的判定。
 */
class VideoNavigationTest {
    private val live = PlayerEntryInfo(superseded = false, aid = 100L, cid = 200L)

    @Test
    fun `returns false when entry below is not a player`() {
        assertThat(canReturnToExistingPlayer(null, 100L, 200L)).isFalse()
    }

    @Test
    fun `returns true for same aid and same cid`() {
        assertThat(canReturnToExistingPlayer(live, 100L, 200L)).isTrue()
    }

    @Test
    fun `returns true for same aid when target cid is unspecified`() {
        assertThat(canReturnToExistingPlayer(live, 100L, 0L)).isTrue()
    }

    @Test
    fun `returns false for same aid but different cid`() {
        assertThat(canReturnToExistingPlayer(live, 100L, 201L)).isFalse()
    }

    @Test
    fun `returns false for different aid`() {
        assertThat(canReturnToExistingPlayer(live, 101L, 200L)).isFalse()
    }

    @Test
    fun `returns false when player below is already superseded`() {
        assertThat(canReturnToExistingPlayer(live.copy(superseded = true), 100L, 200L)).isFalse()
    }
}
