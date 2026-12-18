package jp.yoh.android.familytodo.sync

import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.data.sameField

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
        fields.all { sameField(it, local, server) } -> false
        // 2人が同じ TODO を完了した場合は、失われた変更がないので何も表示しない
        else -> !(Field.DONE in fields && local.done && server.done &&
            fields.all { it == Field.DONE || sameField(it, local, server) })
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

/** カテゴリを入れ替える。表示中のカテゴリが消えたウィジェットは「すべて」に戻す（設計書5章） */
fun LocalState.withCategories(categories: Map<String, Category>): LocalState = copy(
    categories = categories,
    settings = settings.copy(
        widgetTargets = settings.widgetTargets.mapValues { (_, target) ->
            if (target is ViewTarget.OfCategory && target.categoryId !in categories) ViewTarget.All else target
        },
    ),
)

/** 突き合わせの済んだ未送信の記録を消す。確かめている間に増えた操作（項目が変わった記録）は残す */
fun LocalState.withoutChecked(
    checked: Map<String, Set<String>>,
    checkedCategories: Map<String, Set<String>> = emptyMap(),
): LocalState = copy(
    pending = pending.filter { (id, fields) -> checked[id] != fields },
    pendingCategories = pendingCategories.filter { (id, fields) -> checkedCategories[id] != fields },
)
