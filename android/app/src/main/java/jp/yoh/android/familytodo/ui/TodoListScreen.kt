package jp.yoh.android.familytodo.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabPosition
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import java.time.LocalDate
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.SortMode
import jp.yoh.android.familytodo.data.TodoGroup
import jp.yoh.android.familytodo.data.TodoRow
import jp.yoh.android.familytodo.data.ViewTarget
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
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

/** 画面の回転などで作り直されても、選んだタブを保つ */
val ViewTargetSaver = Saver<ViewTarget, String>(
    save = { Json.encodeToString(ViewTarget.serializer(), it) },
    restore = { Json.decodeFromString(ViewTarget.serializer(), it) },
)

/**
 * TODO 一覧画面（設計書4章）。上部のタブで「自分の担当」「重要」「各カテゴリ」を選ぶ。
 * 選んだタブ [selected] は位置ではなく対象で受け取る。家族がカテゴリを並べ替えても、見ているタブが変わらないように。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodoListScreen(
    vm: AppViewModel,
    state: LocalState,
    refreshing: Boolean,
    snackbar: SnackbarHostState,
    selected: ViewTarget,
    onSelect: (ViewTarget) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val today = LocalDate.now()
    val now = rememberNow(state)
    val collator = remember { Ordering.titleComparator() }
    val targets = state.viewTargets
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reorderNeedsManual = stringResource(R.string.reorder_needs_manual)
    val switchToManual = stringResource(R.string.switch_to_manual)
    val overdueSortedByDate = stringResource(R.string.overdue_sorted_by_date)
    val fromWidget = vm.openedFromWidget
    LaunchedEffect(fromWidget) {
        if (fromWidget != null) {
            onSelect(state.settings.widgetTarget(fromWidget))
            vm.openedFromWidget = null
        }
    }
    val target = state.shownTarget(selected)
    val pagerState = rememberTargetPager(targets, target, onSelect)
    // 行を持ち上げているあいだは、別の指でもタブを切り替えさせない
    var reordering by remember { mutableStateOf(false) }

    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    SortMenu(state.settings.sortMode(target)) { vm.setSortMode(target, it) }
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
        Column(Modifier.padding(padding).fillMaxSize()) {
            PrimaryScrollableTabRow(
                selectedTabIndex = targets.indexOf(target),
                edgePadding = 8.dp,
                minTabWidth = 0.dp,
                indicator = {
                    TabRowDefaults.PrimaryIndicator(
                        Modifier.tabIndicatorLayout { measurable, constraints, tabs -> followPager(pagerState, targets.indexOf(target), measurable, constraints, tabs) },
                        width = Dp.Unspecified,
                    )
                },
            ) {
                for (t in targets) {
                    Tab(
                        selected = t == target,
                        onClick = { onSelect(t) },
                    ) {
                        // text スロットは左右16dpずつ取って隙間が広いので、content で10dpにする
                        Text(
                            targetName(context, state, t),
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
                        )
                    }
                }
            }
            HorizontalPager(
                state = pagerState,
                // 家族がカテゴリを並べ替えても同じタブを出し続け、スクロール位置もタブごとに覚える。保存できるよう文字列にする
                key = { page -> targets.getOrNull(page)?.let { Json.encodeToString(ViewTarget.serializer(), it) } ?: page },
                userScrollEnabled = !reordering,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val pageTarget = targets.getOrNull(page) ?: return@HorizontalPager
                val rows = Ordering.rows(state, pageTarget, today, now, collator)
                TodoList(
                    rows = rows,
                    state = state,
                    today = today,
                    showCategory = pageTarget !is ViewTarget.OfCategory,
                    dragEnabled = state.settings.sortMode(pageTarget) == SortMode.MANUAL,
                    onToggleDone = vm::toggleDone,
                    onToggleImportant = vm::toggleImportant,
                    onOpen = { if (!reordering) editingId = it }, // 持ち上げているあいだに別の指でなぞっても、開かない
                    onMoved = vm::move,
                    onReordering = { reordering = it },
                    onDragRefused = { group ->
                        scope.launch {
                            snackbar.currentSnackbarData?.dismiss() // 続けて長押ししても、たまらないように
                            if (group == TodoGroup.OVERDUE) {
                                // 手動順にしても動かせないので、切り替えは勧めない
                                snackbar.showSnackbar(overdueSortedByDate)
                                return@launch
                            }
                            val result = snackbar.showSnackbar(
                                reorderNeedsManual,
                                actionLabel = switchToManual,
                                duration = SnackbarDuration.Long,
                            )
                            // 案内が出ているあいだに別のタブへ移っても、長押ししたタブを切り替える
                            if (result == SnackbarResult.ActionPerformed) vm.setSortMode(pageTarget, SortMode.MANUAL)
                        }
                    },
                )
            }
        }
    }

    if (adding) {
        AddTodoSheet(
            state = state,
            target = target,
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
 * 一覧の左右のスワイプの状態（設計書4章）。選んだタブ [target] と、出しているページを合わせる。
 * スワイプで移ったときは [onSelect] を呼び、タブを押すなどして [target] が変わったときは、そのページまで動かす。
 */
@Composable
private fun rememberTargetPager(targets: List<ViewTarget>, target: ViewTarget, onSelect: (ViewTarget) -> Unit): PagerState {
    val pagerState = rememberPagerState(initialPage = targets.indexOf(target)) { targets.size }
    val currentTargets by rememberUpdatedState(targets)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val sync = remember { PagerSync() }
    LaunchedEffect(pagerState) {
        launch {
            pagerState.interactionSource.interactions.collect { if (it is DragInteraction.Start) sync.swiping = true }
        }
        var wasScrolling = false
        snapshotFlow { pagerState.isScrollInProgress to pagerState.targetPage }.collect { (scrolling, page) ->
            // 止まっているあいだにページの番号が変わるのは、カテゴリの並べ替えや削除なので、選んだことにしない
            if (sync.swiping && (scrolling || wasScrolling)) {
                currentTargets.getOrNull(page)?.let {
                    sync.swipedTo = it
                    currentOnSelect(it)
                }
            }
            wasScrolling = scrolling
        }
    }
    LaunchedEffect(target) {
        if (target == sync.swipedTo) return@LaunchedEffect // スワイプで選ばれた。ページはもう動いている
        sync.swipedTo = null
        sync.swiping = false
        val page = currentTargets.indexOf(target)
        if (page != pagerState.targetPage || pagerState.isScrollInProgress) pagerState.animateScrollToPage(page)
    }
    return pagerState
}

/** タブの選択が、スワイプによるものかを見分けるための控え（描画には使わない） */
private class PagerSync {
    /** 最後の動きが指によるものか。離してからページが動き出すまでに一瞬止まるので、止まっても戻さない */
    var swiping = false

    /** 最後にスワイプで選んだ対象。ほかの方法で選び直したら null */
    var swipedTo: ViewTarget? = null
}

/**
 * タブの下線を、ページの動きに合わせて隣のタブとの間に置く。
 * TabRow は、返した幅の下線が選んだタブ [selected] の中央に来るよう、あとから右へずらす。その分は先に引いておく
 */
private fun MeasureScope.followPager(
    pagerState: PagerState,
    selected: Int,
    measurable: Measurable,
    constraints: Constraints,
    tabs: List<TabPosition>,
): MeasureResult {
    if (tabs.isEmpty()) return layout(0, 0) {}
    val at = (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, tabs.lastIndex.toFloat())
    val from = tabs[at.toInt()]
    val to = tabs[(at.toInt() + 1).coerceAtMost(tabs.lastIndex)]
    val fraction = at - at.toInt()
    val width = lerp(from.contentWidth, to.contentWidth, fraction)
    val center = lerp(from.left + from.width / 2, to.left + to.width / 2, fraction)
    val line = measurable.measure(Constraints(minWidth = width.roundToPx(), maxWidth = width.roundToPx(), maxHeight = constraints.maxHeight))
    val shifted = tabs.getOrNull(selected)?.let { ((it.width.roundToPx() - line.width) / 2).coerceAtLeast(0) } ?: 0
    return layout(line.width, line.height) {
        line.place((center - width / 2).roundToPx() - shifted, 0)
    }
}

/**
 * 一覧本体。手動順のときだけ長押しドラッグで並べ替えられ、「重要」と「その他」のそれぞれの中だけで動く。
 * 動かせない未完了の行（期限切れと、手動順でないときの全部）の長押しでは [onDragRefused] を呼ぶ（設計書4章）。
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
    onReordering: (Boolean) -> Unit,
    onDragRefused: (TodoGroup) -> Unit,
) {
    // ドラッグ中は手元の並びを動かし、離したときに order を保存する
    var dragging by remember { mutableStateOf<List<TodoRow>?>(null) }
    val shown = dragging ?: rows
    // 離したあと、保存した順番が rows に届くまでは手元の並びを出し続ける（すぐ捨てると、一瞬だけ元の並びに戻って見える）。
    // 値は離したときの rows。保存に失敗して届かないときは、時間で打ち切る
    var droppedOn by remember { mutableStateOf<List<TodoRow>?>(null) }
    LaunchedEffect(rows, droppedOn) {
        if (droppedOn == null) return@LaunchedEffect
        if (rows == droppedOn) delay(DROP_TIMEOUT_MS)
        dragging = null
        droppedOn = null
    }
    // longPressDraggableHandle は、渡した処理が変わっても前のものを使い続けることがある（同じ行を続けて動かしたときなど）。
    // 古い並びをもとに動かさないよう、処理の中ではいまの値を読む
    val currentRows by rememberUpdatedState(rows)
    val currentOnMoved by rememberUpdatedState(onMoved)
    // 持ち上げている行のグループ。ほかのグループの行は、動かせる先でないので薄くする
    var draggedGroup by remember { mutableStateOf<TodoGroup?>(null) }
    // 持ち上げたまま一覧ごと消えたときも、止めたスワイプを戻す
    val currentOnReordering by rememberUpdatedState(onReordering)
    DisposableEffect(Unit) { onDispose { currentOnReordering(false) } }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        val cur = dragging ?: return@rememberReorderableLazyListState
        val a = cur.getOrNull(from.index) ?: return@rememberReorderableLazyListState
        val b = cur.getOrNull(to.index) ?: return@rememberReorderableLazyListState
        if (a.group != b.group || !a.group.reorderable) return@rememberReorderableLazyListState
        dragging = cur.toMutableList().apply { add(to.index, removeAt(from.index)) }
    }

    // 行が別のグループへ移ったときに、画面が行に付いていかないようにする（設計書6章）。
    // 新しい並びで配置される前に伝える必要があるので、SideEffect で行う
    val lastShown = remember { arrayOf(shown) }
    SideEffect {
        val old = lastShown[0]
        if (old === shown) return@SideEffect
        lastShown[0] = shown
        if (dragging != null) return@SideEffect
        val first = listState.firstVisibleItemIndex
        val offset = listState.firstVisibleItemScrollOffset
        anchorAfterMove(old, shown, first, atTop = first == 0 && offset == 0)?.let { listState.requestScrollToItem(it, offset) }
    }
    // 猶予期間が過ぎた行は、行き先を目で追えるようゆっくり動かす。ドラッグ中によける行は、指に遅れないよう速いままにする
    val placement = if (dragging == null) tween<IntOffset>(MOVE_MS) else DRAG_PLACEMENT

    if (shown.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.empty_list), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 88.dp), modifier = Modifier.fillMaxSize()) {
        items(shown, key = { it.todo.id }) { row ->
            val canDrag = dragEnabled && row.group.reorderable
            ReorderableItem(
                reorderState,
                key = row.todo.id,
                enabled = canDrag,
                animateItemModifier = Modifier.animateItem(placementSpec = placement),
            ) { isDragging ->
                val lift by animateFloatAsState(if (isDragging) 1f else 0f, label = "lift")
                // 完了済の行はもともと薄いので、重ねて薄くなりすぎないよう、その分を割り引く
                val dimmed = if (row.todo.done) DIMMED_ALPHA / DONE_ALPHA else DIMMED_ALPHA
                val alpha by animateFloatAsState(if (draggedGroup.let { it == null || it == row.group }) 1f else dimmed, label = "alpha")
                Surface(
                    tonalElevation = LIFTED_ELEVATION * lift,
                    shadowElevation = LIFTED_ELEVATION * lift,
                    modifier = Modifier.graphicsLayer {
                        val scale = 1f + (LIFTED_SCALE - 1f) * lift
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    },
                ) {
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
                            onDragStarted = {
                                val start = dragging ?: currentRows
                                currentOnReordering(true)
                                droppedOn = null
                                dragging = start
                                draggedGroup = start.firstOrNull { it.todo.id == row.todo.id }?.group
                            },
                            onDragStopped = {
                                currentOnReordering(false)
                                val list = dragging
                                draggedGroup = null
                                if (list != null) {
                                    val i = list.indexOfFirst { it.todo.id == row.todo.id }
                                    val before = currentRows.indexOfFirst { it.todo.id == row.todo.id }
                                    if (i >= 0 && i != before) {
                                        val group = list[i].group
                                        val prev = list.getOrNull(i - 1)?.takeIf { it.group == group }?.todo?.id
                                        val next = list.getOrNull(i + 1)?.takeIf { it.group == group }?.todo?.id
                                        droppedOn = currentRows
                                        currentOnMoved(row.todo.id, prev, next)
                                    } else {
                                        dragging = null
                                    }
                                }
                            },
                        ),
                        onLongClick = { onDragRefused(row.group) }.takeIf { !canDrag && row.group != TodoGroup.DONE },
                    )
                }
            }
            HorizontalDivider(Modifier.animateItem(placementSpec = placement))
        }
    }
}

/** 持ち上げた行の見え方と、動かせる先でない行の濃さ */
private val LIFTED_ELEVATION = 8.dp
private const val LIFTED_SCALE = 1.03f
private const val DIMMED_ALPHA = 0.3f

/** 行が別の位置へ移るときの長さ（設計書6章） */
private const val MOVE_MS = 500

/** ドラッグ中によける行の動き（animateItem の既定と同じ） */
private val DRAG_PLACEMENT = spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset.VisibilityThreshold)

/** 離したあと、保存した順番が届くのを待つ上限 */
private const val DROP_TIMEOUT_MS = 1_000L

private val SortMode.label: Int
    @StringRes get() = when (this) {
        SortMode.MANUAL -> R.string.sort_manual
        SortMode.TITLE_ASC -> R.string.sort_title_asc
        SortMode.TITLE_DESC -> R.string.sort_title_desc
    }

private val SortMode.icon: Int
    @DrawableRes get() = when (this) {
        SortMode.MANUAL -> R.drawable.ic_sort_manual
        SortMode.TITLE_ASC -> R.drawable.ic_sort_title_asc
        SortMode.TITLE_DESC -> R.drawable.ic_sort_title_desc
    }

/** 並べ方のメニュー。ボタンのアイコンで、表示中のタブの並べ方 [mode] を示す（設計書4章） */
@Composable
private fun SortMenu(mode: SortMode, onSelect: (SortMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(mode.icon), contentDescription = stringResource(R.string.sort, stringResource(mode.label)))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (m in SortMode.entries) {
                DropdownMenuItem(
                    text = { Text(stringResource(m.label)) },
                    leadingIcon = { Icon(painterResource(m.icon), contentDescription = null) },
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
