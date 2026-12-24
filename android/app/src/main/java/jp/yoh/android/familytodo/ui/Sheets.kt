package jp.yoh.android.familytodo.ui

import androidx.activity.compose.LocalActivity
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
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.NewTodo
import jp.yoh.android.familytodo.data.SharedText
import jp.yoh.android.familytodo.data.TodoEdit
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.data.changedSince
import jp.yoh.android.familytodo.data.changesFrom
import jp.yoh.android.familytodo.data.initialAssigneeUid
import jp.yoh.android.familytodo.data.initialCategoryId
import jp.yoh.android.familytodo.data.initialImportant
import jp.yoh.android.familytodo.data.limit
import jp.yoh.android.familytodo.data.withChanges
import kotlinx.serialization.json.Json

/** 途中の高さで止めず、開くと全体を出すシート */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberFullSheetState(): SheetState =
    rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))

/** シートの中身。横向きや大きな文字で入りきらないときは、キーボードの上でスクロールする */
@Composable
private fun Modifier.sheetContent(): Modifier =
    imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)

/** 入力欄の下に出す、残りの文字数 */
@Composable
fun RemainingChars(text: String, max: Int) {
    Text(stringResource(R.string.remaining_chars, max - text.length))
}

/** タイトル欄（追加シートと編集シート） */
@Composable
private fun TitleField(
    title: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    OutlinedTextField(
        value = title,
        onValueChange = { onChange(it.limit(Limits.TITLE)) },
        label = { Text(stringResource(R.string.title_hint)) },
        singleLine = true,
        supportingText = { RemainingChars(title, Limits.TITLE) },
        isError = isError,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        colors = hintColors(title),
        modifier = modifier.fillMaxWidth(),
    )
}

/** メモ欄（編集シートと、共有から開いた追加シート） */
@Composable
private fun NoteField(note: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = note,
        onValueChange = { onChange(it.limit(Limits.NOTE)) },
        label = { Text(stringResource(R.string.note_hint)) },
        minLines = 2,
        maxLines = 6,
        supportingText = { RemainingChars(note, Limits.NOTE) },
        colors = hintColors(note),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** タイトル欄の下に横に並べるチップ（はみ出したら横にスクロール） */
@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

/**
 * 追加シート（設計書6章）。タイトル欄にカーソルとキーボードを出し、キーボードの完了か「追加」で登録して閉じる。
 * タイトル欄の下に、カテゴリ・割当者・期限日の3つのチップを並べる。
 * 初期値は、開いた場所の表示対象 [target] に合わせる（共有から開いたときは null）。
 * 共有から開いたときは、共有された内容 [shared] を入れておき、メモ欄と重要マークも出す。ほかでは重要マークを選べない。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTodoSheet(
    state: LocalState,
    target: ViewTarget?,
    today: LocalDate,
    onAdd: (NewTodo) -> Unit,
    onDismiss: () -> Unit,
    shared: SharedText? = null,
) {
    var title by rememberSaveable { mutableStateOf(shared?.title.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(shared?.note.orEmpty()) }
    var categoryId by rememberSaveable { mutableStateOf(state.categoryIdForNew(target?.initialCategoryId)) }
    var assignee by rememberSaveable { mutableStateOf(target?.initialAssigneeUid(state.uid)) }
    var due by rememberSaveable { mutableStateOf<String?>(null) }
    var important by rememberSaveable { mutableStateOf(target?.initialImportant ?: false) }
    val focus = remember { FocusRequester() }

    fun submit() {
        val c = categoryId ?: return
        if (title.isBlank()) return
        onAdd(NewTodo(title.trim(), c, assignee, due, important, note))
        onDismiss() // 1件ごとに閉じる
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberFullSheetState()) {
        Column(Modifier.sheetContent()) {
            TitleField(
                title,
                onChange = { title = it },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.focusRequester(focus),
            )
            // 共有された内容が入っていれば、確かめてすぐ追加できるよう、キーボードで隠さない
            LaunchedEffect(Unit) { if (shared?.title.isNullOrEmpty()) focus.requestFocus() }
            if (shared != null) {
                NoteField(note, onChange = { note = it })
                if (shared.droppedUrl) Text(stringResource(R.string.share_url_dropped), color = MaterialTheme.colorScheme.error)
            }
            ChipRow {
                CategoryChip(state, categoryId) { categoryId = it }
                AssigneeChip(state, assignee) { assignee = it }
                DueChip(due, today, state.settings.relativeDays) { due = it }
                if (shared != null) ImportantChip(important, onToggle = { important = !important })
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = ::submit, enabled = title.isNotBlank() && categoryId != null, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.add))
            }
        }
    }
}

/** 画面の回転などで作り直されても、編集シートを開いたときの内容を保つ */
internal val TodoItemSaver = Saver<TodoItem, String>(
    save = { Json.encodeToString(TodoItem.serializer(), it) },
    restore = { Json.decodeFromString(TodoItem.serializer(), it) },
)

/**
 * 編集シート（設計書3章）。保存ボタンは置かず、シートを閉じるか離れると変更を自動で保存する。下部に「削除」。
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
    // 開いたときの内容。開いている間に家族の変更が届くと todo は変わるので、保存のときはこれと比べる
    var opened by rememberSaveable(todo.id, stateSaver = TodoItemSaver) { mutableStateOf(todo) }
    var title by rememberSaveable(todo.id) { mutableStateOf(todo.title) }
    var note by rememberSaveable(todo.id) { mutableStateOf(todo.note) }
    var categoryId by rememberSaveable(todo.id) { mutableStateOf<String?>(todo.categoryId) }
    var assignee by rememberSaveable(todo.id) { mutableStateOf(todo.assigneeUid) }
    var due by rememberSaveable(todo.id) { mutableStateOf(todo.dueDate) }
    var important by rememberSaveable(todo.id) { mutableStateOf(todo.important) }
    var done by rememberSaveable(todo.id) { mutableStateOf(todo.done) }
    var confirmDelete by remember { mutableStateOf(false) }

    var closed by remember { mutableStateOf(false) }

    fun save() {
        // シートで変えた項目だけを渡す
        val edit = TodoEdit(
            title = title,
            note = note,
            categoryId = categoryId,
            assigneeUid = assignee,
            clearAssignee = assignee == null,
            dueDate = due,
            clearDueDate = due == null,
            important = important,
            done = done,
        ).changedSince(opened)
        onSave(edit)
        // 離れて戻ったあとに閉じるときは、ここからの変更だけを保存する
        opened = opened.withChanges(edit.changesFrom(opened), opened.updatedAt)
    }

    fun close() {
        closed = true
        onDismiss()
    }

    fun saveAndClose() {
        save()
        close()
    }

    // ホームに戻るなどでシートを離れたら、閉じなくても保存する（設計書3章）。
    // ウィジェットから開いたシートは最近のアプリに出ず、戻れないため。画面の回転では保存しない
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (!closed && activity?.isChangingConfigurations != true) save()
    }

    ModalBottomSheet(onDismissRequest = ::saveAndClose, sheetState = rememberFullSheetState()) {
        Column(Modifier.sheetContent()) {
            Row {
                // 入力欄の枠の高さの中央に合わせる（枠の下に残りの文字数があるので、行の中央ではずれる）
                Box(Modifier.padding(top = 12.dp)) { DoneCheckbox(done, undo = null, onToggle = { done = !done }, iconSize = 30.dp) }
                TitleField(title, onChange = { title = it }, modifier = Modifier.weight(1f), isError = title.isBlank())
            }
            NoteField(note, onChange = { note = it })
            ChipRow {
                CategoryChip(state, categoryId) { categoryId = it }
                AssigneeChip(state, assignee) { assignee = it }
                DueChip(due, today, state.settings.relativeDays) { due = it }
                ImportantChip(important, onToggle = { important = !important })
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
                    close()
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

/** 重要マーク（編集シートと、共有から開いた追加シート） */
@Composable
private fun ImportantChip(important: Boolean, onToggle: () -> Unit) {
    FilterChip(
        selected = important,
        onClick = onToggle,
        label = { Text(stringResource(R.string.important)) },
        leadingIcon = {
            Icon(painterResource(if (important) R.drawable.ic_star else R.drawable.ic_star_border), contentDescription = null)
        },
    )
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
fun DueChip(due: String?, today: LocalDate, relativeDays: Boolean, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    AssistChip(
        onClick = { open = true },
        label = { Text(due?.let { formatDue(it, today, relativeDays) } ?: stringResource(R.string.due_none)) },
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
