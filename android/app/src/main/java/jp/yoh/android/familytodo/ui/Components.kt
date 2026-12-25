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
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import jp.yoh.android.familytodo.data.UndoWindow
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.data.limit
import jp.yoh.android.familytodo.data.undoable
import kotlinx.coroutines.delay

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

    /**
     * 割当者の印の色（設計書7章）。家族に参加した順に使う。
     * 期限の赤とオレンジ、星の黄と紛れる色は入れない。文字は、ライトでは白、ダークでは黒
     */
    val Members = listOf(
        MemberColor(Color(0xFF1565C0), Color(0xFF90CAF9)), // 青
        MemberColor(Color(0xFF2E7D32), Color(0xFFA5D6A7)), // 緑
        MemberColor(Color(0xFF7B1FA2), Color(0xFFCE93D8)), // 紫
        MemberColor(Color(0xFF6D4C41), Color(0xFFBCAAA4)), // 茶
        MemberColor(Color(0xFF00838F), Color(0xFF80DEEA)), // 青緑
        MemberColor(Color(0xFFC2185B), Color(0xFFF48FB1)), // 赤紫
    )
    val OnMemberLight = Color.White
    val OnMemberDark = Color.Black
}

/** 割当者の印の地の色 */
data class MemberColor(val light: Color, val dark: Color)

/** 完了済の行の不透明度（設計書7章）。ウィジェットでも使う。変えるときは res/color/widget_done_text.xml も直す */
internal const val DONE_ALPHA = 0.75f

internal fun doneAlpha(done: Boolean): Float = if (done) DONE_ALPHA else 1f

/** 取り消せる間に出す丸の、不透明度と大きさ（設計書7章）。ウィジェットでも使う */
internal const val UNDO_ALPHA = 0.28f
internal val UNDO_SIZE = 38.dp

/** 丸を描き直す間隔 */
private const val UNDO_TICK_MS = 32L

/**
 * 取り消せる間 [window] だけ、後ろに薄い丸を出し、残り時間に合わせて時計回りに欠けさせる（設計書7章）。
 * 残り時間を伝えるものなので、端末でアニメーションを切っていても動かす。
 * 長さを決めたアニメーションにすると、画面が落ち着くのを待つテストが猶予期間の終わりまで止まるため、時刻を見て描き直す
 */
@Composable
internal fun Modifier.undoFill(window: UndoWindow?, color: Color): Modifier {
    if (window == null) return this
    var remaining by remember(window) { mutableFloatStateOf(window.remaining(System.currentTimeMillis())) }
    LaunchedEffect(window) {
        while (remaining > 0f) {
            delay(UNDO_TICK_MS)
            remaining = window.remaining(System.currentTimeMillis())
        }
    }
    return drawBehind {
        val d = UNDO_SIZE.toPx()
        val sweep = 360f * remaining
        drawArc(
            color, startAngle = 270f - sweep, sweepAngle = sweep, useCenter = true,
            topLeft = Offset((size.width - d) / 2, (size.height - d) / 2), size = Size(d, d), alpha = UNDO_ALPHA,
        )
    }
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

/** "2026-12-18" → "12/18(金)"（今年でなければ年も付ける）。[relative] なら、昨日・今日・明日はその言葉にする（設計書7章） */
fun formatDue(due: String, today: LocalDate, relative: Boolean): String {
    val d = runCatching { LocalDate.parse(due) }.getOrNull() ?: return due
    return formatDay(d, today, relative)
}

/** 日時を、日付だけの形で（履歴の完了日） */
internal fun formatDoneDay(ms: Long, today: LocalDate, relative: Boolean, zone: ZoneId = ZoneId.systemDefault()): String =
    formatDay(Ordering.dateOf(ms, zone), today, relative)

private fun formatDay(d: LocalDate, today: LocalDate, relative: Boolean): String = when {
    relative && d == today.minusDays(1) -> "昨日"
    relative && d == today -> "今日"
    relative && d == today.plusDays(1) -> "明日"
    d.year == today.year -> "${d.monthValue}/${d.dayOfMonth}(${weekdayName(d)})"
    else -> "${d.year}/${d.monthValue}/${d.dayOfMonth}(${weekdayName(d)})"
}

/** 曜日は端末の言語によらず日本語1文字（設計書7章） */
private fun weekdayName(d: LocalDate): Char = "月火水木金土日"[d.dayOfWeek.value - 1]

/** 割当者の印に出すもの（設計書7章）。[color] が null なら色分けしない */
data class AssigneeMark(val initial: String, val color: MemberColor?)

/**
 * 割当者の印。頭文字はニックネームの1文字目、色は家族に参加した順に割り当て、足りなければ最初の色に戻る。
 * 退出したメンバーは、色分けしない「?」
 */
fun assigneeMarkOf(state: LocalState, uid: String?): AssigneeMark? {
    if (uid == null) return null
    val index = state.memberUids.indexOf(uid)
    if (index < 0) return AssigneeMark("?", null)
    val name = state.memberNames[uid]?.trim().orEmpty()
    val initial = if (name.isEmpty()) "?" else name.substring(0, name.offsetByCodePoints(0, 1))
    return AssigneeMark(initial, AppColors.Members[index % AppColors.Members.size])
}

@Composable
fun AssigneeBadge(mark: AssigneeMark, modifier: Modifier = Modifier) {
    val color = mark.color
    val dark = isSystemInDarkTheme()
    val background = when {
        color == null -> MaterialTheme.colorScheme.secondaryContainer
        dark -> color.dark
        else -> color.light
    }
    val foreground = when {
        color == null -> MaterialTheme.colorScheme.onSecondaryContainer
        dark -> AppColors.OnMemberDark
        else -> AppColors.OnMemberLight
    }
    // 大きな文字の設定でも頭文字が欠けないよう、文字に合わせて広げる
    val size = with(LocalDensity.current) { 28.sp.toDp() }.coerceAtLeast(28.dp)
    Box(
        modifier
            .size(size)
            .background(background, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(mark.initial, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = foreground)
    }
}

/** 完了のチェックボックス。一覧、履歴、編集シートで使う。[undo] は取り消せる間。[iconSize] を変えても、押せる範囲と周りの配置は変わらない */
@Composable
internal fun DoneCheckbox(done: Boolean, undo: UndoWindow?, onToggle: () -> Unit, iconSize: Dp = 24.dp) {
    val color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    IconButton(onClick = onToggle, modifier = Modifier.undoFill(undo, color)) {
        Icon(
            painterResource(if (done) R.drawable.ic_checkbox_on else R.drawable.ic_checkbox_off),
            contentDescription = stringResource(if (done) R.string.mark_undone else R.string.mark_done),
            tint = color,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * TODO の行。一覧と履歴で使う。左から、チェックボックス、タイトル（下に小さい文字）、期限日、割当者の印、重要マーク [star]。
 * [undoDone] は、完了の切り替えを取り消せる間。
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
    undoDone: UndoWindow? = null,
    star: @Composable () -> Unit,
) {
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        DoneCheckbox(todo.done, undoDone, onToggleDone)
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                todo.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textDecoration = if (todo.done) TextDecoration.LineThrough else null,
                color = if (todo.done) gray else MaterialTheme.colorScheme.onSurface,
            )
            if (todo.hasNote || !subtitle.isNullOrEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (todo.hasNote) NoteMark(Modifier.padding(end = 4.dp))
                    if (!subtitle.isNullOrEmpty()) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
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
        assigneeMarkOf(state, todo.assigneeUid)?.let { AssigneeBadge(it, Modifier.padding(horizontal = 4.dp)) }
        star()
    }
}

/** メモの印の大きさ（sp）。横に並ぶカテゴリ名と同じくらいにし、大きな文字の設定にも合わせる */
internal const val NOTE_MARK_SP = 14f

/** メモの印（設計書7章） */
@Composable
private fun NoteMark(modifier: Modifier = Modifier) {
    Icon(
        painterResource(R.drawable.ic_note),
        contentDescription = stringResource(R.string.has_note),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.size(with(LocalDensity.current) { NOTE_MARK_SP.sp.toDp() }),
    )
}

@Composable
private fun starTint(important: Boolean): Color = if (important) starColor() else MaterialTheme.colorScheme.onSurfaceVariant

/** 重要マーク。オンは★、オフは☆（設計書7章） */
@Composable
internal fun StarIcon(important: Boolean, contentDescription: String?, modifier: Modifier = Modifier) {
    Icon(
        painterResource(if (important) R.drawable.ic_star else R.drawable.ic_star_border),
        contentDescription = contentDescription,
        tint = starTint(important),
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
    val undo = state.undoable(todo, System.currentTimeMillis())
    TodoRowFrame(
        todo, state, today,
        subtitle = if (showCategory) state.categories[todo.categoryId]?.name else null,
        onToggleDone = onToggleDone,
        modifier = modifier
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, hapticFeedbackEnabled = false)
            .alpha(doneAlpha(todo.done)),
        undoDone = undo.done,
    ) {
        IconButton(onClick = onToggleImportant, modifier = Modifier.undoFill(undo.important, starTint(todo.important))) {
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

/** 入力欄の色。未入力で欄の中に出ている項目名を、入力した文字と見分けられるように薄くする */
@Composable
internal fun hintColors(text: String): TextFieldColors {
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    return OutlinedTextFieldDefaults.colors(unfocusedLabelColor = if (text.isEmpty()) label.copy(alpha = 0.6f) else label)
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
        colors = hintColors(nickname),
        modifier = modifier,
    )
}
