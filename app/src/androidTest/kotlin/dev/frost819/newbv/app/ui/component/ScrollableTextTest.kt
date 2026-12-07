package dev.frost819.newbv.app.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasRequestFocusAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.tv.material3.MaterialTheme as TvMaterialTheme

/**
 * [ScrollableText] 的插桩测试。
 *
 * 重点验证遥控器方向键能滚动超出高度限制的长文本，以及内容放得下时
 * 不会多出一个没有作用的焦点落点。
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ScrollableTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val longText =
        (1..80).joinToString("\n") { "第 $it 行：这是一段用于测试滚动的更新说明文字。" }

    private fun setContent(text: String) {
        composeRule.setContent {
            TvMaterialTheme {
                Box(modifier = Modifier.width(300.dp)) {
                    ScrollableText(
                        text = text,
                        modifier = Modifier.testTag(TAG),
                        maxHeight = 120.dp,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun dpadDown_scrollsLongText() {
        setContent(longText)

        composeRule.onNodeWithTag(TAG).requestFocus()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TAG).assertIsFocused()

        val before = composeRule.onNodeWithText(longText).getUnclippedBoundsInRoot().top

        composeRule.onNodeWithTag(TAG).performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()

        val after = composeRule.onNodeWithText(longText).getUnclippedBoundsInRoot().top
        // 按下方向键后内容向下滚动，文本整体上移，顶边 y 比滚动前更靠上
        assertThat(after).isLessThan(before)
    }

    @Test
    fun shortText_doesNotTakeFocus() {
        setContent("无需滚动的短文本")

        // 内容放得下时 focusable 为 false，整棵树里不应有可请求焦点的节点
        composeRule.onAllNodes(hasRequestFocusAction()).assertCountEquals(0)
    }

    private companion object {
        const val TAG = "scrollable_text"
    }
}
