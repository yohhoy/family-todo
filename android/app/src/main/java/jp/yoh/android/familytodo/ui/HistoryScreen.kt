package jp.yoh.android.familytodo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.DocumentSnapshot
import java.time.LocalDate
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.TodoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 履歴の読み込んだ分。画面を回転しても続きから見られるよう、ViewModel が持つ */
class HistoryPager(
    private val scope: CoroutineScope,
    private val load: suspend (after: DocumentSnapshot?) -> Pair<List<TodoItem>, DocumentSnapshot?>,
) {
    val items = mutableStateListOf<TodoItem>()
    private var cursor: DocumentSnapshot? = null
    var hasMore by mutableStateOf(true)
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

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

/** 履歴（設計書3章）。完了済みを新しい順に20件ずつ、完了者と完了日時を出す */
@Composable
fun HistoryScreen(pager: HistoryPager, state: LocalState, onBack: () -> Unit) {
    val today = LocalDate.now()
    // 回転で作り直されたときは、読み込んだ分をそのまま出す
    LaunchedEffect(pager) { if (pager.items.isEmpty()) pager.loadMore() }

    BackScaffold(stringResource(R.string.history), onBack) { mod ->
        LazyColumn(mod.fillMaxSize()) {
            items(pager.items, key = { it.id }) { t ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(t.title, style = MaterialTheme.typography.bodyLarge, textDecoration = TextDecoration.LineThrough)
                    val who = state.memberName(t.doneBy) ?: LocalState.LEFT_MEMBER
                    val category = state.categories[t.categoryId]?.name
                    Text(
                        listOfNotNull(category, stringResource(R.string.history_done_by, who, t.doneAt?.let(::formatMillis) ?: "")).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    t.dueDate?.let {
                        Text(formatDue(it, today), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
