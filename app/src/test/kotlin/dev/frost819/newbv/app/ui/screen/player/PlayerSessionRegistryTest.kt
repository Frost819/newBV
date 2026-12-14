package dev.frost819.newbv.app.ui.screen.player

import androidx.navigation.NavBackStackEntry
import com.google.common.truth.Truth.assertThat
import io.mockk.mockk
import org.junit.jupiter.api.Test

/**
 * [PlayerSessionRegistry] 的单元测试：释放回调按条目登记，触发一次后即移除。
 */
class PlayerSessionRegistryTest {
    @Test
    fun `release invokes registered callback once`() {
        // Given
        val entry = mockk<NavBackStackEntry>()
        var calls = 0
        PlayerSessionRegistry.register(entry) { calls++ }

        // When
        PlayerSessionRegistry.release(entry)
        PlayerSessionRegistry.release(entry)

        // Then
        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun `release only affects the given entry`() {
        // Given
        val old = mockk<NavBackStackEntry>()
        val live = mockk<NavBackStackEntry>()
        val released = mutableListOf<String>()
        PlayerSessionRegistry.register(old) { released += "old" }
        PlayerSessionRegistry.register(live) { released += "live" }

        // When
        PlayerSessionRegistry.release(old)

        // Then
        assertThat(released).containsExactly("old")
        PlayerSessionRegistry.release(live)
    }

    @Test
    fun `register again replaces previous callback`() {
        // Given
        val entry = mockk<NavBackStackEntry>()
        val released = mutableListOf<String>()
        PlayerSessionRegistry.register(entry) { released += "first" }
        PlayerSessionRegistry.register(entry) { released += "second" }

        // When
        PlayerSessionRegistry.release(entry)

        // Then
        assertThat(released).containsExactly("second")
    }

    @Test
    fun `release without registration does nothing`() {
        val entry = mockk<NavBackStackEntry>()

        PlayerSessionRegistry.release(entry)
    }
}
