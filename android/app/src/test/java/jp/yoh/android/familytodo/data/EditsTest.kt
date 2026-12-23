package jp.yoh.android.familytodo.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 端末での操作で、端末内をどう変え、どの項目をサーバーに書くか（TodoRepository） */
class EditsTest {
    private val old = TodoItem(
        id = "t1", categoryId = "c1", title = "牛乳", note = "1本",
        assigneeUid = "papa", dueDate = "2026-12-20", important = false, updatedAt = 1,
    )

    // ----- 編集 -----

    @Test
    fun editWritesOnlyTheChangedFields() {
        val edit = TodoEdit(title = "牛乳", note = "2本", categoryId = "c1", important = true)
        assertEquals(mapOf(Field.NOTE to "2本", Field.IMPORTANT to true), edit.changesFrom(old))
    }

    @Test
    fun closingTheSheetWithoutChangesWritesNothing() {
        // 全項目の値を渡しても、変わっていなければ何も書かない
        val asShown = TodoEdit(
            title = old.title, note = old.note, categoryId = old.categoryId,
            assigneeUid = old.assigneeUid, clearAssignee = false,
            dueDate = old.dueDate, clearDueDate = false, important = old.important,
        )
        assertTrue(asShown.changesFrom(old).isEmpty())
        val none = old.copy(assigneeUid = null, dueDate = null)
        val noneShown = asShown.copy(assigneeUid = null, clearAssignee = true, dueDate = null, clearDueDate = true)
        assertTrue(noneShown.changesFrom(none).isEmpty())
    }

    @Test
    fun familyChangesWhileTheSheetIsOpenAreNotWrittenBack() {
        // シートを開いている間に、家族がメモ以外のすべての項目を変えた
        val current = old.copy(title = "豆乳", categoryId = "c2", assigneeUid = null, dueDate = null, important = true)
        val sheet = TodoEdit(
            title = old.title, note = "2本", categoryId = old.categoryId,
            assigneeUid = old.assigneeUid, clearAssignee = false,
            dueDate = old.dueDate, clearDueDate = false, important = old.important,
        )
        // 書くのは自分が変えたメモだけ
        assertEquals(mapOf(Field.NOTE to "2本"), sheet.changedSince(old).changesFrom(current))
        // 題名の前後に空白が付いただけなら、変えていないのと同じ
        assertTrue(sheet.copy(title = " 牛乳 ", note = old.note).changedSince(old).isEmpty())
        // もともと無かった割当者と期限日を、開いている間に家族が付けた
        val none = old.copy(assigneeUid = null, dueDate = null)
        val noneSheet = sheet.copy(note = old.note, assigneeUid = null, clearAssignee = true, dueDate = null, clearDueDate = true)
        assertTrue(noneSheet.changedSince(none).isEmpty())
    }

    @Test
    fun everyFieldChangedInTheSheetIsKept() {
        val set = TodoEdit(
            title = "卵", note = "", categoryId = "c2", assigneeUid = "me", dueDate = "2026-12-24", important = true,
        )
        assertEquals(set, set.changedSince(old))
        val cleared = TodoEdit(clearAssignee = true, clearDueDate = true)
        assertEquals(cleared, cleared.changedSince(old))
    }

    @Test
    fun titleIsTrimmedCutAndNeverEmptied() {
        assertEquals(mapOf(Field.TITLE to "卵"), TodoEdit(title = "  卵 ").changesFrom(old))
        assertTrue(TodoEdit(title = "   ").changesFrom(old).isEmpty())
        assertTrue(TodoEdit(title = " 牛乳 ").changesFrom(old).isEmpty())
        val long = "あ".repeat(Limits.TITLE + 5)
        assertEquals("あ".repeat(Limits.TITLE), TodoEdit(title = long).changesFrom(old)[Field.TITLE])
    }

    @Test
    fun noteIsCutButMayBeEmptied() {
        assertEquals(mapOf(Field.NOTE to ""), TodoEdit(note = "").changesFrom(old))
        val long = "x".repeat(Limits.NOTE + 1)
        assertEquals(Limits.NOTE, (TodoEdit(note = long).changesFrom(old)[Field.NOTE] as String).length)
    }

    @Test
    fun emojiAcrossTheLimitIsDroppedWhole() {
        // 絵文字は2文字分に数える。上限をまたぐときに半分だけ残すと、壊れた文字になる
        val a = "あ".repeat(9)
        assertEquals(a, "$a🛒".limit(10))
        assertEquals("$a🛒", "$a🛒い".limit(11))
        assertEquals("", "🛒".limit(1))
        assertEquals("あ", "あ".limit(10))
        val title = "あ".repeat(Limits.TITLE - 1)
        val note = "い".repeat(Limits.NOTE - 1)
        assertEquals(
            mapOf(Field.TITLE to title, Field.NOTE to note),
            TodoEdit(title = "$title🛒", note = "$note🛒").changesFrom(old),
        )
    }

    @Test
    fun assigneeAndDueDateCanBeSetOrCleared() {
        assertEquals(mapOf(Field.ASSIGNEE to "me"), TodoEdit(assigneeUid = "me").changesFrom(old))
        val cleared = TodoEdit(clearAssignee = true, clearDueDate = true).changesFrom(old)
        assertEquals(mapOf(Field.ASSIGNEE to null, Field.DUE_DATE to null), cleared)
        // もともと無いものを外しても書かない
        val none = old.copy(assigneeUid = null, dueDate = null)
        assertTrue(TodoEdit(clearAssignee = true, clearDueDate = true).changesFrom(none).isEmpty())
        assertEquals(mapOf(Field.DUE_DATE to "2026-12-24"), TodoEdit(dueDate = "2026-12-24").changesFrom(none))
    }

    @Test
    fun changesAreAppliedLocally() {
        val changes = TodoEdit(title = "卵", categoryId = "c2", clearAssignee = true, important = true).changesFrom(old)
        val t = old.withChanges(changes, now = 99)
        assertEquals(old.copy(title = "卵", categoryId = "c2", assigneeUid = null, important = true, updatedAt = 99), t)
        // 変えていない項目（メモ、期限日）は残る
        assertEquals("1本", t.note)
        assertEquals("2026-12-20", t.dueDate)
    }

    @Test
    fun doneInTheSheetIsWrittenOnlyWhenItChanged() {
        val done = old.copy(done = true, doneAt = 10)
        assertEquals(mapOf(Field.DONE to true), TodoEdit(done = true).changedSince(old).changesFrom(old))
        assertEquals(mapOf(Field.DONE to false), TodoEdit(done = false).changedSince(done).changesFrom(done))
        // 開いたときの状態に戻して閉じれば、何も書かない
        assertTrue(TodoEdit(done = true).changedSince(done).isEmpty())
        // 開いている間に家族が完了にした。触っていなければ戻さず、自分も完了にしていれば二重に書かない
        assertTrue(TodoEdit(done = false).changedSince(old).isEmpty())
        assertTrue(TodoEdit(done = true).changedSince(old).changesFrom(done).isEmpty())
    }

    @Test
    fun doneInTheSheetRecordsWhenAndMovesAtOnce() {
        val s = LocalState(todos = mapOf("t1" to old)).withGrace(old, now = 1_000)
        assertTrue("t1" in s.grace)
        val done = s.withEdit("t1", mapOf(Field.DONE to true), now = 2_000)
        assertEquals(old.copy(done = true, doneAt = 2_000, updatedAt = 2_000), done.todos["t1"])
        assertEquals(setOf(Field.DONE), done.pending["t1"])
        // 一覧で付いた猶予期間が残っていても、その場に残さない
        assertFalse("t1" in done.grace)
        assertFalse("t1" in s.withEdit("t1", mapOf(Field.IMPORTANT to true), now = 2_000).grace)
        // 完了と関係のない編集では、完了時刻も猶予期間も変えない
        val noted = done.copy(grace = s.grace).withEdit("t1", mapOf(Field.NOTE to "2本"), now = 3_000)
        assertEquals(2_000L, noted.todos.getValue("t1").doneAt)
        assertTrue("t1" in noted.grace)
        val undone = done.withEdit("t1", mapOf(Field.DONE to false), now = 4_000).todos.getValue("t1")
        assertFalse(undone.done)
        assertNull(undone.doneAt)
        // 先に削除された TODO には何もしない
        assertSame(s, s.withEdit("gone", mapOf(Field.DONE to true), now = 2_000))
    }

    @Test
    fun pendingFieldsAccumulate() {
        val s = LocalState().withPending("t1", listOf(Field.TITLE)).withPending("t1", listOf(Field.DONE, Field.TITLE))
            .withPending("t2", listOf(Field.ORDER))
        assertEquals(mapOf("t1" to setOf(Field.TITLE, Field.DONE), "t2" to setOf(Field.ORDER)), s.pending)
    }

    // ----- 完了と猶予期間 -----

    @Test
    fun togglingDoneRecordsWhenAndUndoClearsIt() {
        val done = old.toggledDone(now = 50)
        assertTrue(done.done)
        assertEquals(50L, done.doneAt)
        val undone = done.toggledDone(now = 60)
        assertFalse(undone.done)
        assertNull(undone.doneAt)
        assertEquals(60L, undone.updatedAt)
    }

    /** 昨日以前の完了は端末内に無いので、履歴で読んだ内容から戻す（設計書6章） */
    @Test
    fun undoingFromHistoryBringsTheTodoBackWithItsOtherFields() {
        val done = old.copy(done = true, doneAt = 100, important = true, order = 3.0)
        val s = LocalState(uid = "mama").withUndoneFromHistory(done, now = 500)!!
        assertEquals(done.copy(done = false, doneAt = null, updatedAt = 500), s.todos["t1"])
        assertEquals(setOf(Field.DONE), s.pending["t1"])
    }

    @Test
    fun undoingFromHistoryKeepsUnsentLocalChangesAndEndsTheGrace() {
        val done = old.copy(done = true, doneAt = 100)
        val local = LocalState(uid = "mama", grace = mapOf("t1" to GraceMark(9_999, false, false, null)))
            .withTodo(done.copy(title = "豆乳"), listOf(Field.TITLE))
        val s = local.withUndoneFromHistory(done, now = 500)!!
        assertEquals("豆乳", s.todos.getValue("t1").title)
        assertFalse(s.todos.getValue("t1").done)
        assertEquals(setOf(Field.TITLE, Field.DONE), s.pending["t1"])
        assertTrue(s.grace.isEmpty())
    }

    @Test
    fun undoingFromHistoryDoesNotReviveATodoDeletedHere() {
        val s = LocalState(uid = "mama").withPending("t1", listOf(Field.DELETED))
        assertNull(s.withUndoneFromHistory(old.copy(done = true), now = 500))
    }

    @Test
    fun editingFromHistoryBringsInTodosNotOnThisDevice() {
        val done = old.copy(done = true, doneAt = 100)
        val s = LocalState(uid = "mama").withEdit("t1", mapOf(Field.NOTE to "2本"), now = 500, fromHistory = done)
        assertEquals(done.copy(note = "2本", updatedAt = 500), s.todos["t1"])
        assertEquals(setOf(Field.NOTE), s.pending["t1"])
        // 端末内にあれば、未送信の変更を含むそちらを使う
        val local = LocalState(uid = "mama").withTodo(done.copy(title = "豆乳"), listOf(Field.TITLE))
        val both = local.withEdit("t1", mapOf(Field.NOTE to "2本"), now = 500, fromHistory = done)
        assertEquals("豆乳", both.todos.getValue("t1").title)
        assertEquals(setOf(Field.TITLE, Field.NOTE), both.pending["t1"])
    }

    @Test
    fun deletingFromHistoryIsRecordedAndNotRevivedByAnEdit() {
        val done = old.copy(done = true, doneAt = 100)
        val s = LocalState(uid = "mama").withDeleted("t1") // 端末内に無くても、突き合わせのために記録する
        assertEquals(setOf(Field.DELETED), s.pending["t1"])
        assertNull(s.editTarget("t1", done))
        assertSame(s, s.withEdit("t1", mapOf(Field.NOTE to "2本"), now = 500, fromHistory = done))
        val local = LocalState(todos = mapOf("t1" to old)).withGrace(old, now = 1_000).withDeleted("t1")
        assertTrue(local.todos.isEmpty() && local.grace.isEmpty())
    }

    @Test
    fun graceIsAddedOnlyWhenEnabled() {
        val s = LocalState(settings = DeviceSettings(graceSeconds = 5)).withGrace(old, now = 1_000)
        assertEquals(6_000L, s.grace.getValue("t1").until)
        assertFalse(s.grace.getValue("t1").sortDone)
        val off = LocalState(settings = DeviceSettings(graceSeconds = 0))
        assertSame(off, off.withGrace(old, now = 1_000))
    }

    // ----- 並べ替え -----

    private fun todos(vararg orders: Pair<String, Double>) =
        LocalState(todos = orders.associate { (id, o) -> id to TodoItem(id = id, categoryId = "c1", title = id, order = o) })

    @Test
    fun moveWritesOnlyTheMovedTodoWhenThereIsRoom() {
        val s = todos("a" to 0.0, "b" to 1.0, "c" to 2.0)
        assertEquals(mapOf("c" to 0.5), s.ordersAfterMove("c", "a", "b"))
        assertEquals(mapOf("c" to -1.0), s.ordersAfterMove("c", null, "a")) // 先頭へ
        assertEquals(mapOf("a" to 3.0), s.ordersAfterMove("a", "c", null)) // 末尾へ
    }

    @Test
    fun moveRenumbersEverythingWhenThereIsNoRoom() {
        // a と b の order が同じなので、間に入れられない
        val s = todos("a" to 1.0, "b" to 1.0, "c" to 5.0, "d" to 7.0)
        val orders = s.ordersAfterMove("d", "a", "b")
        // 並びは a, d, b, c → 0, 1, 2, 3。値が変わるものだけ書く
        assertEquals(mapOf("a" to 0.0, "d" to 1.0, "b" to 2.0, "c" to 3.0), orders)
        // b と c の間に d を入れる: a, b, d, c → 0, 1, 2, 3。a と b は変わらないので書かない
        val partly = todos("a" to 0.0, "b" to 1.0, "c" to 1.0, "d" to 3.0)
        assertEquals(mapOf("d" to 2.0, "c" to 3.0), partly.ordersAfterMove("d", "b", "c"))
    }

    @Test
    fun movingAnUnknownTodoWritesNothing() {
        assertTrue(todos("a" to 0.0).ordersAfterMove("gone", "a", null).isEmpty())
    }

    @Test
    fun categoryMovesUpAndDownWithinBounds() {
        val s = LocalState(
            categories = listOf(Category("x", "X", 0.0), Category("y", "Y", 1.0), Category("z", "Z", 2.0))
                .associateBy { it.id },
        )
        assertEquals(mapOf("y" to 0.0, "x" to 1.0), s.categoryOrdersAfterMove("y", -1))
        assertEquals(mapOf("y" to 2.0, "z" to 1.0), s.categoryOrdersAfterMove("y", +1))
        assertTrue(s.categoryOrdersAfterMove("x", -1).isEmpty())
        assertTrue(s.categoryOrdersAfterMove("z", +1).isEmpty())
        assertTrue(s.categoryOrdersAfterMove("nope", +1).isEmpty())
    }

    @Test
    fun overlappingCategoryOrdersAreRenumbered() {
        // order が重なっていると名前順で並ぶ。動かすと全件を 0, 1, 2 に振り直す
        val s = LocalState(
            categories = listOf(Category("x", "A", 0.0), Category("y", "B", 0.0), Category("z", "C", 0.0))
                .associateBy { it.id },
        )
        assertEquals(mapOf("z" to 1.0, "y" to 2.0), s.categoryOrdersAfterMove("z", -1))
    }
}
