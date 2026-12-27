package jp.yoh.android.familytodo.sync

import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.data.sameField
import jp.yoh.android.familytodo.notice.assignedByReconcile

/**
 * 未送信だった操作1件を、サーバーの内容と突き合わせた結果（設計書11章「即応性と通信量の改善」の1）。
 * todo: 端末内に置く内容（null なら端末内から除く）。lost: 自分の変更が失われた（「保存できませんでした」を出す）
 */
data class Reconciled(val todo: TodoItem?, val lost: Boolean)

/**
 * fields: 自分が変えた項目名。local: 端末内の内容。server: サーバーから読み直した内容（無ければ null）
 */
fun reconcile(fields: Set<String>, local: TodoItem?, server: TodoItem?): Reconciled {
    if (server == null || server.deleted) {
        // 削除された TODO への操作は失われた（自分で削除したなら問題ない）
        return Reconciled(todo = null, lost = local != null && Field.DELETED !in fields)
    }
    val lost = when {
        Field.DELETED in fields -> true // 削除が拒否された
        local == null -> false
        // 2人が同じ TODO を完了した場合は、どちらも完了で同じなので、失われた変更にならない
        else -> !fields.all { sameField(it, local, server) }
    }
    return Reconciled(todo = server, lost = lost)
}

/**
 * 未送信だったカテゴリの変更を突き合わせ、端末内をサーバーの内容に合わせる。
 * 2つ目の値は、自分の変更が失われたか（削除済み、削除処理中、上書きなど）
 */
fun LocalState.withReconciledCategory(id: String, fields: Set<String>, server: Category?): Pair<LocalState, Boolean> {
    val local = categories[id]
    val lost = local != null && (server == null || !fields.all { sameField(it, local, server) })
    return withCategories(if (server == null) categories - id else categories + (id to server)) to lost
}

/** カテゴリを入れ替える。表示中のカテゴリが消えたウィジェットは「自分の担当」に戻し、消えたカテゴリの並べ方も消す（設計書5章・7章） */
fun LocalState.withCategories(categories: Map<String, Category>): LocalState = copy(
    categories = categories,
    settings = settings.copy(
        widgetTargets = settings.widgetTargets.mapValues { (_, target) ->
            if (target is ViewTarget.OfCategory && target.categoryId !in categories) ViewTarget.DEFAULT else target
        },
        sortModes = settings.sortModes.filterKeys { it !is ViewTarget.OfCategory || it.categoryId in categories },
    ),
)

/** [checked] のときから、この TODO への操作が増えていない */
private fun LocalState.sameTodoOp(checked: LocalState, id: String) = pendingSeq[id] == checked.pendingSeq[id]

/** [checked] のときから、このカテゴリへの操作が増えていない */
private fun LocalState.sameCategoryOp(checked: LocalState, id: String) = pendingCategorySeq[id] == checked.pendingCategorySeq[id]

/**
 * 突き合わせの済んだ未送信の記録を消す。[checked] は突き合わせを始めたときの状態。
 * 確かめている間に増えた操作は残す（同じ項目をもう一度変えた場合もあるので、項目名ではなく操作の番号で見分ける）
 */
fun LocalState.withoutChecked(checked: LocalState): LocalState {
    val todoIds = checked.pending.keys.filter { sameTodoOp(checked, it) }.toSet()
    val categoryIds = checked.pendingCategories.keys.filter { sameCategoryOp(checked, it) }.toSet()
    return copy(
        pending = pending - todoIds,
        pendingSeq = pendingSeq - todoIds,
        pendingCategories = pendingCategories - categoryIds,
        pendingCategorySeq = pendingCategorySeq - categoryIds,
    )
}

/**
 * 未送信の操作をすべてサーバーの内容と突き合わせ、済んだ記録を消す（NotifyWorker から呼ぶ）。
 * 戻り値は、失われた変更があったか。
 * [onAssigned] には、家族が自分を割当者にしたと分かった TODO を渡す（設計書9章）。
 * サーバーの読み取りを待つ間に次の操作があったものは、読んだ内容が古いので何もしない。次の操作で登録し直された作業が突き合わせる
 */
suspend fun reconcilePending(
    current: suspend () -> LocalState,
    update: suspend ((LocalState) -> LocalState) -> Unit,
    readTodo: suspend (id: String) -> TodoItem?,
    readCategory: suspend (id: String) -> Category?,
    onAssigned: (List<TodoItem>) -> Unit = {},
): Boolean {
    val snapshot = current()
    var lost = false
    val assigned = mutableMapOf<String, TodoItem>()
    for ((id, fields) in snapshot.pending) {
        val server = readTodo(id)
        update { s ->
            if (!s.sameTodoOp(snapshot, id)) return@update s
            val r = reconcile(fields, s.todos[id], server)
            if (r.lost) lost = true
            if (r.todo != null && assignedByReconcile(fields, s.todos[id], r.todo, s.uid)) assigned[id] = r.todo
            s.copy(todos = if (r.todo == null) s.todos - id else s.todos + (id to r.todo))
        }
    }
    for ((id, fields) in snapshot.pendingCategories) {
        val server = readCategory(id)
        update { s ->
            if (!s.sameCategoryOp(snapshot, id)) return@update s
            val (next, categoryLost) = s.withReconciledCategory(id, fields, server)
            if (categoryLost) lost = true
            next
        }
    }
    update { it.withoutChecked(snapshot) }
    if (assigned.isNotEmpty()) onAssigned(assigned.values.toList())
    return lost
}
