package jp.yoh.android.familytodo.ui

import jp.yoh.android.familytodo.data.TodoRow

/**
 * 行が別のグループへ移ったとき（猶予期間が過ぎたときなど）に、画面の一番上に置く行の、新しい並びでの位置。
 * LazyColumn に任せてよいときは null（設計書6章）。
 *
 * LazyColumn は、一番上に見えている行を覚えていて、その行が動くと画面ごと付いていく。
 * 完了した行に付いて一覧の下まで動いてしまわないよう、その場に残る次の行を代わりに基準にする。
 *
 * @param first 一番上に見えている行の、[old] での位置
 * @param atTop 一覧の先頭まで戻してあるか。戻してあれば、先頭に移ってきた行が見えるよう、先頭のままにする
 */
internal fun anchorAfterMove(old: List<TodoRow>, new: List<TodoRow>, first: Int, atTop: Boolean): Int? {
    val oldGroups = old.associate { it.todo.id to it.group }
    val newIndex = new.withIndex().associate { (i, row) -> row.todo.id to i }
    fun moved(row: TodoRow) = oldGroups[row.todo.id].let { it != null && it != row.group }

    if (atTop && new.firstOrNull()?.let(::moved) == true) return 0
    val top = old.getOrNull(first) ?: return null
    val topNow = newIndex[top.todo.id] ?: return null
    if (!moved(new[topNow])) return null
    return old.drop(first + 1).firstNotNullOfOrNull { row -> newIndex[row.todo.id]?.takeIf { !moved(new[it]) } }
}
