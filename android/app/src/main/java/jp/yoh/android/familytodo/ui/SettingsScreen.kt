package jp.yoh.android.familytodo.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.DeviceSettings
import jp.yoh.android.familytodo.data.Invite
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.limit
import jp.yoh.android.familytodo.notice.Notifier
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json

/** 画面の回転などで作り直されても、ダイアログを開いたカテゴリを保つ（null は開いていない） */
private val CategorySaver = Saver<Category?, String>(
    save = { c -> c?.let { Json.encodeToString(Category.serializer(), it) } },
    restore = { Json.decodeFromString(Category.serializer(), it) },
)

/**
 * 設定（設計書3章）。カテゴリ管理と、ふだんは折り畳んだ「詳細設定」（ニックネーム、猶予期間、ウィジェットの透過度、日付の表示、お知らせ、招待コード）。
 */
@Composable
fun SettingsScreen(vm: AppViewModel, state: LocalState, busy: Boolean, invite: Invite?, snackbar: SnackbarHostState, onBack: () -> Unit) {
    var renaming by rememberSaveable(stateSaver = CategorySaver) { mutableStateOf(null) }
    var deleting by rememberSaveable(stateSaver = CategorySaver) { mutableStateOf(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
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
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NicknameField(nickname, stringResource(R.string.nickname), Modifier.weight(1f)) { nickname = it }
            TextButton(onClick = { vm.changeNickname(nickname) }, enabled = nickname.isNotBlank() && nickname.trim() != myName) {
                Text(stringResource(R.string.save))
            }
        }
        SettingSlider(
            R.string.grace_seconds, R.string.grace_lead,
            saved = state.settings.graceSeconds, max = Limits.MAX_GRACE_SECONDS, step = 1, onChange = vm::setGraceSeconds,
        )
        SettingSlider(
            R.string.widget_transparency, R.string.widget_transparency_lead,
            saved = state.settings.widgetTransparency, max = Limits.MAX_WIDGET_TRANSPARENCY, step = Limits.WIDGET_TRANSPARENCY_STEP,
            onChange = vm::setWidgetTransparency,
        )
        SettingSwitch(R.string.relative_days, R.string.relative_days_lead, state.settings.relativeDays, vm::setRelativeDays)
        NoticeSettings(vm, state.settings, context)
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

/** お知らせ（設計書9章）。端末の設定で許可されていないあいだは、その旨と、端末の通知設定を開くボタンを出す */
@Composable
private fun NoticeSettings(vm: AppViewModel, settings: DeviceSettings, context: Context) {
    // 端末の設定で変えて戻ってきたときに、見直す
    var permitted by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        permitted = Notifier.isPermitted(context)
        onPauseOrDispose {}
    }
    SettingSwitch(R.string.notice_due, R.string.notice_due_lead, settings.dueNotice) { vm.setDueNotice(it, settings.dueNoticeHour) }
    if (settings.dueNotice) {
        SettingSlider(
            R.string.notice_due_hour, R.string.notice_due_hour_lead,
            saved = settings.dueNoticeHour, max = Limits.MAX_NOTICE_HOUR, step = 1, min = Limits.MIN_NOTICE_HOUR,
        ) { vm.setDueNotice(true, it) }
    }
    SettingSwitch(R.string.notice_assigned, R.string.notice_assigned_lead, settings.assignedNotice, vm::setAssignedNotice)
    if (!permitted && (settings.dueNotice || settings.assignedNotice)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.notice_not_permitted), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text(stringResource(R.string.notice_open_settings)) }
        }
    }
}

/** オンとオフを切り替える行。押すのは行全体（読み上げで名前のない部品を作らない） */
@Composable
private fun SettingSwitch(@StringRes label: Int, @StringRes lead: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(label))
            Text(stringResource(lead), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** min から max までを step 刻みで選ぶスライダー。label には値が入る。指を離したときに onChange を呼ぶ */
@Composable
private fun SettingSlider(@StringRes label: Int, @StringRes lead: Int, saved: Int, max: Int, step: Int, min: Int = 0, onChange: (Int) -> Unit) {
    val slider = remember(saved) { SliderState(value = saved.toFloat(), steps = (max - min) / step - 1, trackRange = min.toFloat()..max.toFloat()) }
    val text = stringResource(label, slider.value.roundToInt())
    Text(text)
    Slider(
        state = slider,
        onValueChange = { slider.value = it },
        onValueChangeFinished = { onChange(slider.value.roundToInt()) },
        modifier = Modifier.semantics { contentDescription = text },
    )
    Text(stringResource(lead), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** カテゴリ名の入力（追加と名前の変更）。やめたときは [onDone] に null を渡す */
@Composable
private fun NameDialog(title: String, initial: String, onDone: (String?) -> Unit) {
    // 名前の変更ではカーソルを末尾に置き、すぐ入力できるようにする
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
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
                    val text = v.text.limit(Limits.CATEGORY_NAME)
                    field = if (text == v.text) v else v.copy(text = text, selection = TextRange(text.length))
                },
                label = { Text(stringResource(R.string.category_name)) },
                singleLine = true,
                supportingText = { RemainingChars(name, Limits.CATEGORY_NAME) },
                colors = hintColors(name),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onDone(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** 削除時は、中の TODO（完了済を含む）を移すカテゴリを選ばせる（設計書6章） */
@Composable
private fun DeleteCategoryDialog(target: Category, destinations: List<Category>, onDone: (String?) -> Unit) {
    var dest by rememberSaveable { mutableStateOf(destinations.firstOrNull()?.id) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(stringResource(R.string.category_delete_title, target.name)) },
        text = {
            Column {
                Text(stringResource(R.string.category_delete_lead))
                for (c in destinations) {
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = dest == c.id, role = Role.RadioButton, onClick = { dest = c.id })
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // 押すのは行全体。ボタンだけを別に押せると、読み上げで名前のない部品になる
                        RadioButton(selected = dest == c.id, onClick = null, modifier = Modifier.padding(12.dp))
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
