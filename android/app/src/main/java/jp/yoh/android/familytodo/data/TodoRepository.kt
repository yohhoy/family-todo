package jp.yoh.android.familytodo.data

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.WriteBatch
import java.time.ZoneId
import jp.yoh.android.familytodo.notice.DueReminder
import jp.yoh.android.familytodo.notice.dueNoticeStarted
import jp.yoh.android.familytodo.sync.Work
import jp.yoh.android.familytodo.widget.Widgets

/** 新規登録の入力 */
data class NewTodo(
    val title: String,
    val categoryId: String,
    val assigneeUid: String? = null,
    val dueDate: String? = null,
    val important: Boolean = false,
    /** 共有から開いた追加シートでだけ入る（設計書6章） */
    val note: String = "",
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
    val done: Boolean? = null,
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

    /** 変えた項目だけを書き、updatedAt も進める（TODO とカテゴリで共通） */
    private fun WriteBatch.updateFields(ref: DocumentReference, changes: Map<String, Any?>) {
        update(ref, changes + (Field.UPDATED_AT to FieldValue.serverTimestamp()))
    }

    private suspend fun afterChange(graceSeconds: Int) {
        Work.scheduleNotify(context, graceSeconds)
        Widgets.updateAll(context)
    }

    // ----- TODO -----

    suspend fun addTodo(input: NewTodo): String {
        val (uid, familyId) = session()
        val title = input.title.trim().limit(Limits.TITLE)
        require(title.isNotEmpty())
        val ref = Refs.todos(db(), familyId).document()
        val now = clock()
        val state = store.update { s ->
            val todo = TodoItem(
                id = ref.id,
                categoryId = input.categoryId,
                title = title,
                note = input.note.trim().limit(Limits.NOTE),
                assigneeUid = input.assigneeUid,
                dueDate = input.dueDate,
                important = input.important,
                order = Ordering.orderForNew(s),
                createdBy = uid,
                createdAt = now,
                updatedAt = now,
            )
            s.withTodo(todo, listOf(Field.TITLE))
        }
        val todo = state.todos.getValue(ref.id)
        batch(familyId) { b -> b.set(ref, todo.toNewDocument()) }
        setLastCategory(input.categoryId)
        afterChange(state.settings.graceSeconds)
        return ref.id
    }

    /** 編集シートの変更を保存する。[fromHistory] は、履歴から開いたときに、履歴で読んだ内容（[editTarget]） */
    suspend fun editTodo(id: String, edit: TodoEdit, fromHistory: TodoItem? = null) {
        if (edit.isEmpty()) return
        val (_, familyId, before) = session()
        val old = before.editTarget(id, fromHistory) ?: return
        val changes = edit.changesFrom(old)
        if (changes.isEmpty()) return

        val now = clock()
        val state = store.update { s -> s.withEdit(id, changes, now, fromHistory) }
        writeTodo(familyId, id, changes + (changes[Field.DONE] as? Boolean)?.let(::doneFields).orEmpty())
        if (Field.CATEGORY_ID in changes) setLastCategory(changes[Field.CATEGORY_ID] as String)
        afterChange(state.settings.graceSeconds)
    }

    /** 完了と取り消し。猶予期間のあいだは元の位置に残す（設計書6章） */
    suspend fun toggleDone(id: String) = toggle(id, Field.DONE, { t, now -> t.toggledDone(now) }) { t -> doneFields(t.done) }

    /** 完了か未完了にするときに、サーバーに書く項目。完了時刻はサーバーの時刻にする（設計書14章） */
    private fun doneFields(done: Boolean): Map<String, Any?> =
        mapOf(Field.DONE to done, Field.DONE_AT to if (done) FieldValue.serverTimestamp() else null)

    /** 履歴の TODO を未完了に戻す（[withUndoneFromHistory]） */
    suspend fun undoneFromHistory(todo: TodoItem) {
        val (_, familyId) = session()
        val now = clock()
        var written = false
        val state = store.update { s ->
            val next = s.withUndoneFromHistory(todo, now)
            written = next != null
            next ?: s
        }
        if (!written) return
        writeTodo(familyId, todo.id, doneFields(false))
        afterChange(state.settings.graceSeconds)
    }

    /** 重要マークの切り替え。家族共通（設計書2章） */
    suspend fun toggleImportant(id: String) =
        toggle(id, Field.IMPORTANT, { t, now -> t.copy(important = !t.important, updatedAt = now) }) { t ->
            mapOf(Field.IMPORTANT to t.important)
        }

    /** 完了・重要の切り替え。切り替える前の値で猶予期間を付け、過ぎたらウィジェットを並べ直す */
    private suspend fun toggle(
        id: String,
        field: String,
        toggled: (todo: TodoItem, now: Long) -> TodoItem,
        changes: (TodoItem) -> Map<String, Any?>,
    ) {
        val (_, familyId) = session()
        val now = clock()
        var updated: TodoItem? = null
        val state = store.update { s ->
            val t = s.todos[id] ?: return@update s
            val u = toggled(t, now).also { updated = it }
            s.withGrace(t, now).withTodo(u, listOf(field))
        }
        val u = updated ?: return
        writeTodo(familyId, id, changes(u))
        Work.scheduleGraceExpiry(context, state.settings.graceSeconds)
        afterChange(state.settings.graceSeconds)
    }

    /** 削除は deleted と deletedAt を書き込む論理削除（設計書11章） */
    suspend fun deleteTodo(id: String) {
        val (_, familyId) = session()
        val state = store.update { s -> s.withDeleted(id) }
        writeTodo(familyId, id, mapOf(Field.DELETED to true, Field.DELETED_AT to FieldValue.serverTimestamp()))
        afterChange(state.settings.graceSeconds)
    }

    /** ドラッグでの並べ替え（[ordersAfterMove]） */
    suspend fun moveTodo(id: String, prevId: String?, nextId: String?) {
        val (_, familyId, s) = session()
        val newOrders = s.ordersAfterMove(id, prevId, nextId)
        if (newOrders.isEmpty()) return
        val now = clock()
        val state = store.update { st ->
            var out = st
            for ((tid, o) in newOrders) {
                val t = out.todos[tid] ?: continue
                out = out.withTodo(t.copy(order = o, updatedAt = now), listOf(Field.ORDER))
            }
            out
        }
        newOrders.entries.chunked(400).forEach { chunk ->
            batch(familyId) { b ->
                for ((tid, o) in chunk) b.updateFields(Refs.todos(db(), familyId).document(tid), mapOf(Field.ORDER to o))
            }
        }
        afterChange(state.settings.graceSeconds)
    }

    private fun writeTodo(familyId: String, id: String, changes: Map<String, Any?>) {
        val ref = Refs.todos(db(), familyId).document(id)
        batch(familyId) { b -> b.updateFields(ref, changes) }
    }

    // ----- カテゴリ -----

    suspend fun addCategory(name: String) {
        val (uid, familyId, s) = session()
        val trimmed = name.trim().limit(Limits.CATEGORY_NAME)
        require(trimmed.isNotEmpty())
        val ref = Refs.categories(db(), familyId).document()
        val order = (s.categories.values.maxOfOrNull { it.order } ?: -1.0) + 1.0
        store.update { it.withCategory(Category(ref.id, trimmed, order), listOf(CategoryField.NAME)) }
        batch(familyId) { b ->
            b.set(
                ref,
                mapOf(
                    CategoryField.NAME to trimmed,
                    CategoryField.ORDER to order,
                    CategoryField.DELETING to false,
                    CategoryField.CREATED_BY to uid,
                    CategoryField.CREATED_AT to FieldValue.serverTimestamp(),
                    CategoryField.UPDATED_AT to FieldValue.serverTimestamp(),
                ),
            )
        }
        afterChange(s.settings.graceSeconds)
    }

    suspend fun renameCategory(id: String, name: String) {
        val (_, familyId, s) = session()
        val trimmed = name.trim().limit(Limits.CATEGORY_NAME)
        val c = s.categories[id] ?: return
        if (trimmed.isEmpty() || trimmed == c.name || c.deleting) return
        store.update { st -> st.categories[id]?.let { st.withCategory(it.copy(name = trimmed), listOf(CategoryField.NAME)) } ?: st }
        batch(familyId) { b ->
            b.updateFields(Refs.categories(db(), familyId).document(id), mapOf(CategoryField.NAME to trimmed))
        }
        afterChange(s.settings.graceSeconds)
    }

    /** カテゴリを1つ上（delta = -1）か下（+1）へ。順番が重なっていたら全件を振り直す */
    suspend fun moveCategory(id: String, delta: Int) {
        val (_, familyId, s) = session()
        val newOrders = s.categoryOrdersAfterMove(id, delta)
        if (newOrders.isEmpty()) return
        // 削除中のカテゴリはルールで書き換えられないので、サーバーには書かず、未送信にも記録しない
        val written = newOrders.filterKeys { s.categories[it]?.deleting != true }
        store.update { st ->
            newOrders.entries.fold(st) { acc, (cid, o) ->
                val c = acc.categories[cid]?.copy(order = o) ?: return@fold acc
                if (cid in written) acc.withCategory(c, listOf(CategoryField.ORDER)) else acc.copy(categories = acc.categories + (cid to c))
            }
        }
        batch(familyId) { b ->
            for ((cid, o) in written) b.updateFields(Refs.categories(db(), familyId).document(cid), mapOf(CategoryField.ORDER to o))
        }
        afterChange(s.settings.graceSeconds)
    }

    // ----- ニックネームと端末の設定 -----

    suspend fun changeNickname(name: String) {
        val (uid, familyId, s) = session()
        val trimmed = name.trim().limit(Limits.NICKNAME)
        if (trimmed.isEmpty() || s.memberNames[uid] == trimmed) return
        store.update { it.copy(memberNames = it.memberNames + (uid to trimmed)) }
        val firestore = db()
        firestore.batch()
            .update(Refs.family(firestore, familyId), FieldPath.of("memberNames", uid), trimmed, "changedAt", FieldValue.serverTimestamp())
            .commit()
            .addOnFailureListener { Log.w(TAG, "nickname rejected: ${it.javaClass.simpleName}") }
        afterChange(s.settings.graceSeconds)
    }

    /** Workers がカテゴリを削除したあと、そのカテゴリへの未送信の記録を消す（自分で消したので、突き合わせの対象にしない） */
    suspend fun forgetCategoryChanges(id: String) {
        store.update { it.copy(pendingCategories = it.pendingCategories - id, pendingCategorySeq = it.pendingCategorySeq - id) }
    }

    private suspend fun updateSettings(change: (DeviceSettings) -> DeviceSettings) {
        store.update { it.copy(settings = change(it.settings)) }
    }

    /** [target] のタブと、同じ対象のウィジェットの並べ方（設計書7章） */
    suspend fun setSortMode(target: ViewTarget, mode: SortMode) {
        store.update { it.withSortMode(target, mode) }
        Widgets.updateAll(context)
    }

    suspend fun setGraceSeconds(seconds: Int) {
        updateSettings { it.copy(graceSeconds = seconds.coerceIn(0, Limits.MAX_GRACE_SECONDS)) }
    }

    private suspend fun setLastCategory(categoryId: String) {
        updateSettings { it.copy(lastCategoryId = categoryId) }
    }

    suspend fun setWidgetTarget(appWidgetId: Int, target: ViewTarget) {
        updateSettings { it.copy(widgetTargets = it.widgetTargets + (appWidgetId to target)) }
        Widgets.updateAll(context)
    }

    /** すべてのウィジェットの背景の透過度（設計書5章） */
    suspend fun setWidgetTransparency(percent: Int) {
        updateSettings { it.copy(widgetTransparency = normalizeWidgetTransparency(percent)) }
        Widgets.updateAll(context)
    }

    /** 昨日・今日・明日の日付を言葉で出すか（設計書7章）。ウィジェットの期限日にも使う */
    suspend fun setRelativeDays(on: Boolean) {
        updateSettings { it.copy(relativeDays = on) }
        Widgets.updateAll(context)
    }

    /** 期限のお知らせのオン／オフと時刻（設計書9章）。その時刻を今日すでに過ぎていれば、翌日から出す */
    suspend fun setDueNotice(on: Boolean, hour: Int) {
        store.update {
            it.copy(settings = it.settings.copy(dueNotice = on, dueNoticeHour = hour.coerceIn(Limits.MIN_NOTICE_HOUR, Limits.MAX_NOTICE_HOUR)))
                .dueNoticeStarted(clock(), ZoneId.systemDefault())
        }
        DueReminder.run(context)
    }

    suspend fun setAssignedNotice(on: Boolean) {
        updateSettings { it.copy(assignedNotice = on) }
    }

    suspend fun setNoticePermissionAsked() {
        updateSettings { it.copy(noticePermissionAsked = true) }
    }

    suspend fun removeWidgets(appWidgetIds: IntArray) {
        updateSettings { it.copy(widgetTargets = it.widgetTargets - appWidgetIds.toSet()) }
    }

    companion object {
        private const val TAG = "TodoRepository"
    }
}
