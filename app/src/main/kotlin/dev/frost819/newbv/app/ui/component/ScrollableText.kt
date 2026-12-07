package dev.frost819.newbv.app.ui.component

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.frost819.newbv.core.focus.focusedBorder

/** 单次方向键滚动的距离。约等于两行正文，遥控器上连续按动不会显得跳跃过大。 */
private val DEFAULT_SCROLL_STEP = 56.dp

/** 获得焦点时的边框宽度。文本区面积大，用细边框避免抢夺内容。 */
private val FOCUS_BORDER_WIDTH = 2.dp

/**
 * 可用遥控器方向键滚动的长文本区域。
 *
 * Compose 的 [verticalScroll] 只响应 `PageUp` / `PageDown`，不处理方向键，
 * 触屏用户可以拖动、遥控器用户却无法滚动。本组件补上方向上下键的滚动：
 *
 * - 只有内容确实超出一屏时才可获得焦点，内容较短时不占用焦点位置
 * - 内容滚到边界后不再消费按键，焦点可以继续移动到下方按钮
 * - 获得焦点时显示边框，提示此处可滚动
 *
 * @param text 要显示的文本。
 * @param modifier 修饰符。
 * @param maxHeight 最大高度；为 null 时不限制，由父容器约束。
 * @param scrollStep 单次按方向键滚动的距离。
 */
@Composable
fun ScrollableText(
    text: String,
    modifier: Modifier = Modifier,
    maxHeight: Dp? = null,
    scrollStep: Dp = DEFAULT_SCROLL_STEP,
) {
    val scrollState = rememberScrollState()
    val stepPx = with(LocalDensity.current) { scrollStep.toPx() }
    val canScroll = scrollState.canScrollForward || scrollState.canScrollBackward

    Column(
        modifier =
            modifier
                .then(if (maxHeight != null) Modifier.heightIn(max = maxHeight) else Modifier)
                .focusedBorder(width = FOCUS_BORDER_WIDTH)
                .padding(8.dp)
                .verticalScroll(scrollState)
                // 内容放得下时不可聚焦：避免多出一个没有实际作用的焦点落点
                .focusable(enabled = canScroll)
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        // dispatchRawDelta 返回实际消费的像素；返回 0 表示已到边界，
                        // 此时放行按键，让焦点移动到相邻组件，避免把焦点困在这里
                        Key.DirectionDown -> scrollState.dispatchRawDelta(stepPx) != 0f
                        Key.DirectionUp -> scrollState.dispatchRawDelta(-stepPx) != 0f
                        else -> false
                    }
                },
    ) {
        Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
