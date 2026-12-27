package jp.yoh.android.familytodo.notice

import java.time.LocalDateTime
import java.time.ZoneId
import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.DeviceSettings
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.SortMode
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget
import jp.yoh.android.familytodo.data.withSortMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** お知らせを出すかどうかと、その中身（設計書9章・15章） */
class NoticesTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val today = "2026-12-18"

    private fun at(hour: Int, minute: Int = 0, day: Int = 18) =
        LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun todo(
        id: String,
        due: String? = today,
        assignee: String? = "me",
        done: Boolean = false,
        important: Boolean = false,
        order: Double = 0.0,
        createdBy: String = "papa",
        createdAt: Long = 0,
        deleted: Boolean = false,
    ) = TodoItem(
        id = id, categoryId = "c1", title = id, dueDate = due, assigneeUid = assignee, done = done, doneAt = if (done) at(7) else null,
        important = important, order = order, createdBy = createdBy, createdAt = createdAt, deleted = deleted,
    )

    private fun state(vararg todos: TodoItem) =
        LocalState(uid = "me", familyId = "f1", cursor = 100, dueCheckedOn = "2026-12-17", todos = todos.associateBy { it.id })

    private fun LocalState.digest() = dueDigest(at(8), zone, naturalOrder())

    // ----- 期限のお知らせの中身 -----

    @Test
    fun digestHasMyAndUnassignedTodosDueTodayInListOrder() {
        val d = state(
            todo("other", order = 1.0),
            todo("unassigned", assignee = null, order = 0.0),
            todo("important", important = true, order = 9.0),
            todo("papa", assignee = "papa"),
            todo("done", done = true),
            todo("deleted", deleted = true),
            todo("tomorrow", due = "2026-12-19"),
            todo("noDue", due = null),
            todo("overdue", due = "2026-12-17"),
            todo("overduePapa", due = "2026-12-17", assignee = "papa"),
        ).digest()!!
        assertEquals(listOf("important", "unassigned", "other"), d.todos.map { it.id })
        assertNull("割当者は元のまま", d.todos[1].assigneeUid)
        assertEquals(1, d.overdue)
    }

    @Test
    fun digestUsesTheSortModeOfTheMineTab() {
        val s = state(todo("a", order = 0.0), todo("b", order = 1.0))
            .copy(categories = mapOf("c1" to Category("c1", "買物")))
            .withSortMode(ViewTarget.OfCategory("c1"), SortMode.TITLE_DESC)
        assertEquals(listOf("a", "b"), s.digest()!!.todos.map { it.id })
        assertEquals(listOf("b", "a"), s.withSortMode(ViewTarget.Mine, SortMode.TITLE_DESC).digest()!!.todos.map { it.id })
    }

    @Test
    fun noDigestWhenOnlyOverdueOrNotInFamily() {
        assertNull(state(todo("overdue", due = "2026-12-17")).digest())
        assertNull(state(todo("a")).copy(familyId = null).digest())
        assertNull(state(todo("a")).copy(notMember = true).digest())
        assertNull(state(todo("a", assignee = null)).copy(uid = null).digest())
    }

    // ----- 期限のお知らせの時刻 -----

    @Test
    fun noticeComesOnceADayAfterTheHour() {
        val s = state()
        assertFalse(s.isDueNoticeTime(at(7, 59), zone))
        assertTrue(s.isDueNoticeTime(at(8), zone))
        assertTrue("電源が切れていて遅れても、その日のうちは出す", s.isDueNoticeTime(at(23), zone))
        assertEquals(at(8), s.nextDueNoticeAt(at(6), zone))

        val checked = s.dueChecked(at(8, 30), zone)
        assertFalse(checked.isDueNoticeTime(at(9), zone))
        assertEquals(at(8, day = 19), checked.nextDueNoticeAt(at(9), zone))
        assertTrue(checked.isDueNoticeTime(at(8, day = 19), zone))
    }

    @Test
    fun noNoticeWhenTurnedOff() {
        assertFalse(state().copy(settings = DeviceSettings(dueNotice = false)).isDueNoticeTime(at(9), zone))
    }

    @Test
    fun startingAfterTheHourWaitsUntilTomorrow() {
        val fresh = LocalState()
        assertFalse(fresh.dueNoticeStarted(at(9), zone).isDueNoticeTime(at(10), zone))
        assertTrue(fresh.dueNoticeStarted(at(7), zone).isDueNoticeTime(at(8), zone))
        // 今日の判定が済んでいるときに、あとの時刻へ変えても、今日はもう出さない
        val changed = state().dueChecked(at(8), zone).copy(settings = DeviceSettings(dueNoticeHour = 20)).dueNoticeStarted(at(10), zone)
        assertFalse(changed.isDueNoticeTime(at(20), zone))
        assertEquals(at(20, day = 19), changed.nextDueNoticeAt(at(10), zone))
    }

    // ----- 担当のお知らせ -----

    private fun assigned(before: LocalState, vararg after: TodoItem) =
        newlyAssigned(before, before.copy(todos = after.associateBy { it.id })).map { it.id }

    @Test
    fun findsTodosTheFamilyAssignedToMe() {
        val before = state(todo("changed", assignee = "papa"), todo("unset", assignee = null), todo("already"))
        assertEquals(
            listOf("changed", "unset", "new"),
            assigned(before, todo("changed"), todo("unset"), todo("already").copy(title = "編集"), todo("new", createdAt = 100)),
        )
    }

    @Test
    fun ignoresOwnOldAndFinishedTodos() {
        val before = state(todo("a", assignee = null), todo("mine"))
        assertEquals("自分が追加した", emptyList<String>(), assigned(before, todo("own", createdBy = "me", createdAt = 200)))
        assertEquals("古い TODO が未完了に戻された", emptyList<String>(), assigned(before, todo("old", createdAt = 99)))
        assertEquals("完了済", emptyList<String>(), assigned(before, todo("a", done = true)))
        assertEquals("ほかの人の担当になった", emptyList<String>(), assigned(before, todo("mine", assignee = "papa")))
        assertEquals("初回の取得", emptyList<String>(), assigned(before.copy(cursor = null), todo("a")))
    }

    @Test
    fun reconcileFindsAssignmentUnlessIChangedTheAssignee() {
        val local = todo("a", assignee = null)
        assertTrue(assignedByReconcile(setOf(Field.TITLE), local, todo("a"), "me"))
        assertFalse("自分の変更が拒否されて戻った", assignedByReconcile(setOf(Field.ASSIGNEE), local, todo("a"), "me"))
        assertFalse(assignedByReconcile(setOf(Field.TITLE), todo("a"), todo("a"), "me"))
        assertFalse(assignedByReconcile(setOf(Field.TITLE), local, null, "me"))
    }
}
