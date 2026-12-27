package jp.yoh.android.familytodo.data

import java.text.Collator
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OrderingTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val today = LocalDate.of(2026, 12, 18)
    private val start = Ordering.startOfDay(today, zone)
    private val now = start + 10 * 3600_000L
    private val collator = Collator.getInstance(Locale.JAPANESE).let { c -> Comparator<String> { a, b -> c.compare(a, b) } }

    private fun todo(id: String, order: Double, vararg mods: (TodoItem) -> TodoItem): TodoItem =
        mods.fold(TodoItem(id = id, categoryId = "c1", title = id, order = order, createdAt = order.toLong())) { t, f -> f(t) }

    private fun state(vararg todos: TodoItem, grace: Map<String, GraceMark> = emptyMap()) =
        LocalState(uid = "me", todos = todos.associateBy { it.id }, grace = grace)

    private fun ids(s: LocalState, mode: SortMode = SortMode.MANUAL, target: ViewTarget = ViewTarget.OfCategory("c1")) =
        Ordering.rows(s.sorted(target to mode), target, today, now, collator, zone).map { it.todo.id }

    private fun LocalState.sorted(vararg modes: Pair<ViewTarget, SortMode>) = copy(settings = settings.copy(sortModes = mapOf(*modes)))

    /** 一覧、ウィジェット、お知らせは、どれもこの並びを使う（設計書7章） */
    @Test
    fun eachTargetUsesItsOwnSortMode() {
        val mods = arrayOf<(TodoItem) -> TodoItem>({ it.copy(important = true, assigneeUid = "me") })
        val c1 = ViewTarget.OfCategory("c1")
        // どの TODO も3つの対象のすべてに出る。「重要」は並べ方を選んでいないので手動順
        val s = state(todo("b", 1.0, *mods), todo("c", 2.0, *mods), todo("a", 3.0, *mods))
            .sorted(c1 to SortMode.TITLE_ASC, ViewTarget.Mine to SortMode.TITLE_DESC)
        fun shown(target: ViewTarget) = Ordering.rows(s, target, today, now, collator, zone).map { it.todo.id }
        assertEquals(listOf("a", "b", "c"), shown(c1))
        assertEquals(listOf("c", "b", "a"), shown(ViewTarget.Mine))
        assertEquals(listOf("b", "c", "a"), shown(ViewTarget.Important))
    }

    @Test
    fun groupsOverdueThenImportantThenOthersThenDoneToday() {
        val s = state(
            todo("other", 1.0),
            todo("important", 3.0, { it.copy(important = true) }),
            todo("overdue", 5.0, { it.copy(dueDate = "2026-12-17") }),
            todo("dueToday", 0.0, { it.copy(dueDate = "2026-12-18") }),
            todo("doneEarly", 2.0, { it.copy(done = true, doneAt = start + 1000) }),
            todo("doneLate", 4.0, { it.copy(done = true, doneAt = start + 2000) }),
            todo("doneYesterday", 6.0, { it.copy(done = true, doneAt = start - 1) }),
            todo("deleted", -1.0, { it.copy(deleted = true) }),
        )
        assertEquals(listOf("overdue", "important", "dueToday", "other", "doneLate", "doneEarly"), ids(s))
    }

    @Test
    fun overdueIsOldestFirstInEveryModeAndTheSameDayFollowsTheMode() {
        val s = state(
            todo("b", 0.0, { it.copy(dueDate = "2026-12-17") }),
            todo("a", 1.0, { it.copy(dueDate = "2026-12-17", important = true) }),
            todo("z", 2.0, { it.copy(dueDate = "2025-12-31") }),
            todo("m", 3.0, { it.copy(dueDate = "2026-12-09") }),
            // 期限切れでないものは、期限日では並べない
            todo("later", 4.0, { it.copy(dueDate = "2026-12-25") }),
            todo("soon", 5.0, { it.copy(dueDate = "2026-12-19") }),
        )
        assertEquals(listOf("z", "m", "b", "a", "later", "soon"), ids(s, SortMode.MANUAL))
        assertEquals(listOf("z", "m", "a", "b", "later", "soon"), ids(s, SortMode.TITLE_ASC))
        assertEquals(listOf("z", "m", "b", "a", "soon", "later"), ids(s, SortMode.TITLE_DESC))
    }

    @Test
    fun titleOrderUsesCollatorAndFallsBackToManual() {
        val s = state(
            todo("b", 1.0, { it.copy(title = "りんご") }),
            todo("a", 2.0, { it.copy(title = "あめ") }),
            todo("c", 0.5, { it.copy(title = "りんご") }),
        )
        assertEquals(listOf("a", "c", "b"), ids(s, SortMode.TITLE_ASC))
        assertEquals(listOf("c", "b", "a"), ids(s, SortMode.TITLE_DESC))
        assertEquals(listOf("c", "b", "a"), ids(s, SortMode.MANUAL))
    }

    @Test
    fun titleOrderIsDictionaryOrderNotCodePointOrder() {
        // 文字コード順なら "B" < "a"、「あめ」< 「アイス」。辞書順では逆になる
        val latin = state(todo("upper", 0.0, { it.copy(title = "B") }), todo("lower", 1.0, { it.copy(title = "a") }))
        assertEquals(listOf("lower", "upper"), ids(latin, SortMode.TITLE_ASC))
        val kana = state(todo("hira", 0.0, { it.copy(title = "あめ") }), todo("kata", 1.0, { it.copy(title = "アイス") }))
        assertEquals(listOf("kata", "hira"), ids(kana, SortMode.TITLE_ASC))
    }

    @Test
    fun sameOrderFallsBackToCreatedAt() {
        val s = state(
            todo("late", 1.0, { it.copy(createdAt = 20) }),
            todo("early", 1.0, { it.copy(createdAt = 10) }),
        )
        assertEquals(listOf("early", "late"), ids(s))
    }

    @Test
    fun graceKeepsTheRowInPlaceUntilItExpires() {
        val done = todo("x", 1.0, { it.copy(done = true, doneAt = now) })
        val s = state(
            todo("a", 0.0),
            done,
            todo("b", 2.0),
            grace = mapOf("x" to GraceMark(until = now + 5000, sortDone = false, sortImportant = false, sortDoneAt = null)),
        )
        assertEquals(listOf("a", "x", "b"), ids(s))
        val rows = Ordering.rows(s, ViewTarget.OfCategory("c1"), today, now + 5000, collator, zone)
        assertEquals(listOf("a", "b", "x"), rows.map { it.todo.id })
    }

    @Test
    fun graceKeepsAnUncompletedRowAmongTheDoneOnes() {
        val undone = todo("x", 0.0)
        val s = state(
            undone,
            todo("a", 1.0),
            grace = mapOf("x" to GraceMark(until = now + 5000, sortDone = true, sortImportant = false, sortDoneAt = now - 1)),
        )
        assertEquals(listOf("a", "x"), ids(s))
    }

    @Test
    fun graceKeepsANewlyImportantRowInPlaceUntilItExpires() {
        // 重要にした直後は「その他」の元の位置に残り、期間が過ぎたら「重要」の先頭へ移る（設計書6章）
        val starred = todo("x", 1.0, { it.copy(important = true) })
        val s = state(
            todo("a", 0.0),
            starred,
            todo("b", 2.0),
            todo("imp", 3.0, { it.copy(important = true) }),
            grace = mapOf("x" to GraceMark(until = now + 5000, sortDone = false, sortImportant = false, sortDoneAt = null)),
        )
        val during = Ordering.rows(s, ViewTarget.OfCategory("c1"), today, now, collator, zone)
        assertEquals(listOf("imp", "a", "x", "b"), during.map { it.todo.id })
        assertEquals(TodoGroup.OTHER, during.first { it.todo.id == "x" }.group)
        assertEquals(listOf("x", "imp", "a", "b"), ids(s.copy(grace = emptyMap())))
    }

    @Test
    fun graceKeepsAnUnstarredRowAmongTheImportantOnes() {
        val unstarred = todo("x", 0.0)
        val s = state(
            todo("imp", 1.0, { it.copy(important = true) }),
            unstarred,
            todo("a", -1.0),
            grace = mapOf("x" to GraceMark(until = now + 5000, sortDone = false, sortImportant = true, sortDoneAt = null)),
        )
        assertEquals(listOf("x", "imp", "a"), ids(s))
    }

    @Test
    fun filtersByTarget() {
        val s = state(
            todo("mine", 0.0, { it.copy(assigneeUid = "me") }),
            todo("theirs", 1.0, { it.copy(assigneeUid = "you", categoryId = "c2") }),
        )
        assertEquals(listOf("mine"), ids(s, target = ViewTarget.Mine))
        assertEquals(listOf("theirs"), ids(s, target = ViewTarget.OfCategory("c2")))
    }

    @Test
    fun importantTargetShowsStarredTodosOfEveryAssigneeAndCategory() {
        val s = state(
            todo("plain", 0.0, { it.copy(assigneeUid = "me") }),
            todo("mine", 1.0, { it.copy(important = true, assigneeUid = "me") }),
            todo("theirs", 2.0, { it.copy(important = true, assigneeUid = "you", categoryId = "c2") }),
            todo("overdue", 3.0, { it.copy(important = true, dueDate = "2026-12-17") }),
            todo("done", 4.0, { it.copy(important = true, done = true, doneAt = start + 1000) }),
        )
        assertEquals(listOf("overdue", "mine", "theirs", "done"), ids(s, target = ViewTarget.Important))
    }

    @Test
    fun importantTargetKeepsAnUnstarredRowInPlaceUntilGraceExpires() {
        // 誤って外しても、猶予期間のあいだは同じ場所で押し直せる（設計書6章）
        val s = state(
            todo("a", 0.0, { it.copy(important = true) }),
            todo("x", 1.0),
            todo("b", 2.0, { it.copy(important = true) }),
            grace = mapOf("x" to GraceMark(until = now + 5000, sortDone = false, sortImportant = true, sortDoneAt = null)),
        )
        assertEquals(listOf("a", "x", "b"), ids(s, target = ViewTarget.Important))
        val after = Ordering.rows(s, ViewTarget.Important, today, now + 5000, collator, zone)
        assertEquals(listOf("a", "b"), after.map { it.todo.id })
    }

    @Test
    fun dueStatus() {
        assertEquals(DueStatus.OVERDUE, Ordering.dueStatus("2026-12-17", today))
        assertEquals(DueStatus.TODAY, Ordering.dueStatus("2026-12-18", today))
        assertEquals(DueStatus.LATER, Ordering.dueStatus("2027-01-01", today))
        assertEquals(DueStatus.NONE, Ordering.dueStatus(null, today))
    }

    @Test
    fun orders() {
        assertEquals(-1.0, Ordering.orderForNew(state(todo("a", 0.0), todo("b", 3.0))), 0.0)
        assertEquals(0.0, Ordering.orderForNew(state()), 0.0)
        assertEquals(1.5, Ordering.orderBetween(1.0, 2.0)!!, 0.0)
        assertNull(Ordering.orderBetween(1.0, 1.0 + 1e-9))
    }

    @Test
    fun graceCarriesTheOriginalValuesAcrossRepeatedToggles() {
        val t = todo("x", 0.0)
        val first = Ordering.graceFor(t, null, now, 5)!!
        assertEquals(false, first.sortDone)
        val toggled = t.copy(done = true, doneAt = now)
        val second = Ordering.graceFor(toggled, first, now + 1000, 5)!!
        assertEquals(false, second.sortDone)
        assertEquals(now + 6000, second.until)
        // 重要の切り替えでも、最初に切り替える前の値を引き継ぐ
        val starred = Ordering.graceFor(t, null, now, 5)!!.let { g ->
            Ordering.graceFor(t.copy(important = true), g, now + 1000, 5)!!
        }
        assertEquals(false, starred.sortImportant)
        val expired = Ordering.graceFor(t.copy(important = true), first, now + 6000, 5)!!
        assertEquals(true, expired.sortImportant) // 期間が切れていたら新しく付け直す
    }
}
