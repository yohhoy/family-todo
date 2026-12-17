package jp.yoh.android.familytodo.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import jp.yoh.android.familytodo.R
import jp.yoh.android.familytodo.data.DueStatus
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.TodoItem

/** 端末のライト・ダーク設定に合わせて切り替える（設計書7章）。配色は未決事項のため端末の色（Android 12 以降）を使う */
@Composable
fun FamilyTodoTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** 期限切れは赤、今日が期限はオレンジ（設計書7章） */
@Composable
fun dueColor(status: DueStatus): Color = when (status) {
    DueStatus.OVERDUE -> MaterialTheme.colorScheme.error
    DueStatus.TODAY -> if (isSystemInDarkTheme()) Color(0xFFFFB74D) else Color(0xFFE65100)
    else -> MaterialTheme.colorScheme.onSurfaceVariant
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
    Box(
        modifier
            .size(24.dp)
            .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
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
) {
    Row(
        modifier
            .clickable(onClick = onClick)
            .padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onToggleDone) {
            Icon(
                painterResource(if (todo.done) R.drawable.ic_checkbox_on else R.drawable.ic_checkbox_off),
                contentDescription = stringResource(if (todo.done) R.string.mark_undone else R.string.mark_done),
                tint = if (todo.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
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
                tint = if (todo.important) Color(0xFFF9A825) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
