package jp.yoh.android.familytodo.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.google.firebase.firestore.DocumentSnapshot
import java.time.LocalDate
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.TodoEdit
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.UndoWindow
import jp.yoh.android.familytodo.data.changesFrom
import jp.yoh.android.familytodo.data.withChanges
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 履歴の読み込んだ分と、チェックを外してまだ確定していない TODO。画面を回転しても続きから見られるよう、ViewModel が持つ */
class HistoryPager(
    private val scope: CoroutineScope,
    private val load: suspend (after: DocumentSnapshot?) -> Pair<List<TodoItem>, DocumentSnapshot?>,
    /** 未完了に戻すことが確定した */
    private val onUndone: (TodoItem) -> Unit,
    private val wait: suspend (millis: Long) -> Unit = { delay(it) },
    private val now: () -> Long = System::currentTimeMillis,
) {
    val items = mutableStateListOf<TodoItem>()
    private var cursor: DocumentSnapshot? = null
    var hasMore by mutableStateOf(true)
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    /** 進行中の「続き」の読み込み。読み直すときは取りやめる */
    private var loadJob: Job? = null

    /** チェックを外して、猶予期間が過ぎるのを待っている TODO */
    private val undoing = mutableStateMapOf<String, Undoing>()

    private class Undoing(val todo: TodoItem, val window: UndoWindow, val job: Job)

    /**
     * 未完了に戻すか削除した TODO の、ID と元の完了日時。サーバーへ書き終わる前に読み直すと、まだ完了のまま届くので除く。
     * その後に完了し直したものは完了日時が変わるので、除かれない
     */
    private val removed = mutableSetOf<Pair<String, Long?>>()

    fun isUndoing(id: String): Boolean = id in undoing

    /** 付け直して取りやめられる間。チェックを外していなければ null */
    fun undoWindow(id: String): UndoWindow? = undoing[id]?.window

    /**
     * チェックを外す・付け直す（設計書6章）。猶予期間が過ぎるまでは何も書かない。
     * 完了し直すと完了日時が変わるので、付け直したときに元のまま残すため
     */
    fun toggle(todo: TodoItem, graceSeconds: Int) {
        val waiting = undoing.remove(todo.id)
        when {
            waiting != null -> waiting.job.cancel()
            graceSeconds <= 0 -> confirm(todo)
            else -> undoing[todo.id] = Undoing(
                todo,
                UndoWindow(now() + graceSeconds * 1000L, graceSeconds * 1000L),
                scope.launch {
                    wait(graceSeconds * 1000L)
                    undoing.remove(todo.id)
                    confirm(todo)
                },
            )
        }
    }

    /** 猶予期間を待たずに確定する（履歴画面を離れたとき） */
    fun confirmAll() {
        val waiting = undoing.values.toList()
        undoing.clear()
        waiting.forEach { it.job.cancel() }
        waiting.forEach { confirm(it.todo) }
    }

    private fun confirm(todo: TodoItem) {
        remove(todo)
        onUndone(todo)
    }

    /** 行を除き、読み直しても出し直さない */
    fun remove(todo: TodoItem) {
        removed += todo.id to todo.doneAt
        items.removeAll { it.id == todo.id }
    }

    /** 編集シートの変更を行に反映し、変えたあとの内容を返す（設計書6章）。読み直しはせず、書き込みは呼び出し側で行う */
    fun edit(todo: TodoItem, edit: TodoEdit): TodoItem {
        val changes = edit.changesFrom(todo)
        if (changes.isEmpty()) return todo
        val edited = todo.withChanges(changes, now())
        val at = items.indexOfFirst { it.id == todo.id }
        when {
            !edited.done -> remove(todo)
            at >= 0 -> items[at] = edited
            // シートを開いたままホームに戻ると、その時点で保存する。そのとき未完了に戻したものを、完了し直した
            !todo.done -> items.add(0, edited)
        }
        return edited
    }

    fun loadMore() {
        if (loading || !hasMore) return
        loading = true
        loadJob = scope.launch {
            try {
                read(cursor)
            } catch (e: CancellationException) {
                throw e // refresh() が引き継ぐので、読み込み中のままにする
            } catch (e: Exception) {
                failed = true
            }
            loading = false
        }
    }

    /**
     * 最新のものから読み直す（更新ボタン。設計書4章）。読めなければ例外を投げ、前の内容を残す。
     * 猶予期間の途中のものは確定してから読む。読み直した中に行が無いと、取り消せなくなるため
     */
    suspend fun refresh() {
        confirmAll()
        loading = true
        loadJob?.cancelAndJoin()
        try {
            read(after = null)
        } finally {
            loading = false
        }
    }

    /** after の続きを読んで足す。null なら最新のものから読み、読めたところで入れ替える */
    private suspend fun read(after: DocumentSnapshot?) {
        val (page, last) = load(after)
        if (after == null) items.clear()
        items.addAll(page.filter { t -> (t.id to t.doneAt) !in removed && items.none { it.id == t.id } })
        cursor = last
        hasMore = last != null
        failed = false
    }
}

/** 未完了に戻した行が薄れて消える長さと、下の行が詰まる長さ */
private const val FADE_OUT_MS = 200
private const val CLOSE_UP_MS = 300

/** 編集シートで開いている TODO。開いていなければ空 */
private val EditingSaver = Saver<TodoItem?, String>(
    save = { t -> t?.let { with(TodoItemSaver) { save(it) } }.orEmpty() },
    restore = { s -> s.takeIf { it.isNotEmpty() }?.let(TodoItemSaver::restore) },
)

/** 履歴（設計書3章）。完了済を新しい順に20件ずつ、完了日を付けて出す。チェックを外すと未完了に戻し、行のタップで編集シートを開く（6章） */
@Composable
fun HistoryScreen(
    pager: HistoryPager,
    state: LocalState,
    refreshing: Boolean,
    snackbar: SnackbarHostState,
    onRefresh: () -> Unit,
    onEdit: (TodoItem, TodoEdit) -> Unit,
    onDelete: (TodoItem) -> Unit,
    onBack: () -> Unit,
) {
    val today = LocalDate.now()
    var editing by rememberSaveable(stateSaver = EditingSaver) { mutableStateOf(null) }
    // 回転で作り直されたときは、読み込んだ分をそのまま出す
    LaunchedEffect(pager) { if (pager.items.isEmpty()) pager.loadMore() }

    // 履歴画面を離れたら、猶予期間の途中でも確定する。画面の回転では確定しない
    val activity = LocalActivity.current
    fun confirmOnLeave() {
        if (activity?.isChangingConfigurations != true) pager.confirmAll()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { confirmOnLeave() }
    DisposableEffect(pager) { onDispose { confirmOnLeave() } }

    BackScaffold(stringResource(R.string.history), onBack, snackbar, actions = { RefreshButton(refreshing, onRefresh) }) { mod ->
        LazyColumn(mod.fillMaxSize()) {
            items(pager.items, key = { it.id }) { t ->
                // 未完了に戻した行は、その場で薄れて消え、そのあと下の行が詰まる（設計書6章）
                val animated = Modifier.animateItem(
                    placementSpec = tween(CLOSE_UP_MS, delayMillis = FADE_OUT_MS),
                    fadeOutSpec = tween(FADE_OUT_MS),
                )
                val doneDay = t.doneAt?.let { stringResource(R.string.history_done_at, formatDoneDay(it, today, state.settings.relativeDays)) }
                // カテゴリ名が長くて省略されても完了日は見えるよう、完了日を先に出す
                TodoRowFrame(
                    t.copy(done = !pager.isUndoing(t.id)), state, today,
                    subtitle = listOfNotNull(doneDay, state.categories[t.categoryId]?.name).joinToString(" · "),
                    onToggleDone = { pager.toggle(t, state.settings.graceSeconds) },
                    modifier = animated.clickable(enabled = !pager.isUndoing(t.id)) { editing = t },
                    undoDone = pager.undoWindow(t.id),
                ) {
                    // 重要は表示だけで、ここでは変えられない。位置は一覧の星のボタンに合わせる
                    StarIcon(t.important, if (t.important) stringResource(R.string.important) else null, Modifier.padding(horizontal = 12.dp))
                }
                HorizontalDivider(animated)
            }
            item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    when {
                        pager.loading -> CircularProgressIndicator()
                        pager.failed -> TextButton(onClick = pager::loadMore) { Text(stringResource(R.string.history_load_failed)) }
                        pager.hasMore -> {
                            TextButton(onClick = pager::loadMore) { Text(stringResource(R.string.history_more)) }
                            // 末尾まで来たら続きを読む
                            LaunchedEffect(pager.items.size) { pager.loadMore() }
                        }
                        pager.items.isEmpty() -> Text(stringResource(R.string.history_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    editing?.let { t ->
        EditTodoSheet(
            state = state,
            todo = t,
            today = today,
            onSave = { edit ->
                onEdit(t, edit)
                editing = pager.edit(t, edit)
            },
            onDelete = {
                onDelete(t)
                pager.remove(t)
            },
            onDismiss = { editing = null },
        )
    }
}
