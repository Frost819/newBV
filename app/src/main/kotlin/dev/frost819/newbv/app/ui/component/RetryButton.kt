package dev.frost819.newbv.app.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.frost819.newbv.core.focus.focusInvertedColors
import dev.frost819.newbv.core.focus.touchClickable
import dev.frost819.newbv.core.theme.BVTheme

/**
 * 统一的「重试」按钮。
 *
 * 样式与详情页错误态的重试按钮保持一致：中等圆角、聚焦时 2dp 描边、
 * 聚焦反色（容器与内容色互换）。供列表底部错误提示、播放器错误覆盖层、
 * 详情页错误页共用，避免各页面各写一份导致视觉漂移。
 *
 * 支持 D-Pad 确认键（TV Material3 [Surface] 自带 `tvClickable`）与触屏点击
 * （[touchClickable] 补充 `pointerInput`，见踩坑记录 11.11.1）。
 *
 * @param onClick 点击回调。
 * @param modifier 修饰符。
 * @param focusRequester 可选的焦点请求器，用于页面进入/错误出现时自动聚焦。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RetryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    Surface(
        modifier =
            modifier
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .touchClickable(onClick = onClick),
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape = MaterialTheme.shapes.medium),
        border =
            ClickableSurfaceDefaults.border(
                focusedBorder =
                    Border(
                        border = BorderStroke(2.dp, MaterialTheme.colorScheme.border),
                        shape = MaterialTheme.shapes.medium,
                    ),
            ),
        colors =
            focusInvertedColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            text = "重试",
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun RetryButtonPreview() {
    BVTheme {
        RetryButton(onClick = {})
    }
}
