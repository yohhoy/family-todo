package jp.yoh.android.familytodo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.data.NewTodo
import jp.yoh.android.familytodo.data.TodoEdit
import jp.yoh.android.familytodo.data.TodoItem

/** 上限を超える入力は受け付けない（残りの文字数を表示、設計書3章） */
fun String.limit(max: Int): String = if (length <= max) this else take(max)

/** 途中の高さで止めず、開くと全体を出すシート */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberFullSheetState(): SheetState =
    rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))

@Composable
private fun Remaining(text: String, max: Int) {
    Text(stringResource(R.string.remaining_chars, max - text.length))
}

/**
 * 追加シート（設計書6章）。タイトル欄にカーソルとキーボードを出し、キーボードの完了か「追加」で登録して閉じる。
 * タイトル欄の下に、カテゴリ・割当者・期限日の3つのチップを並べる。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTodoSheet(
    state: LocalState,
    initialCategoryId: String?,
    initialAssigneeUid: String?,
    today: LocalDate,
    onAdd: (NewTodo) -> Unit,
    onDismiss: () -> Unit,
) {
    val selectable = state.selectableCategories
    val defaultCategory = listOf(initialCategoryId, state.settings.lastCategoryId)
        .firstOrNull { id -> selectable.any { it.id == id } } ?: selectable.firstOrNull()?.id
    var title by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableStateOf(defaultCategory) }
    var assignee by rememberSaveable { mutableStateOf(initialAssigneeUid) }
    var due by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }

    fun submit() {
        val c = categoryId ?: return
        if (title.isBlank()) return
        onAdd(NewTodo(title.trim(), c, assignee, due))
        onDismiss() // 1件ごとに閉じる
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).imePadding()) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.limit(Limits.TITLE) },
                label = { Text(stringResource(R.string.title_hint)) },
                singleLine = true,
                supportingText = { Remaining(title, Limits.TITLE) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CategoryChip(state, categoryId) { categoryId = it }
                AssigneeChip(state, assignee) { assignee = it }
                DueChip(due, today) { due = it }
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = ::submit, enabled = title.isNotBlank() && categoryId != null, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.add))
            }
        }
    }
}

/**
 * 編集シート（設計書3章）。保存ボタンは置かず、シートを閉じると変更を自動で保存する。下部に「削除」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditTodoSheet(
    state: LocalState,
    todo: TodoItem,
    today: LocalDate,
    onSave: (TodoEdit) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var title by rememberSaveable(todo.id) { mutableStateOf(todo.title) }
    var note by rememberSaveable(todo.id) { mutableStateOf(todo.note) }
    var categoryId by rememberSaveable(todo.id) { mutableStateOf<String?>(todo.categoryId) }
    var assignee by rememberSaveable(todo.id) { mutableStateOf(todo.assigneeUid) }
    var due by rememberSaveable(todo.id) { mutableStateOf(todo.dueDate) }
    var important by rememberSaveable(todo.id) { mutableStateOf(todo.important) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun saveAndClose() {
        onSave(
            TodoEdit(
                title = title.trim().takeIf { it.isNotEmpty() && it != todo.title },
                note = note.takeIf { it != todo.note },
                categoryId = categoryId?.takeIf { it != todo.categoryId },
                assigneeUid = assignee?.takeIf { it != todo.assigneeUid },
                clearAssignee = assignee == null && todo.assigneeUid != null,
                dueDate = due?.takeIf { it != todo.dueDate },
                clearDueDate = due == null && todo.dueDate != null,
                important = important.takeIf { it != todo.important },
            ),
        )
        onDismiss()
    }

    ModalBottomSheet(onDismissRequest = ::saveAndClose, sheetState = rememberFullSheetState()) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).imePadding()) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.limit(Limits.TITLE) },
                label = { Text(stringResource(R.string.title_hint)) },
                singleLine = true,
                supportingText = { Remaining(title, Limits.TITLE) },
                isError = title.isBlank(),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.limit(Limits.NOTE) },
                label = { Text(stringResource(R.string.note_hint)) },
                minLines = 2,
                maxLines = 6,
                supportingText = { Remaining(note, Limits.NOTE) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CategoryChip(state, categoryId) { categoryId = it }
                AssigneeChip(state, assignee) { assignee = it }
                DueChip(due, today) { due = it }
                FilterChip(
                    selected = important,
                    onClick = { important = !important },
                    label = { Text(stringResource(R.string.important)) },
                    leadingIcon = {
                        Icon(painterResource(if (important) R.drawable.ic_star else R.drawable.ic_star_border), contentDescription = null)
                    },
                )
            }
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = { confirmDelete = true }) {
                Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 4.dp))
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(stringResource(R.string.delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                    onDismiss()
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** カテゴリの選択。削除中のカテゴリは選択肢から除く（設計書15章） */
@Composable
fun CategoryChip(state: LocalState, selectedId: String?, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            label = { Text(state.categories[selectedId]?.name ?: stringResource(R.string.category), maxLines = 1) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (c in state.selectableCategories) {
                DropdownMenuItem(text = { Text(c.name) }, onClick = {
                    onSelect(c.id)
                    open = false
                })
            }
        }
    }
}

@Composable
fun AssigneeChip(state: LocalState, selectedUid: String?, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            label = { Text(state.memberName(selectedUid) ?: stringResource(R.string.assignee_none), maxLines = 1) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.assignee_none)) }, onClick = {
                onSelect(null)
                open = false
            })
            for (uid in state.memberUids) {
                DropdownMenuItem(text = { Text(state.memberNames[uid] ?: "?") }, onClick = {
                    onSelect(uid)
                    open = false
                })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DueChip(due: String?, today: LocalDate, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    AssistChip(
        onClick = { open = true },
        label = { Text(due?.let { formatDue(it, today) } ?: stringResource(R.string.due_none)) },
    )
    if (open) {
        // DatePicker は UTC の0時をミリ秒で扱う
        val initial = (due?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: today)
            .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val picker = rememberDatePickerState(initialSelectedDateMillis = initial)
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    picker.selectedDateMillis?.let { ms ->
                        onSelect(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString())
                    }
                    open = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        onSelect(null)
                        open = false
                    }) { Text(stringResource(R.string.clear)) }
                    TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) }
                }
            },
        ) { DatePicker(state = picker) }
    }
}
