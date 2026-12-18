package jp.yoh.android.familytodo.sync

import java.time.LocalDate
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.GraceMark
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.TodoItem
import org.junit.Assert.assertEquals
import org.junit.Test

/** 取得のたびに行う端末内の整理（昨日以前の完了と、切れた猶予期間を除く） */
class PruneTest {
    private val startOfToday = Ordering.startOfDay(LocalDate.now())
    private val now = System.currentTimeMillis()

    private fun todo(id: String, doneAt: Long?) =
        TodoItem(id = id, categoryId = "c1", title = id, done = doneAt != null, doneAt = doneAt)

    @Test
    fun dropsOnlyTodosCompletedBeforeToday() {
        val s = LocalState(
            todos = listOf(
                todo("open", null),
                todo("today", startOfToday),
                todo("yesterday", startOfToday - 1),
            ).associateBy { it.id },
        ).pruned(now)
        assertEquals(setOf("open", "today"), s.todos.keys)
    }

    @Test
    fun keepsOldCompletedTodosWithUnsentChanges() {
        // 未送信の操作がある間は、サーバーと突き合わせるまで残す
        val s = LocalState(
            todos = mapOf("old" to todo("old", startOfToday - 1)),
            pending = mapOf("old" to setOf(Field.DONE)),
        ).pruned(now)
        assertEquals(setOf("old"), s.todos.keys)
    }

    @Test
    fun dropsExpiredGraceMarks() {
        fun mark(until: Long) = GraceMark(until = until, sortDone = false, sortImportant = false, sortDoneAt = null)
        val s = LocalState(grace = mapOf("live" to mark(now + 1), "expired" to mark(now))).pruned(now)
        assertEquals(setOf("live"), s.grace.keys)
    }
}
