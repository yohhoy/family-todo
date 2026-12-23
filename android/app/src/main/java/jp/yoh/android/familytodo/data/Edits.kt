package jp.yoh.android.familytodo.data

/*
 * 端末での操作のうち、Firestore を使わない部分（TodoRepository から使う）。
 * 端末内の状態をどう変え、どの項目をサーバーに書くかを決める。
 */

/** 未送信の操作として、変えた項目名と操作の番号を記録する */
fun LocalState.withPending(id: String, fields: Collection<String>): LocalState = copy(
    pending = pending + (id to (pending[id].orEmpty() + fields)),
    opSeq = opSeq + 1,
    pendingSeq = pendingSeq + (id to opSeq + 1),
)

/** 端末内のカテゴリを差し替え、変えた項目を未送信として記録する */
fun LocalState.withCategory(category: Category, changed: Collection<String>): LocalState = copy(
    categories = categories + (category.id to category),
    pendingCategories = pendingCategories + (category.id to (pendingCategories[category.id].orEmpty() + changed)),
    opSeq = opSeq + 1,
    pendingCategorySeq = pendingCategorySeq + (category.id to opSeq + 1),
)

/** 端末内の TODO を差し替え、変えた項目を未送信として記録する */
fun LocalState.withTodo(todo: TodoItem, changed: Collection<String>): LocalState =
    copy(todos = todos + (todo.id to todo)).withPending(todo.id, changed)

/**
 * 編集シートで利用者が変えた項目だけを残す。[opened] はシートを開いたときの内容。
 * 開いている間に家族の変更が届いても、触っていない項目を古い値で書き戻さないため（設計書8章・11章）
 */
fun TodoEdit.changedSince(opened: TodoItem): TodoEdit = TodoEdit(
    title = title?.takeIf { it != opened.title && it.trim() != opened.title },
    note = note?.takeIf { it != opened.note },
    categoryId = categoryId?.takeIf { it != opened.categoryId },
    assigneeUid = assigneeUid?.takeIf { it != opened.assigneeUid },
    clearAssignee = clearAssignee && opened.assigneeUid != null,
    dueDate = dueDate?.takeIf { it != opened.dueDate },
    clearDueDate = clearDueDate && opened.dueDate != null,
    important = important?.takeIf { it != opened.important },
    done = done?.takeIf { it != opened.done },
)

/**
 * 編集で実際に変わる項目と、その新しい値（Firestore のフィールド名がキー。null は値を消す）。
 * 題名は前後の空白を除いて上限で切り、空になるなら変えない。メモは上限で切る。
 */
fun TodoEdit.changesFrom(old: TodoItem): Map<String, Any?> {
    val changes = LinkedHashMap<String, Any?>()
    title?.trim()?.limit(Limits.TITLE)?.takeIf { it.isNotEmpty() && it != old.title }?.let { changes[Field.TITLE] = it }
    note?.limit(Limits.NOTE)?.takeIf { it != old.note }?.let { changes[Field.NOTE] = it }
    categoryId?.takeIf { it != old.categoryId }?.let { changes[Field.CATEGORY_ID] = it }
    when {
        clearAssignee && old.assigneeUid != null -> changes[Field.ASSIGNEE] = null
        assigneeUid != null && assigneeUid != old.assigneeUid -> changes[Field.ASSIGNEE] = assigneeUid
    }
    when {
        clearDueDate && old.dueDate != null -> changes[Field.DUE_DATE] = null
        dueDate != null && dueDate != old.dueDate -> changes[Field.DUE_DATE] = dueDate
    }
    important?.takeIf { it != old.important }?.let { changes[Field.IMPORTANT] = it }
    done?.takeIf { it != old.done }?.let { changes[Field.DONE] = it }
    return changes
}

/** [changesFrom] の結果を端末内の TODO に当てる。完了時刻は端末の時刻（サーバーにはサーバーの時刻を書く） */
fun TodoItem.withChanges(changes: Map<String, Any?>, now: Long): TodoItem = copy(
    title = changes[Field.TITLE] as? String ?: title,
    note = changes[Field.NOTE] as? String ?: note,
    categoryId = changes[Field.CATEGORY_ID] as? String ?: categoryId,
    assigneeUid = if (Field.ASSIGNEE in changes) changes[Field.ASSIGNEE] as String? else assigneeUid,
    dueDate = if (Field.DUE_DATE in changes) changes[Field.DUE_DATE] as String? else dueDate,
    important = changes[Field.IMPORTANT] as? Boolean ?: important,
    done = changes[Field.DONE] as? Boolean ?: done,
    doneAt = if (Field.DONE in changes) now.takeIf { changes[Field.DONE] == true } else doneAt,
    updatedAt = now,
)

/**
 * 編集する TODO の今の内容。昨日以前の完了は端末内に無いので、履歴から開いたときは、履歴で読んだ内容 [fromHistory] を使う。
 * 端末内にあればそちらを使う（未送信の変更を含むため）。自分が削除したばかりの TODO は null
 */
fun LocalState.editTarget(id: String, fromHistory: TodoItem?): TodoItem? =
    todos[id] ?: fromHistory?.takeIf { Field.DELETED !in pending[id].orEmpty() }

/** TODO を端末内から除き、削除を未送信として記録する。履歴から削除した、端末内に無い TODO も記録する */
fun LocalState.withDeleted(id: String): LocalState =
    copy(todos = todos - id, grace = grace - id).withPending(id, listOf(Field.DELETED))

/**
 * 編集シートの変更 [changes] を端末内に当て、未送信として記録する。
 * 完了か重要を変えたら、一覧で付いた猶予期間が残っていても消し、すぐ並び順どおりの位置へ移す（設計書6章）。
 * [fromHistory] は [editTarget] と同じ
 */
fun LocalState.withEdit(id: String, changes: Map<String, Any?>, now: Long, fromHistory: TodoItem? = null): LocalState {
    val todo = editTarget(id, fromHistory) ?: return this
    val moves = Field.DONE in changes || Field.IMPORTANT in changes
    return copy(grace = if (moves) grace - id else grace).withTodo(todo.withChanges(changes, now), changes.keys)
}

/** 完了と取り消し。完了時刻は端末の時刻（サーバーにはサーバーの時刻を書く） */
fun TodoItem.toggledDone(now: Long): TodoItem =
    if (done) copy(done = false, doneAt = null, updatedAt = now)
    else copy(done = true, doneAt = now, updatedAt = now)

/**
 * 履歴の TODO を未完了に戻す（設計書6章）。昨日以前の完了は端末内に無いので、履歴で読んだ内容を取り込む。
 * 端末内にあればそちらを使う（未送信の変更を含むため）。猶予期間は履歴画面で済んでいるので、残っていれば消す。
 * 自分が削除したばかりの TODO は戻さず、null を返す
 */
fun LocalState.withUndoneFromHistory(fromHistory: TodoItem, now: Long): LocalState? {
    val id = fromHistory.id
    if (Field.DELETED in pending[id].orEmpty()) return null
    val undone = (todos[id] ?: fromHistory).copy(done = false, doneAt = null, updatedAt = now)
    return copy(grace = grace - id).withTodo(undone, listOf(Field.DONE))
}

/** 完了・重要を切り替える前の値で、猶予期間を付ける（設計書6章） */
fun LocalState.withGrace(prev: TodoItem, now: Long): LocalState {
    val mark = Ordering.graceFor(prev, grace[prev.id], now, settings.graceSeconds) ?: return this
    return copy(grace = grace + (prev.id to mark))
}

/**
 * ドラッグで prevId と nextId の間に動かしたときに、order を書き換える TODO とその値。
 * 動かした1件だけ前後2件の中間にする。差が小さすぎるときは全件を等間隔に振り直す（設計書13章）。
 */
fun LocalState.ordersAfterMove(id: String, prevId: String?, nextId: String?): Map<String, Double> {
    val moved = todos[id] ?: return emptyMap()
    val mid = Ordering.orderBetween(prevId?.let { todos[it]?.order }, nextId?.let { todos[it]?.order })
    if (mid != null) return mapOf(id to mid)
    val manual = todos.values.filter { !it.deleted && it.id != id }
        .sortedWith(Ordering.manualOrder)
        .toMutableList()
    val at = nextId?.let { n -> manual.indexOfFirst { it.id == n } }?.takeIf { it >= 0 } ?: manual.size
    manual.add(at, moved)
    return Ordering.renumber(manual).filter { (tid, o) -> todos[tid]?.order != o }
}

/** カテゴリを1つ上（delta = -1）か下（+1）へ動かしたときに、order を書き換えるカテゴリとその値 */
fun LocalState.categoryOrdersAfterMove(id: String, delta: Int): Map<String, Double> {
    val list = sortedCategories.toMutableList()
    val from = list.indexOfFirst { it.id == id }
    val to = from + delta
    if (from < 0 || to !in list.indices) return emptyMap()
    list.add(to, list.removeAt(from))
    return list.mapIndexed { i, c -> c.id to i.toDouble() }.filter { (cid, o) -> categories[cid]?.order != o }.toMap()
}
