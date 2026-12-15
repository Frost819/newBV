package dev.frost819.newbv.app.ui.screen.detail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.frost819.newbv.biliapi.entity.FavoriteFolderMetadata
import dev.frost819.newbv.core.theme.BVTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [FavoriteFolderDialog] 的方向键焦点测试。
 *
 * 覆盖 #354 / #372：弹窗打开后焦点落在第一个收藏夹，按右键能移动到下一个收藏夹，
 * 不会被弹回第一个。焦点请求只应发生一次，不能在每次重组/布局后重新请求。
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class FavoriteFolderDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun requestsFocusOnFirstFolderAfterOpen() {
        composeRule.setContent {
            BVTheme {
                FavoriteFolderDialog(
                    folders = fakeFolders(3),
                    selectedFolderIds = emptySet(),
                    onDismiss = {},
                    onUpdate = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("收藏夹 1").assertIsFocused()
    }

    @Test
    fun rightKeyMovesFocusBetweenFolders() {
        composeRule.setContent {
            BVTheme {
                FavoriteFolderDialog(
                    folders = fakeFolders(12),
                    selectedFolderIds = emptySet(),
                    onDismiss = {},
                    onUpdate = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("收藏夹 1").assertIsFocused()
        composeRule.onNodeWithText("收藏夹 1").performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("收藏夹 2").assertIsFocused()

        composeRule.onNodeWithText("收藏夹 2").performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("收藏夹 3").assertIsFocused()
    }

    @Test
    fun focusesFirstFolderWhenListArrivesAfterDialogOpens() {
        var folders by mutableStateOf(emptyList<FavoriteFolderMetadata>())
        composeRule.setContent {
            BVTheme {
                FavoriteFolderDialog(
                    folders = folders,
                    selectedFolderIds = emptySet(),
                    onDismiss = {},
                    onUpdate = {},
                )
            }
        }
        composeRule.waitForIdle()

        folders = fakeFolders(3)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("收藏夹 1").assertIsFocused()
    }

    @Test
    fun keepsFocusedFolderWhenListIsRefreshed() {
        var folders by mutableStateOf(fakeFolders(6))
        composeRule.setContent {
            BVTheme {
                FavoriteFolderDialog(
                    folders = folders,
                    selectedFolderIds = emptySet(),
                    onDismiss = {},
                    onUpdate = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("收藏夹 1").performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("收藏夹 2").assertIsFocused()

        // 收藏夹列表刷新成新的列表实例（例如重新拉取），焦点应留在原来的收藏夹上。
        folders = fakeFolders(8)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("收藏夹 2").assertIsFocused()
    }

    private fun fakeFolders(count: Int): List<FavoriteFolderMetadata> =
        (1..count).map { index ->
            FavoriteFolderMetadata(
                id = index.toLong(),
                fid = index.toLong(),
                mid = 1L,
                title = "收藏夹 $index",
                cover = null,
                videoInThisFav = false,
                mediaCount = 0,
            )
        }
}
