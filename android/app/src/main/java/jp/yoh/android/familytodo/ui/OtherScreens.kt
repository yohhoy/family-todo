package jp.yoh.android.familytodo.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.google.firebase.firestore.DocumentSnapshot
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import jp.yoh.android.familytodo.BuildConfig
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.Invite
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.TodoItem
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val dateTime = DateTimeFormatter.ofPattern("M/d H:mm")

private fun formatMillis(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dateTime)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackScaffold(title: String, onBack: () -> Unit, snackbar: SnackbarHostState? = null, content: @Composable (Modifier) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
        snackbarHost = { snackbar?.let { SnackbarHost(it) } },
    ) { padding -> content(Modifier.padding(padding)) }
}

// ---------------------------------------------------------------------------
// ログイン・家族の作成と参加
// ---------------------------------------------------------------------------

@Composable
fun LoginScreen(vm: AppViewModel, snackbar: SnackbarHostState) {
    val activity = LocalActivity.current ?: return
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.sign_in_lead), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(24.dp))
            Button(onClick = { vm.signIn(activity) }) { Text(stringResource(R.string.sign_in_google)) }
            if (BuildConfig.USE_FIREBASE_EMULATORS) {
                // デバッグ版でエミュレータにつないでいるときだけ出す
                var email by rememberSaveable { mutableStateOf("parent@example.com") }
                Spacer(Modifier.height(32.dp))
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("エミュレータ用アカウント") }, singleLine = true)
                OutlinedButton(onClick = { vm.signInForEmulator(email.trim()) }) { Text("エミュレータでサインイン") }
            }
        }
    }
}

/** 家族の作成・参加（設計書3章）。ニックネームの初期値は Google アカウントの名前 */
@Composable
fun SetupScreen(vm: AppViewModel, state: LocalState, busy: Boolean, snackbar: SnackbarHostState) {
    var nickname by rememberSaveable { mutableStateOf((vm.googleDisplayName ?: "").limit(Limits.NICKNAME)) }
    var code by rememberSaveable { mutableStateOf("") }
    val nickOk = nickname.isNotBlank()
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineSmall)
            if (state.notMember) Text(stringResource(R.string.setup_not_member), color = MaterialTheme.colorScheme.error)
            OutlinedTextField(
                value = nickname,
                onValueChange = { nickname = it.limit(Limits.NICKNAME) },
                label = { Text(stringResource(R.string.setup_nickname)) },
                singleLine = true,
                supportingText = { Text(stringResource(R.string.remaining_chars, Limits.NICKNAME - nickname.length)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { vm.createFamily(nickname) }, enabled = nickOk && !busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.setup_create))
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(stringResource(R.string.setup_join_lead), style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase().take(12) },
                label = { Text(stringResource(R.string.setup_code)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { vm.joinFamily(code, nickname) },
                enabled = nickOk && code.isNotBlank() && !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.setup_join)) }
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

// ---------------------------------------------------------------------------
// 履歴
// ---------------------------------------------------------------------------

/** 履歴（設計書3章）。完了済みを新しい順に20件ずつ、完了者と完了日時を出す */
@Composable
fun HistoryScreen(vm: AppViewModel, state: LocalState, onBack: () -> Unit) {
    val items = remember { mutableStateListOf<TodoItem>() }
    var cursor by remember { mutableStateOf<DocumentSnapshot?>(null) }
    var hasMore by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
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

// ---------------------------------------------------------------------------
// 設定
// ---------------------------------------------------------------------------

/**
 * 設定（設計書3章）。カテゴリ管理と、ふだんは折り畳んだ「詳細設定」（ニックネーム、猶予期間、招待コード）。
 */
@Composable
fun SettingsScreen(vm: AppViewModel, state: LocalState, busy: Boolean, invite: Invite?, snackbar: SnackbarHostState, onBack: () -> Unit) {
    var renaming by remember { mutableStateOf<Category?>(null) }
    var deleting by remember { mutableStateOf<Category?>(null) }
    var adding by remember { mutableStateOf(false) }
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val categories = state.sortedCategories
    val openCount = categories.count { !it.deleting }

    BackScaffold(stringResource(R.string.settings), onBack, snackbar) { mod ->
        Column(mod.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            Text(
                stringResource(R.string.categories),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            categories.forEachIndexed { i, c ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = MaterialTheme.typography.bodyLarge)
                        if (c.deleting) Text(stringResource(R.string.category_deleting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (c.deleting) {
                        TextButton(onClick = { deleting = c }, enabled = !busy) { Text(stringResource(R.string.category_resume_delete)) }
                    } else {
                        IconButton(onClick = { vm.moveCategory(c.id, -1) }, enabled = i > 0) {
                            Icon(painterResource(R.drawable.ic_arrow_up), contentDescription = stringResource(R.string.category_up))
                        }
                        IconButton(onClick = { vm.moveCategory(c.id, +1) }, enabled = i < categories.lastIndex) {
                            Icon(painterResource(R.drawable.ic_arrow_down), contentDescription = stringResource(R.string.category_down))
                        }
                        IconButton(onClick = { renaming = c }) {
                            Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.category_rename))
                        }
                        IconButton(
                            onClick = {
                                if (openCount <= 1) Toast.makeText(context, R.string.category_last, Toast.LENGTH_SHORT).show() else deleting = c
                            },
                            enabled = !busy,
                        ) {
                            Icon(painterResource(R.drawable.ic_delete), contentDescription = stringResource(R.string.delete))
                        }
                    }
                }
            }
            TextButton(onClick = { adding = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                Text(stringResource(R.string.category_add), modifier = Modifier.padding(start = 4.dp))
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Row(
                Modifier.fillMaxWidth().clickable { advancedOpen = !advancedOpen }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.advanced), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Icon(painterResource(if (advancedOpen) R.drawable.ic_expand_less else R.drawable.ic_expand_more), contentDescription = null)
            }
            if (advancedOpen) AdvancedSettings(vm, state, busy, invite, context)
        }
    }

    if (adding) {
        NameDialog(stringResource(R.string.category_add), "") { name ->
            adding = false
            if (name != null) vm.addCategory(name)
        }
    }
    renaming?.let { c ->
        NameDialog(stringResource(R.string.category_rename), c.name) { name ->
            renaming = null
            if (name != null) vm.renameCategory(c.id, name)
        }
    }
    deleting?.let { c ->
        DeleteCategoryDialog(c, categories.filter { !it.deleting && it.id != c.id }) { dest ->
            deleting = null
            if (dest != null) vm.deleteCategory(c.id, dest)
        }
    }
}

@Composable
private fun AdvancedSettings(vm: AppViewModel, state: LocalState, busy: Boolean, invite: Invite?, context: Context) {
    val myName = state.uid?.let { state.memberNames[it] }.orEmpty()
    var nickname by rememberSaveable(myName) { mutableStateOf(myName) }
    val grace = remember(state.settings.graceSeconds) {
        SliderState(
            value = state.settings.graceSeconds.toFloat(),
            steps = Limits.MAX_GRACE_SECONDS - 1,
            trackRange = 0f..Limits.MAX_GRACE_SECONDS.toFloat(),
        )
    }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = nickname,
                onValueChange = { nickname = it.limit(Limits.NICKNAME) },
                label = { Text(stringResource(R.string.nickname)) },
                singleLine = true,
                supportingText = { Text(stringResource(R.string.remaining_chars, Limits.NICKNAME - nickname.length)) },
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { vm.changeNickname(nickname) }, enabled = nickname.isNotBlank() && nickname.trim() != myName) {
                Text(stringResource(R.string.save))
            }
        }
        Text(stringResource(R.string.grace_seconds, grace.value.roundToInt()))
        Slider(
            state = grace,
            onValueChange = { grace.value = it },
            onValueChangeFinished = { vm.setGraceSeconds(grace.value.roundToInt()) },
        )
        Text(stringResource(R.string.grace_lead), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = vm::issueInvite, enabled = !busy) { Text(stringResource(R.string.invite)) }
        invite?.let { inv ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.invite_code, inv.code), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("invite", inv.code))
                    Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.copy)) }
            }
            Text(
                stringResource(R.string.invite_expires, formatMillis(inv.expiresAt.toEpochMilli())),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onDone: (String?) -> Unit) {
    // 名前の変更ではカーソルを末尾に置き、すぐ入力できるようにする
    var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val name = field.text
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = field,
                onValueChange = { v ->
                    field = if (v.text.length <= Limits.CATEGORY_NAME) v
                    else v.copy(text = v.text.limit(Limits.CATEGORY_NAME), selection = TextRange(Limits.CATEGORY_NAME))
                },
                label = { Text(stringResource(R.string.category_name)) },
                singleLine = true,
                supportingText = { Text(stringResource(R.string.remaining_chars, Limits.CATEGORY_NAME - name.length)) },
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onDone(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** 削除時は、中の TODO（完了済みを含む）を移すカテゴリを選ばせる（設計書6章） */
@Composable
private fun DeleteCategoryDialog(target: Category, destinations: List<Category>, onDone: (String?) -> Unit) {
    var dest by remember { mutableStateOf(destinations.firstOrNull()?.id) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(stringResource(R.string.category_delete_title, target.name)) },
        text = {
            Column {
                Text(stringResource(R.string.category_delete_lead))
                for (c in destinations) {
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = dest == c.id, onClick = { dest = c.id }).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = dest == c.id, onClick = { dest = c.id })
                        Text(c.name)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(dest) }, enabled = dest != null) {
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text(stringResource(R.string.cancel)) } },
    )
}
