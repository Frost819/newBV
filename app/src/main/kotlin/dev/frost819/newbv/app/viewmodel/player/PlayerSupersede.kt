package dev.frost819.newbv.app.viewmodel.player

import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavBackStackEntry

/** 播放器条目已被新播放器取代的标记键（存于条目的 [SavedStateHandle]）。 */
internal const val KEY_PLAYER_SUPERSEDED = "player_superseded"

/** 播放器当前正在播放的 aid（播放器内切集不会改路由参数，故由 UI 层回写到条目）。 */
internal const val KEY_PLAYER_CURRENT_AID = "player_current_aid"

/** 播放器当前正在播放的 cid。 */
internal const val KEY_PLAYER_CURRENT_CID = "player_current_cid"

/**
 * 该播放器条目是否已被新播放器取代。
 *
 * 被取代的条目资源已释放，再次回到栈顶时应直接穿过（见 `SupersededPlayerPassThrough`）。
 */
internal fun NavBackStackEntry.isPlayerSuperseded(): Boolean = savedStateHandle[KEY_PLAYER_SUPERSEDED] ?: false

/**
 * 把该播放器条目标记为已被取代。
 *
 * 这里只写条目的 [SavedStateHandle]（导航语义，随进程恢复保留）；ViewModel 持有的是另一份
 * 句柄，观察不到这次写入，资源释放由调用方经 `PlayerSessionRegistry` 另行触发。
 */
internal fun NavBackStackEntry.markPlayerSuperseded() {
    savedStateHandle[KEY_PLAYER_SUPERSEDED] = true
}

/** 记录该播放器条目当前播放的 aid/cid，供「同视频快捷返回」判定。 */
internal fun NavBackStackEntry.recordPlayerCurrent(
    aid: Long,
    cid: Long,
) {
    savedStateHandle[KEY_PLAYER_CURRENT_AID] = aid
    savedStateHandle[KEY_PLAYER_CURRENT_CID] = cid
}

/** 读取播放器条目当前播放的 aid，未记录时返回 0。 */
internal fun NavBackStackEntry.playerCurrentAid(): Long = savedStateHandle[KEY_PLAYER_CURRENT_AID] ?: 0L

/** 读取播放器条目当前播放的 cid，未记录时返回 0。 */
internal fun NavBackStackEntry.playerCurrentCid(): Long = savedStateHandle[KEY_PLAYER_CURRENT_CID] ?: 0L
