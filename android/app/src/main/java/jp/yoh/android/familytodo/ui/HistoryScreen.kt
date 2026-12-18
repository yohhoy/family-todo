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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.launch

/** 履歴（設計書3章）。完了済みを新しい順に20件ずつ、完了者と完了日時を出す */
@Composable
fun HistoryScreen(vm: AppViewModel, state: LocalState, onBack: () -> Unit) {
    val items = remember { mutableStateListOf<TodoItem>() }
    var cursor by remember { mutableStateOf<DocumentSnapshot?>(null) }
    var hasMore by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val today = LocalDate.now()

    fun loadMore() {
        if (loading || !hasMore) return
        loading = true
        scope.launch {
            try {
                val (page, last) = vm.loadHistory(cursor)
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
    LaunchedEffect(Unit) { loadMore() }

    BackScaffold(stringResource(R.string.history), onBack) { mod ->
        LazyColumn(mod.fillMaxSize()) {
            items(items, key = { it.id }) { t ->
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
                        loading -> CircularProgressIndicator()
                        failed -> TextButton(onClick = ::loadMore) { Text(stringResource(R.string.history_load_failed)) }
                        hasMore -> {
                            TextButton(onClick = ::loadMore) { Text(stringResource(R.string.history_more)) }
                            // 末尾まで来たら続きを読む
                            LaunchedEffect(items.size) { loadMore() }
                        }
                        items.isEmpty() -> Text(stringResource(R.string.history_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
