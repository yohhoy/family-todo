package jp.yoh.android.familytodo.data

/** 押したアイコンを、もう一度押して取り消せる間（設計書6章）。終わる時刻と、全体の長さ */
data class UndoWindow(val until: Long, val totalMillis: Long) {
    /** 残り時間の割合。始まりが1、過ぎたら0 */
    fun remaining(now: Long): Float =
        if (totalMillis <= 0) 0f else ((until - now).toFloat() / totalMillis).coerceIn(0f, 1f)
}

/** 完了と重要のうち、いま取り消せるもの。取り消せない方は null */
data class Undoable(val done: UndoWindow? = null, val important: UndoWindow? = null)

/**
 * [todo] の完了と重要のうち、猶予期間の途中で、切り替える前と値が違うもの。
 * もう一度押して元に戻したものは、猶予期間が残っていても含めない
 */
fun LocalState.undoable(todo: TodoItem, now: Long): Undoable {
    val mark = grace[todo.id]?.takeIf { it.until > now } ?: return Undoable()
    val window = UndoWindow(mark.until, settings.graceSeconds * 1000L)
    return Undoable(
        done = window.takeIf { todo.done != mark.sortDone },
        important = window.takeIf { todo.important != mark.sortImportant },
    )
}
