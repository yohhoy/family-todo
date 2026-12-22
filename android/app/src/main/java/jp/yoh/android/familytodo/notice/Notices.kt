package jp.yoh.android.familytodo.notice

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.TodoGroup
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget

// お知らせ（設計書9章・15章）を出すかどうかと、その中身の判定。通知の表示は Notifier、時刻の登録は DueReminder

/** 1通に並べるタイトルの数。超えた分は件数だけ出す */
const val NOTICE_LINES = 5

/** 期限のお知らせの中身。[todos] は今日が期限のもの（1件以上）、[overdue] は期限切れの件数 */
data class DueDigest(val todos: List<TodoItem>, val overdue: Int)

/** 今日が期限の未完了の TODO（割当者が自分か未設定）を、一覧と同じ並び順で。1件も無ければ、期限切れがあっても null */
fun LocalState.dueDigest(now: Long, zone: ZoneId, titleComparator: Comparator<String>): DueDigest? {
    if (uid == null || familyId == null || notMember) return null
    val mine = todos.filterValues { !it.done && (it.assigneeUid == null || it.assigneeUid == uid) }
    val today = dateOf(now, zone)
    // 並び順は一覧の処理に任せる。「自分の担当」として並べるため、割当者をそろえて渡す
    val rows = Ordering.rows(
        copy(todos = mine.mapValues { (_, t) -> t.copy(assigneeUid = uid) }, grace = emptyMap()),
        ViewTarget.Mine, settings.sortMode, today, now, titleComparator, zone,
    )
    val due = rows.filter { it.todo.dueDate == today.toString() }.map { mine.getValue(it.todo.id) }
    if (due.isEmpty()) return null
    return DueDigest(due, overdue = rows.count { it.group == TodoGroup.OVERDUE })
}

/** 期限のお知らせを今出すか。設定の時刻を過ぎていて、今日はまだ判定していないとき */
fun LocalState.isDueNoticeTime(now: Long, zone: ZoneId): Boolean =
    settings.dueNotice && dueCheckedOn != null && dueCheckedOn != dateOf(now, zone).toString() && now >= noticeTimeOf(dateOf(now, zone), zone)

/** 今日の判定を済ませた状態。対象が無くて出さなかった日も同じ */
fun LocalState.dueChecked(now: Long, zone: ZoneId): LocalState = copy(dueCheckedOn = dateOf(now, zone).toString())

/**
 * お知らせの時刻を決めた直後（初めての起動、時刻の変更、オンにしたとき）の状態。
 * その時刻を今日すでに過ぎていれば、今日は判定済みとして扱い、翌日から出す
 */
fun LocalState.dueNoticeStarted(now: Long, zone: ZoneId): LocalState {
    val today = dateOf(now, zone)
    return if (now >= noticeTimeOf(today, zone)) dueChecked(now, zone) else copy(dueCheckedOn = dueCheckedOn ?: today.minusDays(1).toString())
}

/** 次に期限のお知らせを判定する時刻。今日の判定が済んでいれば翌日 */
fun LocalState.nextDueNoticeAt(now: Long, zone: ZoneId): Long {
    val today = dateOf(now, zone)
    return noticeTimeOf(if (dueCheckedOn == today.toString()) today.plusDays(1) else today, zone)
}

private fun LocalState.noticeTimeOf(day: LocalDate, zone: ZoneId): Long =
    day.atTime(settings.dueNoticeHour, 0).atZone(zone).toInstant().toEpochMilli()

private fun dateOf(now: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

/**
 * 差分取得の前後を比べ、家族が自分を割当者にした未完了の TODO を返す。
 * 自分の操作は先に端末内へ書かれているので、差に現れない。
 * 端末内に無かったものは、[before] の基準時刻以降に家族が作ったものだけ（未完了に戻された古い TODO を除く）
 */
fun newlyAssigned(before: LocalState, after: LocalState): List<TodoItem> {
    val uid = after.uid ?: return emptyList()
    val cursor = before.cursor ?: return emptyList()
    return after.todos.values.filter { t ->
        val old = before.todos[t.id]
        t.isOpenFor(uid) && if (old != null) old.assigneeUid != uid else t.createdBy != uid && t.createdAt >= cursor
    }.sortedWith(compareBy({ it.createdAt }, { it.id }))
}

/**
 * 送信後の突き合わせで、家族が自分を割当者にしたと分かったか。
 * 自分も割当者を変えていたとき（[fields]）は、変更が拒否されて元に戻っただけのことがあるので除く
 */
fun assignedByReconcile(fields: Set<String>, local: TodoItem?, server: TodoItem?, uid: String?): Boolean =
    uid != null && local != null && server != null && server.isOpenFor(uid) && local.assigneeUid != uid &&
        Field.ASSIGNEE !in fields

private fun TodoItem.isOpenFor(uid: String): Boolean = !done && !deleted && assigneeUid == uid
