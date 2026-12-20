package jp.yoh.android.familytodo.ui

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.DueStatus
import jp.yoh.android.familytodo.data.Limits
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget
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

/** 完了済の行の不透明度（設計書7章）。ウィジェットでも使う */
internal const val DONE_ALPHA = 0.75f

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

/** "2026-12-18" → "12/18"（今年でなければ年も付ける）。[relative] なら、昨日・今日・明日はその言葉にする（設計書7章） */
fun formatDue(due: String, today: LocalDate, relative: Boolean): String {
    val d = runCatching { LocalDate.parse(due) }.getOrNull() ?: return due
    return formatDay(d, today, relative)
}

/** 日時を、日付だけの形で（履歴の完了日） */
internal fun formatDoneDay(ms: Long, today: LocalDate, relative: Boolean, zone: ZoneId = ZoneId.systemDefault()): String =
    formatDay(Instant.ofEpochMilli(ms).atZone(zone).toLocalDate(), today, relative)

private fun formatDay(d: LocalDate, today: LocalDate, relative: Boolean): String = when {
    relative && d == today.minusDays(1) -> "昨日"
    relative && d == today -> "今日"
    relative && d == today.plusDays(1) -> "明日"
    d.year == today.year -> "${d.monthValue}/${d.dayOfMonth}"
    else -> "${d.year}/${d.monthValue}/${d.dayOfMonth}"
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
 * TODO の行。一覧と履歴で使う。左から、チェックボックス、タイトル（下に小さい文字）、期限日、割当者の頭文字、重要マーク [star]。
 * 完了済はタイトルに取り消し線を付けてグレーにし、期限の色分けをしない。長いタイトルは2行、下の文字は1行で省略する
 */
@Composable
internal fun TodoRowFrame(
    todo: TodoItem,
    state: LocalState,
    today: LocalDate,
    subtitle: String?,
    onToggleDone: () -> Unit,
    modifier: Modifier = Modifier,
    star: @Composable () -> Unit,
) {
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        DoneCheckbox(todo.done, onToggleDone)
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                todo.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textDecoration = if (todo.done) TextDecoration.LineThrough else null,
                color = if (todo.done) gray else MaterialTheme.colorScheme.onSurface,
            )
            if (!subtitle.isNullOrEmpty()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        todo.dueDate?.let { due ->
            Text(
                formatDue(due, today, state.settings.relativeDays),
                style = MaterialTheme.typography.bodySmall,
                color = if (todo.done) gray else dueColor(Ordering.dueStatus(due, today)),
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        initialOf(state, todo.assigneeUid)?.let { AssigneeBadge(it, Modifier.padding(horizontal = 4.dp)) }
        star()
    }
}

/** 重要マーク。オンは★、オフは☆（設計書7章） */
@Composable
internal fun StarIcon(important: Boolean, contentDescription: String?, modifier: Modifier = Modifier) {
    Icon(
        painterResource(if (important) R.drawable.ic_star else R.drawable.ic_star_border),
        contentDescription = contentDescription,
        tint = if (important) starColor() else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** 一覧の1行（設計書4章）。完了済は行全体を薄くする（7章） */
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
    TodoRowFrame(
        todo, state, today,
        subtitle = if (showCategory) state.categories[todo.categoryId]?.name else null,
        onToggleDone = onToggleDone,
        modifier = modifier
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, hapticFeedbackEnabled = false)
            .alpha(if (todo.done) DONE_ALPHA else 1f),
    ) {
        IconButton(onClick = onToggleImportant) {
            StarIcon(todo.important, stringResource(if (todo.important) R.string.important_on else R.string.important_off))
        }
    }
}

private val dateTime = DateTimeFormatter.ofPattern("M/d H:mm")

/** 日時を「12/18 9:05」の形で（招待コードの期限） */
internal fun formatMillis(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(dateTime)

/** 取得中はボタンを回転表示にして押せなくする（設計書4章） */
@Composable
fun RefreshButton(refreshing: Boolean, onClick: () -> Unit) {
    val angle = if (refreshing) {
        val t = rememberInfiniteTransition(label = "refresh")
        t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle").value
    } else {
        0f
    }
    IconButton(onClick = onClick, enabled = !refreshing) {
        Icon(painterResource(R.drawable.ic_refresh), contentDescription = stringResource(R.string.refresh), modifier = Modifier.rotate(angle))
    }
}

/** 戻るボタン付きの画面の枠（履歴、設定） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackScaffold(
    title: String,
    onBack: () -> Unit,
    snackbar: SnackbarHostState? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                },
                actions = actions,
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
