package jp.yoh.android.familytodo.data

/*
 * 未送信の操作の記録に使う項目名（[Field]、[CategoryField]）と、TodoItem・Category のプロパティとの対応。
 * 送信後の突き合わせ（sameField）と、取得したときに未送信の項目を守る処理（withFieldsOf）で使う（設計書11章）。
 */

/** 項目 [field] の値が a と b で同じか。完了は「完了したか」と「完了者」で比べる（完了時刻は端末とサーバーで違うため） */
fun sameField(field: String, a: TodoItem, b: TodoItem): Boolean = when (field) {
    Field.TITLE -> a.title == b.title
    Field.NOTE -> a.note == b.note
    Field.CATEGORY_ID -> a.categoryId == b.categoryId
    Field.DONE -> a.done == b.done && a.doneBy == b.doneBy
    Field.ASSIGNEE -> a.assigneeUid == b.assigneeUid
    Field.DUE_DATE -> a.dueDate == b.dueDate
    Field.IMPORTANT -> a.important == b.important
    Field.ORDER -> a.order == b.order
    else -> true
}

/** [fields] に挙げた項目だけを [source] の値にする。完了は完了者と完了時刻も一緒に移す */
fun TodoItem.withFieldsOf(source: TodoItem, fields: Set<String>): TodoItem = fields.fold(this) { t, field ->
    when (field) {
        Field.TITLE -> t.copy(title = source.title)
        Field.NOTE -> t.copy(note = source.note)
        Field.CATEGORY_ID -> t.copy(categoryId = source.categoryId)
        Field.DONE -> t.copy(done = source.done, doneBy = source.doneBy, doneAt = source.doneAt)
        Field.ASSIGNEE -> t.copy(assigneeUid = source.assigneeUid)
        Field.DUE_DATE -> t.copy(dueDate = source.dueDate)
        Field.IMPORTANT -> t.copy(important = source.important)
        Field.ORDER -> t.copy(order = source.order)
        else -> t
    }
}

/** カテゴリの項目 [field] の値が a と b で同じか */
fun sameField(field: String, a: Category, b: Category): Boolean = when (field) {
    CategoryField.NAME -> a.name == b.name
    CategoryField.ORDER -> a.order == b.order
    else -> true
}

/** カテゴリの [fields] に挙げた項目だけを [source] の値にする */
fun Category.withFieldsOf(source: Category, fields: Set<String>): Category = copy(
    name = if (CategoryField.NAME in fields) source.name else name,
    order = if (CategoryField.ORDER in fields) source.order else order,
)
