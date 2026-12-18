package jp.yoh.android.familytodo.sync

import java.time.LocalDate
import java.time.ZoneId
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.GraceMark
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
import jp.yoh.android.familytodo.data.TodoItem
import org.junit.Assert.assertEquals
import org.junit.Test

/** 取得のたびに行う端末内の整理（昨日以前の完了と、切れた猶予期間を除く） */
class PruneTest {
    // 時計とタイムゾーンは固定する（日付が変わる瞬間に実行しても結果が変わらないように）
    private val zone = ZoneId.of("Asia/Tokyo")
    private val startOfToday = Ordering.startOfDay(LocalDate.of(2026, 12, 18), zone)
    private val now = startOfToday + 10 * 3600_000L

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
        ).pruned(now, zone)
        assertEquals(setOf("open", "today"), s.todos.keys)
    }

    @Test
    fun keepsOldCompletedTodosWithUnsentChanges() {
        // 未送信の操作がある間は、サーバーと突き合わせるまで残す
        val s = LocalState(
            todos = mapOf("old" to todo("old", startOfToday - 1)),
            pending = mapOf("old" to setOf(Field.DONE)),
        ).pruned(now, zone)
        assertEquals(setOf("old"), s.todos.keys)
    }

    @Test
    fun todayIsTheDateOfNowInTheGivenZone() {
        // 東京の 12/18 0:30 は UTC ではまだ 12/17。東京で数えれば、東京の 12/18 0:10 の完了は今日
        val justAfterMidnight = startOfToday + 30 * 60_000L
        val s = LocalState(todos = mapOf("t" to todo("t", startOfToday + 10 * 60_000L)))
        assertEquals(setOf("t"), s.pruned(justAfterMidnight, zone).todos.keys)
        // 翌日の東京では昨日の完了なので消える
        assertEquals(emptySet<String>(), s.pruned(justAfterMidnight + 24 * 3600_000L, zone).todos.keys)
    }

    @Test
    fun dropsExpiredGraceMarks() {
        fun mark(until: Long) = GraceMark(until = until, sortDone = false, sortImportant = false, sortDoneAt = null)
        val s = LocalState(grace = mapOf("live" to mark(now + 1), "expired" to mark(now))).pruned(now, zone)
        assertEquals(setOf("live"), s.grace.keys)
    }
}
