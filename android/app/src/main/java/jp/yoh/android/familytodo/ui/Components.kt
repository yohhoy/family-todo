package jp.yoh.android.familytodo.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.DueStatus
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBar
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.data.limit

/** 端末のライト・ダーク設定に合わせて切り替え、配色は端末の壁紙に合わせる（設計書7章） */
@Composable
fun FamilyTodoTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialTheme(colorScheme = scheme, content = content)
}

/** テーマに無い色（アプリとウィジェットで同じ色を使う） */
object AppColors {
    /** 今日が期限（設計書7章） */
    val DueTodayLight = Color(0xFFE65100)
    val DueTodayDark = Color(0xFFFFB74D)
    /** 重要の星 */
    val StarLight = Color(0xFFF9A825)
    val StarDark = Color(0xFFFFD54F)
}

/** 期限切れは赤、今日が期限はオレンジ（設計書7章） */
@Composable
fun dueColor(status: DueStatus): Color = when (status) {
    DueStatus.OVERDUE -> MaterialTheme.colorScheme.error
    DueStatus.TODAY -> if (isSystemInDarkTheme()) AppColors.DueTodayDark else AppColors.DueTodayLight
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** 重要の星（ウィジェットと同じ色） */
@Composable
private fun starColor(): Color = if (isSystemInDarkTheme()) AppColors.StarDark else AppColors.StarLight

/** 表示対象の名前（タブ、ウィジェットの見出し、表示対象の選択で使う） */
fun targetName(context: Context, state: LocalState, target: ViewTarget): String = when (target) {
    ViewTarget.Mine -> context.getString(R.string.target_mine)
    ViewTarget.Important -> context.getString(R.string.target_important)
    is ViewTarget.OfCategory -> state.categories[target.categoryId]?.name ?: targetName(context, state, ViewTarget.DEFAULT)
}

/** "2026-12-18" → "12/18"（今年でなければ年も付ける） */
fun formatDue(due: String, today: LocalDate): String {
    val d = runCatching { LocalDate.parse(due) }.getOrNull() ?: return due
    return if (d.year == today.year) "${d.monthValue}/${d.dayOfMonth}" else "${d.year}/${d.monthValue}/${d.dayOfMonth}"
}

/** 割当者の頭文字（ニックネームの1文字目）。退出したメンバーは「?」 */
fun initialOf(state: LocalState, uid: String?): String? {
    if (uid == null) return null
    val name = state.memberNames[uid]?.trim()
    if (uid !in state.memberUids || name.isNullOrEmpty()) return "?"
    return name.substring(0, name.offsetByCodePoints(0, 1))
}

@Composable
fun AssigneeBadge(text: String, modifier: Modifier = Modifier) {
    // 大きな文字の設定でも頭文字が欠けないよう、文字に合わせて広げる
    val size = with(LocalDensity.current) { 24.sp.toDp() }.coerceAtLeast(24.dp)
    Box(
        modifier
            .size(size)
            .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

/** 完了のチェックボックス。一覧と履歴で使う */
@Composable
fun DoneCheckbox(done: Boolean, onToggle: () -> Unit) {
    IconButton(onClick = onToggle) {
        Icon(
            painterResource(if (done) R.drawable.ic_checkbox_on else R.drawable.ic_checkbox_off),
            contentDescription = stringResource(if (done) R.string.mark_undone else R.string.mark_done),
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 一覧の1行（設計書4章）。左から、チェックボックス、タイトル（下にカテゴリ名）、期限日、割当者の頭文字、星（右端に固定）。
 */
@Composable
fun TodoRowView(
    todo: TodoItem,
    state: LocalState,
    today: LocalDate,
    showCategory: Boolean,
    onToggleDone: () -> Unit,
    onToggleImportant: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    Row(
        modifier
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, hapticFeedbackEnabled = false)
            .padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DoneCheckbox(todo.done, onToggleDone)
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                todo.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textDecoration = if (todo.done) TextDecoration.LineThrough else null,
                color = if (todo.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            val category = state.categories[todo.categoryId]?.name
            if (showCategory && category != null) {
                Text(
                    category,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        todo.dueDate?.let { due ->
            Text(
                formatDue(due, today),
                style = MaterialTheme.typography.bodySmall,
                color = if (todo.done) MaterialTheme.colorScheme.onSurfaceVariant else dueColor(Ordering.dueStatus(due, today)),
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        initialOf(state, todo.assigneeUid)?.let { AssigneeBadge(it, Modifier.padding(horizontal = 4.dp)) } ?: Spacer(Modifier.width(0.dp))
        IconButton(onClick = onToggleImportant) {
            Icon(
                painterResource(if (todo.important) R.drawable.ic_star else R.drawable.ic_star_border),
                contentDescription = stringResource(if (todo.important) R.string.important_on else R.string.important_off),
                tint = if (todo.important) starColor() else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val dateTime = DateTimeFormatter.ofPattern("M/d H:mm")

/** 日時を「12/18 9:05」の形で（履歴の完了日時、招待コードの期限） */
internal fun formatMillis(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dateTime)

/** 戻るボタン付きの画面の枠（履歴、設定） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackScaffold(title: String, onBack: () -> Unit, snackbar: SnackbarHostState? = null, content: @Composable (Modifier) -> Unit) {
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

/** ニックネームの入力欄（家族の作成・参加と、詳細設定） */
@Composable
internal fun NicknameField(nickname: String, label: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = nickname,
        onValueChange = { onChange(it.limit(Limits.NICKNAME)) },
        label = { Text(label) },
        singleLine = true,
        supportingText = { RemainingChars(nickname, Limits.NICKNAME) },
        modifier = modifier,
    )
}
