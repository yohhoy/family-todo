package jp.yoh.android.familytodo.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.SortMode
import jp.yoh.android.familytodo.data.TodoGroup
import jp.yoh.android.familytodo.data.TodoRow
import jp.yoh.android.familytodo.data.ViewTarget
import kotlinx.coroutines.delay
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** 猶予期間が過ぎたら並べ直すための、いまの時刻（猶予期間中だけ細かく進める） */
@Composable
fun rememberNow(state: LocalState): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.grace, now) {
        val next = state.grace.values.map { it.until }.filter { it > now }.minOrNull()
        if (next != null) {
            delay(next - now + 50)
            now = System.currentTimeMillis()
        }
    }
    LaunchedEffect(state) { now = System.currentTimeMillis() }
    return now
}

/**
 * TODO 一覧画面（設計書4章）。上部のタブで「すべて」「自分の担当」「各カテゴリ」を選ぶ。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodoListScreen(
    vm: AppViewModel,
    state: LocalState,
    refreshing: Boolean,
    snackbar: SnackbarHostState,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val today = LocalDate.now()
    val now = rememberNow(state)
    val collator = remember { Ordering.titleComparator() }
    val categories = state.selectableCategories
    val targets: List<ViewTarget> = listOf(ViewTarget.All, ViewTarget.Mine) + categories.map { ViewTarget.OfCategory(it.id) }
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    if (tabIndex >= targets.size) tabIndex = 0
    val target = targets[tabIndex]
    val mode = state.settings.sortMode

    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    SortMenu(mode) { vm.setSortMode(it) }
                    RefreshButton(refreshing) { vm.refresh() }
                    OverflowMenu(onOpenHistory, onOpenSettings)
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { adding = true }) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.add))
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        androidx.compose.foundation.layout.Column(Modifier.padding(padding).fillMaxSize()) {
            PrimaryScrollableTabRow(selectedTabIndex = tabIndex, edgePadding = 8.dp) {
                targets.forEachIndexed { i, t ->
                    Tab(
                        selected = i == tabIndex,
                        onClick = { tabIndex = i },
                        text = {
                            Text(
                                when (t) {
                                    ViewTarget.All -> stringResource(R.string.target_all)
                                    ViewTarget.Mine -> stringResource(R.string.target_mine)
                                    is ViewTarget.OfCategory -> state.categories[t.categoryId]?.name.orEmpty()
                                },
                                maxLines = 1,
                            )
                        },
                    )
                }
            }
            val rows = Ordering.rows(state, target, mode, today, now, collator)
            TodoList(
                rows = rows,
                state = state,
                today = today,
                showCategory = target !is ViewTarget.OfCategory,
                dragEnabled = mode == SortMode.MANUAL,
                onToggleDone = vm::toggleDone,
                onToggleImportant = vm::toggleImportant,
                onOpen = { editingId = it },
                onMoved = vm::move,
            )
        }
    }

    if (adding) {
        AddTodoSheet(
            state = state,
            initialCategoryId = (target as? ViewTarget.OfCategory)?.categoryId,
            initialAssigneeUid = if (target == ViewTarget.Mine) state.uid else null,
            today = today,
            onAdd = vm::add,
            onDismiss = { adding = false },
        )
    }
    val editing = editingId?.let { state.todos[it] }
    if (editing != null) {
        EditTodoSheet(
            state = state,
            todo = editing,
            today = today,
            onSave = { vm.edit(editing.id, it) },
            onDelete = { vm.delete(editing.id) },
            onDismiss = { editingId = null },
        )
    } else if (editingId != null) {
        editingId = null
    }
}

/**
 * 一覧本体。手動順のときだけ長押しドラッグで並べ替えられ、同じグループ（期限切れ・重要・その他）の中だけで動く。
 */
@Composable
private fun TodoList(
    rows: List<TodoRow>,
    state: LocalState,
    today: LocalDate,
    showCategory: Boolean,
    dragEnabled: Boolean,
    onToggleDone: (String) -> Unit,
    onToggleImportant: (String) -> Unit,
    onOpen: (String) -> Unit,
    onMoved: (id: String, prevId: String?, nextId: String?) -> Unit,
) {
    // ドラッグ中は手元の並びを動かし、離したときに order を保存する
    var dragging by remember { mutableStateOf<List<TodoRow>?>(null) }
    val shown = dragging ?: rows
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val cur = dragging ?: return@rememberReorderableLazyListState
        val a = cur.getOrNull(from.index) ?: return@rememberReorderableLazyListState
        val b = cur.getOrNull(to.index) ?: return@rememberReorderableLazyListState
        if (a.group != b.group || a.group == TodoGroup.DONE) return@rememberReorderableLazyListState
        dragging = cur.toMutableList().apply { add(to.index, removeAt(from.index)) }
    }

    if (shown.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.empty_list), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 88.dp), modifier = Modifier.fillMaxSize()) {
        items(shown, key = { it.todo.id }) { row ->
            val canDrag = dragEnabled && row.group != TodoGroup.DONE
            ReorderableItem(reorderState, key = row.todo.id, enabled = canDrag) { isDragging ->
                Surface(tonalElevation = if (isDragging) 4.dp else 0.dp) {
                    TodoRowView(
                        todo = row.todo,
                        state = state,
                        today = today,
                        showCategory = showCategory,
                        onToggleDone = { onToggleDone(row.todo.id) },
                        onToggleImportant = { onToggleImportant(row.todo.id) },
                        onClick = { onOpen(row.todo.id) },
                        modifier = Modifier.longPressDraggableHandle(
                            enabled = canDrag,
                            onDragStarted = { dragging = rows },
                            onDragStopped = {
                                val list = dragging
                                dragging = null
                                if (list != null) {
                                    val i = list.indexOfFirst { it.todo.id == row.todo.id }
                                    val before = rows.indexOfFirst { it.todo.id == row.todo.id }
                                    if (i >= 0 && i != before) {
                                        val group = list[i].group
                                        val prev = list.getOrNull(i - 1)?.takeIf { it.group == group }?.todo?.id
                                        val next = list.getOrNull(i + 1)?.takeIf { it.group == group }?.todo?.id
                                        onMoved(row.todo.id, prev, next)
                                    }
                                }
                            },
                        ),
                    )
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun SortMenu(mode: SortMode, onSelect: (SortMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_sort), contentDescription = stringResource(R.string.sort))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((m, label) in listOf(
                SortMode.MANUAL to R.string.sort_manual,
                SortMode.TITLE_ASC to R.string.sort_title_asc,
                SortMode.TITLE_DESC to R.string.sort_title_desc,
            )) {
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    trailingIcon = { if (m == mode) Icon(painterResource(R.drawable.ic_check), contentDescription = null) },
                    onClick = {
                        onSelect(m)
                        open = false
                    },
                )
            }
        }
    }
}

/** 取得中はボタンを回転表示にして押せなくする（設計書4章） */
@Composable
fun RefreshButton(refreshing: Boolean, onClick: () -> Unit) {
    val angle = if (refreshing) {
        val t = rememberInfiniteTransition(label = "refresh")
        t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle").value
    } else {
        0f
    }
    IconButton(onClick = onClick, enabled = !refreshing) {
        Icon(painterResource(R.drawable.ic_refresh), contentDescription = stringResource(R.string.refresh), modifier = Modifier.rotate(angle))
    }
}

@Composable
private fun OverflowMenu(onOpenHistory: () -> Unit, onOpenSettings: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.history)) }, onClick = {
                open = false
                onOpenHistory()
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.settings)) }, onClick = {
                open = false
                onOpenSettings()
            })
        }
    }
}
