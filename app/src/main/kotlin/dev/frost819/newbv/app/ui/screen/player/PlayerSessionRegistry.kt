package dev.frost819.newbv.app.ui.screen.player

import androidx.navigation.NavBackStackEntry
import java.util.WeakHashMap

/**
 * 播放器条目 → 资源释放回调的登记处。
 *
 * 「已被取代」标记写在 [NavBackStackEntry.savedStateHandle]，而 Hilt 注入给 ViewModel 的
 * `SavedStateHandle` 是 `createSavedStateHandle()` 按 ViewModel 另分的一槽，两者只共享
 * 保存/恢复通道，写入互相不可见，ViewModel 观察不到条目的标记。因此释放不能靠
 * `SavedStateHandle` 通知，改由 UI 层把释放动作登记在这里，打标记时显式触发。
 *
 * 回调随条目存活：被取代的条目已移出组合，不能依赖 Composable 的 `onDispose`，
 * 所以只在条目登记、触发时一次性取出。使用弱键，条目出栈后自动回收，不会泄漏。
 * 仅在主线程访问。
 */
internal object PlayerSessionRegistry {
    private val releasers = WeakHashMap<NavBackStackEntry, () -> Unit>()

    /**
     * 登记条目的释放回调，同一条目重复登记以最新的为准。
     *
     * @param entry 播放器条目
     * @param release 释放播放器与弹幕引擎的动作
     */
    fun register(
        entry: NavBackStackEntry,
        release: () -> Unit,
    ) {
        releasers[entry] = release
    }

    /**
     * 触发并移除条目的释放回调；没有登记（如进程恢复后的死条目）时什么都不做。
     *
     * @param entry 被取代的播放器条目
     */
    fun release(entry: NavBackStackEntry) {
        releasers.remove(entry)?.invoke()
    }
}
