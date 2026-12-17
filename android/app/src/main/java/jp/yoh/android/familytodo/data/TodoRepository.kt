package jp.yoh.android.familytodo.data

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.WriteBatch
import jp.yoh.android.familytodo.sync.Work
import jp.yoh.android.familytodo.widget.Widgets

/** 新規登録の入力 */
data class NewTodo(
    val title: String,
    val categoryId: String,
    val assigneeUid: String? = null,
    val dueDate: String? = null,
)

/** 編集シートで変えた項目。null の項目は変えない（割当者と期限日を外すときは [clearAssignee] などを使う） */
data class TodoEdit(
    val title: String? = null,
    val note: String? = null,
    val categoryId: String? = null,
    val assigneeUid: String? = null,
    val clearAssignee: Boolean = false,
    val dueDate: String? = null,
    val clearDueDate: Boolean = false,
    val important: Boolean? = null,
) {
    fun isEmpty() = this == TodoEdit()
}

class NotReadyException : IllegalStateException("not signed in or not in a family")

/**
 * TODO・カテゴリ・ニックネームの変更（設計書11章「即応性と通信量の改善」の1）。
 * 1. 端末内のデータ（DataStore）を先に書き換え、ウィジェットも描き直す
 * 2. Firestore へは、変更した項目だけを update で書く。同じバッチで家族の changedAt も進める
 * 3. 未送信の操作として TODO の ID を記録し、猶予期間のあとに1回だけ通知する作業を登録し直す
 */
class TodoRepository(
    private val context: Context,
    private val store: LocalStore,
    private val db: () -> FirebaseFirestore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class Session(val uid: String, val familyId: String, val state: LocalState)

    private suspend fun session(): Session {
        val s = store.current()
        return Session(s.uid ?: throw NotReadyException(), s.familyId ?: throw NotReadyException(), s)
    }

    private fun batch(familyId: String, fill: (WriteBatch) -> Unit) {
        val firestore = db()
        val b = firestore.batch()
        fill(b)
        b.update(Refs.family(firestore, familyId), "changedAt", FieldValue.serverTimestamp())
        // オフラインでも端末のキャッシュに入り、つながったときに送られる。完了は待たない。
        // 拒否されたときは、通知用の作業がサーバーから読み直して端末内を戻す（NotifyWorker）
        b.commit().addOnFailureListener { Log.w(TAG, "write rejected: ${it.javaClass.simpleName}") }
    }

    private suspend fun afterChange(graceSeconds: Int) {
        Work.scheduleNotify(context, graceSeconds)
        Widgets.updateAll(context)
    }

    private fun LocalState.withPending(id: String, fields: Collection<String>): LocalState =
        copy(pending = pending + (id to (pending[id].orEmpty() + fields)))

    // ----- TODO -----

    suspend fun addTodo(input: NewTodo): String {
        val (uid, familyId) = session()
        val title = input.title.trim().take(Limits.TITLE)
        require(title.isNotEmpty())
        val ref = Refs.todos(db(), familyId).document()
        val now = clock()
        val state = store.update { s ->
            val todo = TodoItem(
                id = ref.id,
                categoryId = input.categoryId,
                title = title,
                assigneeUid = input.assigneeUid,
                dueDate = input.dueDate,
                order = Ordering.orderForNew(s),
                createdBy = uid,
                createdAt = now,
                updatedAt = now,
            )
            s.copy(todos = s.todos + (todo.id to todo)).withPending(todo.id, listOf(Field.TITLE))
        }
        val todo = state.todos.getValue(ref.id)
        batch(familyId) { b ->
            b.set(
                ref,
                mapOf(
                    Field.CATEGORY_ID to todo.categoryId,
                    Field.TITLE to todo.title,
                    Field.NOTE to "",
                    Field.DONE to false,
                    Field.DONE_BY to null,
                    Field.DONE_AT to null,
                    Field.ASSIGNEE to todo.assigneeUid,
                    Field.DUE_DATE to todo.dueDate,
                    Field.IMPORTANT to false,
                    Field.ORDER to todo.order,
                    Field.DELETED to false,
                    Field.DELETED_AT to null,
                    Field.CREATED_BY to uid,
                    Field.CREATED_AT to FieldValue.serverTimestamp(),
                    Field.UPDATED_AT to FieldValue.serverTimestamp(),
                ),
            )
        }
        setLastCategory(input.categoryId)
        afterChange(state.settings.graceSeconds)
        return ref.id
    }

    suspend fun editTodo(id: String, edit: TodoEdit) {
        if (edit.isEmpty()) return
        val (_, familyId, before) = session()
        val old = before.todos[id] ?: return
        val changes = LinkedHashMap<String, Any?>()
        edit.title?.trim()?.take(Limits.TITLE)?.takeIf { it.isNotEmpty() && it != old.title }?.let { changes[Field.TITLE] = it }
        edit.note?.take(Limits.NOTE)?.takeIf { it != old.note }?.let { changes[Field.NOTE] = it }
        edit.categoryId?.takeIf { it != old.categoryId }?.let { changes[Field.CATEGORY_ID] = it }
        when {
            edit.clearAssignee && old.assigneeUid != null -> changes[Field.ASSIGNEE] = null
            edit.assigneeUid != null && edit.assigneeUid != old.assigneeUid -> changes[Field.ASSIGNEE] = edit.assigneeUid
        }
        when {
            edit.clearDueDate && old.dueDate != null -> changes[Field.DUE_DATE] = null
            edit.dueDate != null && edit.dueDate != old.dueDate -> changes[Field.DUE_DATE] = edit.dueDate
        }
        edit.important?.takeIf { it != old.important }?.let { changes[Field.IMPORTANT] = it }
        if (changes.isEmpty()) return

        val now = clock()
        val state = store.update { s ->
            val t = s.todos[id] ?: return@update s
            val updated = t.copy(
                title = changes[Field.TITLE] as? String ?: t.title,
                note = changes[Field.NOTE] as? String ?: t.note,
                categoryId = changes[Field.CATEGORY_ID] as? String ?: t.categoryId,
                assigneeUid = if (Field.ASSIGNEE in changes) changes[Field.ASSIGNEE] as String? else t.assigneeUid,
                dueDate = if (Field.DUE_DATE in changes) changes[Field.DUE_DATE] as String? else t.dueDate,
                important = changes[Field.IMPORTANT] as? Boolean ?: t.important,
                updatedAt = now,
            )
            s.copy(todos = s.todos + (id to updated)).withPending(id, changes.keys)
        }
        writeTodo(familyId, id, changes)
        if (Field.CATEGORY_ID in changes) setLastCategory(changes[Field.CATEGORY_ID] as String)
        afterChange(state.settings.graceSeconds)
    }

    /** 完了と取り消し。猶予期間のあいだは元の位置に残す（設計書6章） */
    suspend fun toggleDone(id: String) {
        val (uid, familyId) = session()
        val now = clock()
        var changes: Map<String, Any?> = emptyMap()
        val state = store.update { s ->
            val t = s.todos[id] ?: return@update s
            val updated = if (t.done) t.copy(done = false, doneBy = null, doneAt = null, updatedAt = now)
            else t.copy(done = true, doneBy = uid, doneAt = now, updatedAt = now)
            changes = if (updated.done) {
                mapOf(Field.DONE to true, Field.DONE_BY to uid, Field.DONE_AT to FieldValue.serverTimestamp())
            } else {
                mapOf(Field.DONE to false, Field.DONE_BY to null, Field.DONE_AT to null)
            }
            s.withGrace(t, now).copy(todos = s.todos + (id to updated)).withPending(id, listOf(Field.DONE))
        }
        if (changes.isEmpty()) return
        writeTodo(familyId, id, changes)
        Work.scheduleGraceExpiry(context, state.settings.graceSeconds)
        afterChange(state.settings.graceSeconds)
    }

    /** 重要マークの切り替え。家族共通（設計書2章） */
    suspend fun toggleImportant(id: String) {
        val (_, familyId) = session()
        val now = clock()
        var important: Boolean? = null
        val state = store.update { s ->
            val t = s.todos[id] ?: return@update s
            important = !t.important
            s.withGrace(t, now).copy(todos = s.todos + (id to t.copy(important = !t.important, updatedAt = now)))
                .withPending(id, listOf(Field.IMPORTANT))
        }
        val value = important ?: return
        writeTodo(familyId, id, mapOf(Field.IMPORTANT to value))
        Work.scheduleGraceExpiry(context, state.settings.graceSeconds)
        afterChange(state.settings.graceSeconds)
    }

    private fun LocalState.withGrace(prev: TodoItem, now: Long): LocalState {
        val mark = Ordering.graceFor(prev, grace[prev.id], now, settings.graceSeconds) ?: return this
        return copy(grace = grace + (prev.id to mark))
    }

    /** 削除は deleted と deletedAt を書き込む論理削除（設計書11章） */
    suspend fun deleteTodo(id: String) {
        val (_, familyId) = session()
        val state = store.update { s ->
            if (id !in s.todos) return@update s
            s.copy(todos = s.todos - id, grace = s.grace - id).withPending(id, listOf(Field.DELETED))
        }
        writeTodo(familyId, id, mapOf(Field.DELETED to true, Field.DELETED_AT to FieldValue.serverTimestamp()))
        afterChange(state.settings.graceSeconds)
    }

    /**
     * ドラッグでの並べ替え。動かした1件だけ、前後2件の中間の order にする。
     * 差が小さすぎるときは、そのとき全件を等間隔に振り直す（設計書13章）。
     */
    suspend fun moveTodo(id: String, prevId: String?, nextId: String?) {
        val (_, familyId, s) = session()
        val prev = prevId?.let { s.todos[it]?.order }
        val next = nextId?.let { s.todos[it]?.order }
        val mid = Ordering.orderBetween(prev, next)
        val newOrders: Map<String, Double> = if (mid != null) {
            mapOf(id to mid)
        } else {
            val manual = s.todos.values.filter { !it.deleted && it.id != id }
                .sortedWith(compareBy({ it.order }, { it.createdAt }, { it.id }))
                .toMutableList()
            val moved = s.todos[id] ?: return
            val at = nextId?.let { n -> manual.indexOfFirst { it.id == n } }?.takeIf { it >= 0 } ?: manual.size
            manual.add(at, moved)
            Ordering.renumber(manual).filter { (tid, o) -> s.todos[tid]?.order != o }
        }
        val now = clock()
        val state = store.update { st ->
            var out = st
            for ((tid, o) in newOrders) {
                val t = out.todos[tid] ?: continue
                out = out.copy(todos = out.todos + (tid to t.copy(order = o, updatedAt = now))).withPending(tid, listOf(Field.ORDER))
            }
            out
        }
        newOrders.entries.chunked(400).forEach { chunk ->
            batch(familyId) { b ->
                for ((tid, o) in chunk) {
                    b.update(Refs.todos(db(), familyId).document(tid), Field.ORDER, o, Field.UPDATED_AT, FieldValue.serverTimestamp())
                }
            }
        }
        afterChange(state.settings.graceSeconds)
    }

    private fun writeTodo(familyId: String, id: String, changes: Map<String, Any?>) {
        val ref = Refs.todos(db(), familyId).document(id)
        batch(familyId) { b -> b.update(ref, changes + (Field.UPDATED_AT to FieldValue.serverTimestamp())) }
    }

    // ----- カテゴリ -----

    suspend fun addCategory(name: String) {
        val (uid, familyId, s) = session()
        val trimmed = name.trim().take(Limits.CATEGORY_NAME)
        require(trimmed.isNotEmpty())
        val ref = Refs.categories(db(), familyId).document()
        val order = (s.categories.values.maxOfOrNull { it.order } ?: -1.0) + 1.0
        store.update { it.copy(categories = it.categories + (ref.id to Category(ref.id, trimmed, order))) }
        batch(familyId) { b ->
            b.set(
                ref,
                mapOf(
                    "name" to trimmed,
                    "order" to order,
                    "deleting" to false,
                    "createdBy" to uid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
        }
        afterChange(s.settings.graceSeconds)
    }

    suspend fun renameCategory(id: String, name: String) {
        val (_, familyId, s) = session()
        val trimmed = name.trim().take(Limits.CATEGORY_NAME)
        val c = s.categories[id] ?: return
        if (trimmed.isEmpty() || trimmed == c.name || c.deleting) return
        store.update { it.copy(categories = it.categories + (id to c.copy(name = trimmed))) }
        batch(familyId) { b ->
            b.update(Refs.categories(db(), familyId).document(id), "name", trimmed, "updatedAt", FieldValue.serverTimestamp())
        }
        afterChange(s.settings.graceSeconds)
    }

    /** カテゴリを1つ上（delta = -1）か下（+1）へ。順番が重なっていたら全件を振り直す */
    suspend fun moveCategory(id: String, delta: Int) {
        val (_, familyId, s) = session()
        val list = s.sortedCategories.toMutableList()
        val from = list.indexOfFirst { it.id == id }
        val to = from + delta
        if (from < 0 || to !in list.indices) return
        list.add(to, list.removeAt(from))
        val newOrders = list.mapIndexed { i, c -> c.id to i.toDouble() }.filter { (cid, o) -> s.categories[cid]?.order != o }
        store.update { st ->
            st.copy(categories = st.categories + newOrders.mapNotNull { (cid, o) -> st.categories[cid]?.let { cid to it.copy(order = o) } })
        }
        batch(familyId) { b ->
            for ((cid, o) in newOrders) {
                // 削除中のカテゴリはルールで書き換えられないので、並べ替えからも外す
                if (s.categories[cid]?.deleting == true) continue
                b.update(Refs.categories(db(), familyId).document(cid), "order", o, "updatedAt", FieldValue.serverTimestamp())
            }
        }
        afterChange(s.settings.graceSeconds)
    }

    // ----- ニックネームと端末の設定 -----

    suspend fun changeNickname(name: String) {
        val (uid, familyId, s) = session()
        val trimmed = name.trim().take(Limits.NICKNAME)
        if (trimmed.isEmpty() || s.memberNames[uid] == trimmed) return
        store.update { it.copy(memberNames = it.memberNames + (uid to trimmed)) }
        val firestore = db()
        firestore.batch()
            .update(Refs.family(firestore, familyId), FieldPath.of("memberNames", uid), trimmed, "changedAt", FieldValue.serverTimestamp())
            .commit()
            .addOnFailureListener { Log.w(TAG, "nickname rejected: ${it.javaClass.simpleName}") }
        afterChange(s.settings.graceSeconds)
    }

    suspend fun setSortMode(mode: SortMode) {
        store.update { it.copy(settings = it.settings.copy(sortMode = mode)) }
        Widgets.updateAll(context)
    }

    suspend fun setGraceSeconds(seconds: Int) {
        store.update { it.copy(settings = it.settings.copy(graceSeconds = seconds.coerceIn(0, Limits.MAX_GRACE_SECONDS))) }
    }

    private suspend fun setLastCategory(categoryId: String) {
        store.update { it.copy(settings = it.settings.copy(lastCategoryId = categoryId)) }
    }

    suspend fun setWidgetTarget(appWidgetId: Int, target: ViewTarget) {
        store.update { it.copy(settings = it.settings.copy(widgetTargets = it.settings.widgetTargets + (appWidgetId to target))) }
        Widgets.updateAll(context)
    }

    suspend fun removeWidgets(appWidgetIds: IntArray) {
        store.update { it.copy(settings = it.settings.copy(widgetTargets = it.settings.widgetTargets - appWidgetIds.toSet())) }
    }

    companion object {
        private const val TAG = "TodoRepository"
    }
}
