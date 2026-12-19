package dev.frost819.newbv.app.ui.screen.search

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.frost819.newbv.app.ui.component.FocusSaver
import dev.frost819.newbv.app.ui.component.focusSaverItem
import dev.frost819.newbv.app.ui.component.search.SearchKeyword
import dev.frost819.newbv.app.ui.component.search.SoftKeyboard
import dev.frost819.newbv.app.viewmodel.search.SearchInputViewModel
import dev.frost819.newbv.core.focus.touchClickable
import dev.frost819.newbv.data.datastore.Prefs

/**
 * 搜索输入页内容。
 *
 * 三列水平布局：搜索框+软键盘 | 热词/建议 | 搜索历史。
 * 所有可聚焦元素接入 [FocusSaver]，从搜索结果页返回后恢复焦点。
 *
 * @param focusRequester 内容区入口焦点请求器（由 MainScreen 传入）。
 * @param focusSaver 焦点恢复器（由 MainScreen 共享传入）。
 * @param onSearch 点击搜索回调。
 */
@Composable
fun SearchInputContent(
    modifier: Modifier = Modifier,
    viewModel: SearchInputViewModel,
    focusRequester: FocusRequester,
    focusSaver: FocusSaver,
    onSearch: (String) -> Unit,
) {
    val uiState by viewModel.uiState.collectAsState()
    val keyboardController = LocalSoftwareKeyboardController.current

    // 跳转前先收起系统输入法：通过热词/建议/历史触发搜索时焦点已经不在
    // 输入框上，若输入法仍处于显示状态，会残留到搜索结果页等下一层页面。
    val submitSearch: (String) -> Unit = { keyword ->
        keyboardController?.hide()
        onSearch(keyword)
    }

    Row(
        modifier =
            modifier
                .fillMaxSize()
                .padding(start = 24.dp, top = 24.dp, end = 24.dp)
                .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // 列 1：搜索框 + 软键盘
        SearchInputColumn(
            focusRequester = focusRequester,
            searchButtonModifier = Modifier.focusSaverItem(focusSaver, "search_button"),
            keyword = uiState.keyword,
            onKeywordChange = { viewModel.updateKeyword(it) },
            onSearch = { submitSearch(uiState.keyword) },
        )

        // 列 2：热词或建议
        if (uiState.keyword.isEmpty()) {
            SearchHotwordsColumn(
                hotwords = uiState.hotwords,
                onSearch = submitSearch,
                focusSaver = focusSaver,
            )
        } else {
            SearchSuggestsColumn(
                suggests = uiState.suggests,
                onSearch = submitSearch,
                focusSaver = focusSaver,
            )
        }

        // 列 3：搜索历史
        SearchHistoryColumn(
            histories = uiState.histories,
            onSearch = submitSearch,
            onDelete = { viewModel.deleteHistory(it) },
            onDeleteAll = { viewModel.clearAllHistories() },
            focusSaver = focusSaver,
        )
    }
}

/**
 * 把方向键映射为焦点移动方向。
 *
 * 文本输入框默认会把方向键吞掉用于移动光标，导致外接键盘无法像遥控器那样
 * 用方向键把焦点移出输入框。
 */
private fun KeyEvent.toFocusDirection(): FocusDirection? =
    when (key) {
        Key.DirectionUp -> FocusDirection.Up
        Key.DirectionDown -> FocusDirection.Down
        Key.DirectionLeft -> FocusDirection.Left
        Key.DirectionRight -> FocusDirection.Right
        else -> null
    }

/**
 * 处理搜索框聚焦时的按键。
 *
 * 纯方向键交给焦点系统导航；带 Ctrl/Alt/Shift 的组合键保留文本编辑语义。
 * Esc/Back 先从输入框退出（焦点回到软键盘并收起输入法），不再冒泡到
 * MainScreen 的双击退出逻辑。
 *
 * @return 是否已消费该事件。
 */
private fun handleSearchTextFieldKey(
    event: KeyEvent,
    focusManager: FocusManager,
    onExit: () -> Unit,
): Boolean {
    if (event.key == Key.Escape || event.key == Key.Back) {
        if (event.type == KeyEventType.KeyDown) {
            onExit()
        }
        return true
    }

    val direction = event.toFocusDirection() ?: return false
    if (event.type != KeyEventType.KeyDown ||
        event.isCtrlPressed ||
        event.isAltPressed ||
        event.isShiftPressed
    ) {
        return false
    }
    return focusManager.moveFocus(direction)
}

@Composable
private fun SearchInputColumn(
    focusRequester: FocusRequester,
    searchButtonModifier: Modifier,
    keyword: String,
    onKeywordChange: (String) -> Unit,
    onSearch: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var isTextFieldFocused by remember { mutableStateOf(false) }

    // 先隐藏系统输入法并把焦点交回软键盘首个按键；若首个按键当前不可用
    // （例如尚未组合完成），退回到清空焦点，避免焦点卡死在输入框里。
    val exitTextField: () -> Unit = {
        keyboardController?.hide()
        if (runCatching { focusRequester.requestFocus() }.isFailure) {
            focusManager.clearFocus()
        }
    }

    // 输入框聚焦时优先拦截返回/ESC，避免被 MainScreen 的双击退出吃掉。
    BackHandler(enabled = isTextFieldFocused, onBack = exitTextField)

    // 离开搜索输入页（如切 Tab/导航）时兜底收起输入法。
    DisposableEffect(Unit) {
        onDispose { keyboardController?.hide() }
    }

    androidx.compose.foundation.layout.Box(
        modifier =
            Modifier
                .width(280.dp)
                .fillMaxHeight()
                .focusGroup(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier =
                Modifier.onPreviewKeyEvent { event ->
                    isTextFieldFocused &&
                        handleSearchTextFieldKey(
                            event = event,
                            focusManager = focusManager,
                            onExit = exitTextField,
                        )
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                modifier =
                    Modifier
                        .width(258.dp)
                        .onFocusChanged { focusState ->
                            // 焦点离开输入框（方向键移出/点击其他控件）时收起系统输入法，
                            // Compose 文本框失焦不会自动隐藏 IME。
                            if (isTextFieldFocused && !focusState.isFocused) {
                                keyboardController?.hide()
                            }
                            isTextFieldFocused = focusState.isFocused
                        },
                value = keyword,
                onValueChange = onKeywordChange,
                maxLines = 1,
                shape = MaterialTheme.shapes.large,
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.border,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        cursorColor = MaterialTheme.colorScheme.primary,
                    ),
                placeholder = { Text("搜索") },
            )
            SoftKeyboard(
                firstButtonFocusRequester = focusRequester,
                searchButtonModifier = searchButtonModifier,
                onClick = { onKeywordChange(keyword + it) },
                onClear = { onKeywordChange("") },
                onDelete = {
                    if (keyword.isNotEmpty()) {
                        onKeywordChange(keyword.dropLast(1))
                    }
                },
                onSearch = onSearch,
            )
        }
    }
}

@Composable
private fun SearchHotwordsColumn(
    hotwords: List<dev.frost819.newbv.biliapi.entity.search.Hotword>,
    onSearch: (String) -> Unit,
    focusSaver: FocusSaver,
) {
    var showHotword by remember { mutableStateOf(Prefs.showHotword) }

    Column(
        modifier =
            Modifier
                .width(250.dp)
                .fillMaxHeight()
                .focusGroup(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                text = "热搜",
                style = MaterialTheme.typography.titleLarge,
            )
            IconButton(
                modifier =
                    Modifier.touchClickable(
                        onClick = {
                            showHotword = !showHotword
                            Prefs.showHotword = showHotword
                        },
                    ),
                onClick = {
                    showHotword = !showHotword
                    Prefs.showHotword = showHotword
                },
                colors =
                    ButtonDefaults.colors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
            ) {
                if (showHotword) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowUp,
                        contentDescription = "收起热搜",
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "展开热搜",
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = showHotword,
            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
        ) {
            LazyColumn(
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                itemsIndexed(hotwords) { index, hotword ->
                    SearchKeyword(
                        modifier = Modifier.focusSaverItem(focusSaver, "search_hotword_$index"),
                        keyword = hotword.showName,
                        onClick = { onSearch(hotword.showName) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchSuggestsColumn(
    suggests: List<String>,
    onSearch: (String) -> Unit,
    focusSaver: FocusSaver,
) {
    Column(
        modifier =
            Modifier
                .width(250.dp)
                .fillMaxHeight()
                .focusGroup(),
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            text = "搜索建议",
            style = MaterialTheme.typography.titleLarge,
        )
        LazyColumn(
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            itemsIndexed(suggests) { index, suggest ->
                SearchKeyword(
                    modifier = Modifier.focusSaverItem(focusSaver, "search_suggest_$index"),
                    keyword = suggest,
                    onClick = { onSearch(suggest) },
                )
            }
        }
    }
}

@Composable
private fun SearchHistoryColumn(
    histories: List<dev.frost819.newbv.data.db.entity.SearchHistoryEntity>,
    onSearch: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDeleteAll: () -> Unit,
    focusSaver: FocusSaver,
) {
    var deleteMode by remember { mutableStateOf(false) }

    Column(
        modifier =
            Modifier
                .width(250.dp)
                .fillMaxHeight()
                .focusGroup(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                text = "搜索历史",
                style = MaterialTheme.typography.titleLarge,
            )
            Row {
                if (deleteMode && histories.isNotEmpty()) {
                    IconButton(
                        modifier = Modifier.touchClickable(onClick = onDeleteAll),
                        onClick = onDeleteAll,
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = "清空全部",
                        )
                    }
                }
                IconButton(
                    modifier = Modifier.touchClickable(onClick = { deleteMode = !deleteMode }),
                    onClick = { deleteMode = !deleteMode },
                ) {
                    if (deleteMode) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "退出删除模式",
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "进入删除模式",
                        )
                    }
                }
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            itemsIndexed(histories) { index, history ->
                SearchKeyword(
                    modifier = Modifier.focusSaverItem(focusSaver, "search_history_$index"),
                    keyword = history.keyword,
                    onClick = {
                        if (deleteMode) {
                            onDelete(history.keyword)
                        } else {
                            onSearch(history.keyword)
                        }
                    },
                    trailingIcon =
                        if (deleteMode) {
                            {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = null,
                                )
                            }
                        } else {
                            null
                        },
                )
            }
        }
    }
}
