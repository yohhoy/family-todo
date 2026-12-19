package jp.yoh.android.familytodo.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.google.firebase.firestore.DocumentSnapshot
import java.time.LocalDate
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.TodoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 履歴の読み込んだ分と、チェックを外してまだ確定していない TODO。画面を回転しても続きから見られるよう、ViewModel が持つ */
class HistoryPager(
    private val scope: CoroutineScope,
    private val load: suspend (after: DocumentSnapshot?) -> Pair<List<TodoItem>, DocumentSnapshot?>,
    /** 未完了に戻すことが確定した */
    private val onUndone: (TodoItem) -> Unit,
    private val wait: suspend (millis: Long) -> Unit = { delay(it) },
) {
    val items = mutableStateListOf<TodoItem>()
    private var cursor: DocumentSnapshot? = null
    var hasMore by mutableStateOf(true)
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    /** チェックを外して、猶予期間が過ぎるのを待っている TODO の ID */
    private val undoing = mutableStateMapOf<String, Job>()

    fun isUndoing(id: String): Boolean = id in undoing

    /**
     * チェックを外す・付け直す（設計書6章）。猶予期間が過ぎるまでは何も書かない。
     * 完了し直すと完了日時が変わるので、付け直したときに元のまま残すため
     */
    fun toggle(todo: TodoItem, graceSeconds: Int) {
        val waiting = undoing.remove(todo.id)
        when {
            waiting != null -> waiting.cancel()
            graceSeconds <= 0 -> confirm(todo)
            else -> undoing[todo.id] = scope.launch {
                wait(graceSeconds * 1000L)
                undoing.remove(todo.id)
                confirm(todo)
            }
        }
    }

    /** 猶予期間を待たずに確定する（履歴画面を離れたとき） */
    fun confirmAll() {
        val ids = undoing.keys.toSet()
        undoing.values.forEach { it.cancel() }
        undoing.clear()
        items.filter { it.id in ids }.forEach(::confirm)
    }

    private fun confirm(todo: TodoItem) {
        items.removeAll { it.id == todo.id }
        onUndone(todo)
    }

    fun loadMore() {
        if (loading || !hasMore) return
        loading = true
        scope.launch {
            try {
                val (page, last) = load(cursor)
                items.addAll(page.filter { t -> items.none { it.id == t.id } })
                cursor = last
                hasMore = last != null
                failed = false
            } catch (e: Exception) {
                failed = true
            } finally {
                loading = false
            }
        }
    }
}

/** 履歴（設計書3章）。完了済みを新しい順に20件ずつ、完了日時を付けて出す。チェックを外すと未完了に戻す（6章） */
@Composable
fun HistoryScreen(pager: HistoryPager, state: LocalState, onBack: () -> Unit) {
    val today = LocalDate.now()
    // 回転で作り直されたときは、読み込んだ分をそのまま出す
    LaunchedEffect(pager) { if (pager.items.isEmpty()) pager.loadMore() }

    // 履歴画面を離れたら、猶予期間の途中でも確定する。画面の回転では確定しない
    val activity = LocalActivity.current
    fun confirmOnLeave() {
        if (activity?.isChangingConfigurations != true) pager.confirmAll()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { confirmOnLeave() }
    DisposableEffect(pager) { onDispose { confirmOnLeave() } }

    BackScaffold(stringResource(R.string.history), onBack) { mod ->
        LazyColumn(mod.fillMaxSize()) {
            items(pager.items, key = { it.id }) { t ->
                val done = !pager.isUndoing(t.id)
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    DoneCheckbox(done) { pager.toggle(t, state.settings.graceSeconds) }
                    Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                        Text(t.title, style = MaterialTheme.typography.bodyLarge, textDecoration = if (done) TextDecoration.LineThrough else null)
                        val category = state.categories[t.categoryId]?.name
                        Text(
                            listOfNotNull(category, t.doneAt?.let { stringResource(R.string.history_done_at, formatMillis(it)) }).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        t.dueDate?.let {
                            Text(formatDue(it, today), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                HorizontalDivider()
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
}
