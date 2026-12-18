package jp.yoh.android.familytodo.sync

import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.CategoryField
import jp.yoh.android.familytodo.data.DeviceSettings
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.data.withCategory
import jp.yoh.android.familytodo.data.withPending
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 送信のあと、未送信だった操作をサーバーの内容と突き合わせる（NotifyWorker） */
class ReconcileTest {
    private val base = TodoItem(id = "t1", categoryId = "c1", title = "牛乳", order = 1.0)

    @Test
    fun acceptedChangeIsNotLostAndTakesTheServerCopy() {
        val local = base.copy(title = "牛乳2本", updatedAt = 1)
        val server = local.copy(updatedAt = 99)
        val r = reconcile(setOf(Field.TITLE), local, server)
        assertFalse(r.lost)
        assertEquals(server, r.todo)
    }

    @Test
    fun rejectedOrOverwrittenChangeIsLost() {
        // 自分は題名を変えたが、サーバーは元のまま（拒否されたか、ほかの人が上書きした）
        val r = reconcile(setOf(Field.TITLE), base.copy(title = "牛乳2本"), base)
        assertTrue(r.lost)
        assertEquals(base, r.todo) // 端末内はサーバーの内容に戻す
    }

    @Test
    fun onlyTheFieldsIChangedAreCompared() {
        // ほかの人が別の項目（メモ）を変えていても、自分の変更（重要）が残っていれば失われていない
        val local = base.copy(important = true)
        val server = base.copy(important = true, note = "低脂肪")
        assertFalse(reconcile(setOf(Field.IMPORTANT), local, server).lost)
    }

    @Test
    fun everyComparedFieldIsChecked() {
        val changed = mapOf(
            Field.TITLE to base.copy(title = "x"),
            Field.NOTE to base.copy(note = "x"),
            Field.CATEGORY_ID to base.copy(categoryId = "c2"),
            Field.ASSIGNEE to base.copy(assigneeUid = "u2"),
            Field.DUE_DATE to base.copy(dueDate = "2026-12-24"),
            Field.IMPORTANT to base.copy(important = true),
            Field.ORDER to base.copy(order = 2.0),
            Field.DONE to base.copy(done = true, doneBy = "u1", doneAt = 1),
        )
        for ((field, local) in changed) {
            assertTrue(field, reconcile(setOf(field), local, base).lost)
            assertFalse(field, reconcile(setOf(field), local, local).lost)
        }
    }

    @Test
    fun bothCompletingTheSameTodoIsNotReported() {
        val mine = base.copy(done = true, doneBy = "me", doneAt = 10)
        val theirs = base.copy(done = true, doneBy = "papa", doneAt = 5)
        val r = reconcile(setOf(Field.DONE), mine, theirs)
        assertFalse(r.lost)
        assertEquals("papa", r.todo?.doneBy) // 完了者はサーバー（先に完了した人）に合わせる
    }

    @Test
    fun bothCompletingStillReportsOtherLostFields() {
        val mine = base.copy(done = true, doneBy = "me", important = true)
        val theirs = base.copy(done = true, doneBy = "papa", important = false)
        assertTrue(reconcile(setOf(Field.DONE, Field.IMPORTANT), mine, theirs).lost)
        val theirsImportant = theirs.copy(important = true)
        assertFalse(reconcile(setOf(Field.DONE, Field.IMPORTANT), mine, theirsImportant).lost)
    }

    @Test
    fun undoneByMeButDoneOnServerIsLost() {
        // 自分は完了を取り消したが、サーバーでは完了のまま
        val r = reconcile(setOf(Field.DONE), base, base.copy(done = true, doneBy = "papa"))
        assertTrue(r.lost)
    }

    @Test
    fun changeToADeletedTodoIsLostAndTheTodoIsDropped() {
        val local = base.copy(title = "牛乳2本")
        for (server in listOf(null, base.copy(deleted = true))) {
            val r = reconcile(setOf(Field.TITLE), local, server)
            assertTrue(r.lost)
            assertNull(r.todo)
        }
    }

    @Test
    fun myOwnDeletionIsNotLost() {
        // 削除した TODO は端末内に無い（local = null）
        for (server in listOf(null, base.copy(deleted = true))) {
            val r = reconcile(setOf(Field.DELETED), null, server)
            assertFalse(r.lost)
            assertNull(r.todo)
        }
        // 完了してから削除した場合も同じ
        assertFalse(reconcile(setOf(Field.DONE, Field.DELETED), null, null).lost)
    }

    @Test
    fun rejectedDeletionIsLostAndTheTodoComesBack() {
        val r = reconcile(setOf(Field.DELETED), null, base)
        assertTrue(r.lost)
        assertEquals(base, r.todo)
    }

    @Test
    fun todoAlreadyGoneLocallyIsNotLost() {
        // 端末内から除かれた後（取得で消えたなど）は、表示していないので知らせない
        assertFalse(reconcile(setOf(Field.TITLE), null, null).lost)
        assertFalse(reconcile(setOf(Field.TITLE), null, base).lost)
    }

    // ----- カテゴリ -----

    private val shop = Category("c1", "買い物", 1.0)
    private val renamed = LocalState(
        categories = mapOf("c1" to shop.copy(name = "スーパー")),
        settings = DeviceSettings(widgetTargets = mapOf(1 to ViewTarget.OfCategory("c1"))),
    )

    @Test
    fun acceptedCategoryChangeIsNotLost() {
        val server = shop.copy(name = "スーパー", order = 2.0) // 順番はほかの人が変えた
        val (s, lost) = renamed.withReconciledCategory("c1", setOf(CategoryField.NAME), server)
        assertFalse(lost)
        assertEquals(server, s.categories["c1"])
        assertEquals(ViewTarget.OfCategory("c1"), s.settings.widgetTargets[1])
    }

    @Test
    fun rejectedCategoryChangeIsLostAndReverted() {
        // 削除処理中のカテゴリは名前を変えられない
        val server = shop.copy(deleting = true)
        val (s, lost) = renamed.withReconciledCategory("c1", setOf(CategoryField.NAME), server)
        assertTrue(lost)
        assertEquals(server, s.categories["c1"])
        // 並べ替えが拒否された
        assertTrue(renamed.withReconciledCategory("c1", setOf(CategoryField.ORDER), shop.copy(order = 9.0)).second)
    }

    @Test
    fun changeToADeletedCategoryIsLostAndTheCategoryIsDropped() {
        val (s, lost) = renamed.withReconciledCategory("c1", setOf(CategoryField.NAME), null)
        assertTrue(lost)
        assertTrue(s.categories.isEmpty())
        assertEquals(ViewTarget.All, s.settings.widgetTargets[1])
        // すでに端末内に無ければ知らせない
        assertFalse(s.withReconciledCategory("c1", setOf(CategoryField.NAME), null).second)
    }

    @Test
    fun keepsOperationsMadeWhileChecking() {
        val c2 = Category("c2", "家")
        val checked = LocalState()
            .withPending("a", listOf(Field.DONE))
            .withPending("b", listOf(Field.TITLE))
            .withPending("same", listOf(Field.DONE))
            .withCategory(shop, listOf(CategoryField.NAME))
            .withCategory(c2, listOf(CategoryField.NAME))
        val s = checked
            .withPending("b", listOf(Field.NOTE)) // 確かめている間にメモも変えた → 残す
            .withPending("same", listOf(Field.DONE)) // 同じ項目をもう一度変えた → 残す
            .withPending("c", listOf(Field.IMPORTANT)) // 確かめている間の新しい操作 → 残す
            .withCategory(c2, listOf(CategoryField.NAME))
            .withoutChecked(checked)
        assertEquals(setOf("b", "same", "c"), s.pending.keys)
        assertEquals(s.pending.keys, s.pendingSeq.keys)
        assertEquals(setOf("c2"), s.pendingCategories.keys)
        assertEquals(s.pendingCategories.keys, s.pendingCategorySeq.keys)
    }

    @Test
    fun recordsFromBeforeSequenceNumbersAreForgottenOnceChecked() {
        // 番号の無い古い版の記録も、確かめたら消す。確かめている間に操作があれば残す
        val old = LocalState(pending = mapOf("a" to setOf(Field.DONE), "b" to setOf(Field.DONE)))
        val s = old.withPending("b", listOf(Field.DONE)).withoutChecked(old)
        assertEquals(setOf("b"), s.pending.keys)
    }
}
