package jp.yoh.android.familytodo.sync

import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.DeviceSettings
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.SortMode
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.ViewTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 取得した内容を端末内に取り込む（SyncEngine） */
class MergeTest {
    private val now = System.currentTimeMillis()
    private val day = 24L * 3600 * 1000
    private val c1 = Category("c1", "買い物")
    private val c2 = Category("c2", "学校")

    private fun todo(id: String, updatedAt: Long, title: String = id, deleted: Boolean = false) =
        TodoItem(id = id, categoryId = "c1", title = title, updatedAt = updatedAt, deleted = deleted)

    private fun fetched(
        todos: List<TodoItem>,
        full: Boolean,
        categories: List<Category> = listOf(c1, c2),
        changedAt: Long? = 500,
    ) = Fetched(
        memberUids = listOf("me", "papa"),
        memberNames = mapOf("me" to "ママ", "papa" to "パパ"),
        changedAt = changedAt,
        categories = categories.associateBy { it.id },
        todos = todos,
        full = full,
    )

    private val before = LocalState(
        uid = "me",
        familyId = "f1",
        notMember = true,
        memberUids = listOf("me"),
        cursor = 100,
        changedAt = 100,
        lastSyncAt = now - 60_000,
        todos = listOf(todo("a", 50), todo("b", 100)).associateBy { it.id },
        categories = mapOf("c1" to c1),
    )

    @Test
    fun incrementalFetchOverlaysChangesAndRemovesDeleted() {
        val s = before.merged(
            fetched(listOf(todo("b", 120, title = "b2"), todo("a", 130, deleted = true), todo("c", 110)), full = false),
            now,
        )
        assertEquals(setOf("b", "c"), s.todos.keys)
        assertEquals("b2", s.todos.getValue("b").title)
        assertEquals(130L, s.cursor) // 削除済みも含めた updatedAt の最大
        assertEquals(500L, s.changedAt)
        assertEquals(now, s.lastSyncAt)
        assertEquals(listOf("me", "papa"), s.memberUids)
        assertEquals("パパ", s.memberNames["papa"])
        assertEquals(setOf("c1", "c2"), s.categories.keys)
        assertFalse(s.notMember)
    }

    @Test
    fun incrementalFetchWithNothingNewKeepsTheCursor() {
        val s = before.merged(fetched(emptyList(), full = false), now)
        assertEquals(setOf("a", "b"), s.todos.keys)
        assertEquals(100L, s.cursor)
    }

    @Test
    fun cursorNeverGoesBackOnAnIncrementalFetch() {
        // 基準時刻「以上」で読むので、基準と同じ時刻の TODO が返ってくることがある
        val s = before.merged(fetched(listOf(todo("b", 100)), full = false), now)
        assertEquals(100L, s.cursor)
    }

    @Test
    fun fullFetchReplacesEverythingAndResetsTheCursor() {
        val old = before.copy(cursor = 9_999)
        val s = old.merged(fetched(listOf(todo("x", 70), todo("y", 80, deleted = true)), full = true), now)
        assertEquals(setOf("x"), s.todos.keys) // 端末にだけあった a と b は消える
        assertEquals(80L, s.cursor) // 取り直した内容から決め直す（前の基準は使わない）
    }

    @Test
    fun emptyFullFetchUsesChangedAtAsTheCursor() {
        val s = before.merged(fetched(emptyList(), full = true, changedAt = 500), now)
        assertTrue(s.todos.isEmpty())
        assertEquals(500L, s.cursor)
    }

    @Test
    fun widgetsShowingARemovedCategoryFallBackToAll() {
        val withWidgets = before.copy(
            settings = DeviceSettings(
                sortMode = SortMode.TITLE_ASC,
                widgetTargets = mapOf(
                    1 to ViewTarget.OfCategory("c1"),
                    2 to ViewTarget.OfCategory("c2"),
                    3 to ViewTarget.Mine,
                ),
            ),
        )
        val s = withWidgets.merged(fetched(emptyList(), full = false, categories = listOf(c1)), now)
        assertEquals(
            mapOf(1 to ViewTarget.OfCategory("c1"), 2 to ViewTarget.All, 3 to ViewTarget.Mine),
            s.settings.widgetTargets,
        )
        assertEquals(SortMode.TITLE_ASC, s.settings.sortMode)
    }

    @Test
    fun mergeAlsoPrunes() {
        val yesterdayDone = todo("old", 120).copy(done = true, doneAt = now - 2 * day)
        val s = before.merged(fetched(listOf(yesterdayDone), full = false), now)
        assertFalse("old" in s.todos)
    }

    @Test
    fun unchangedOnlyUpdatesMembers() {
        val s = before.unchanged(listOf("me", "papa"), mapOf("papa" to "パパ"), now)
        assertEquals(before.todos, s.todos)
        assertEquals(before.cursor, s.cursor)
        assertEquals(before.changedAt, s.changedAt)
        assertEquals(listOf("me", "papa"), s.memberUids)
        assertEquals(now, s.lastSyncAt)
        assertFalse(s.notMember)
    }

    @Test
    fun fullFetchIsNeededFirstAndAfter25Days() {
        assertTrue(LocalState().needsFullFetch(now))
        assertFalse(before.needsFullFetch(now))
        val limit = SyncEngine.FULL_REFETCH_AFTER_MS
        assertFalse(before.copy(lastSyncAt = now - limit).needsFullFetch(now))
        assertTrue(before.copy(lastSyncAt = now - limit - 1).needsFullFetch(now))
    }

    @Test
    fun signingInAsAnotherUserDropsDataButKeepsSettings() {
        val settings = DeviceSettings(sortMode = SortMode.TITLE_DESC, graceSeconds = 3)
        val mine = before.copy(settings = settings, pending = mapOf("a" to setOf("title")))
        assertSame(mine, mine.forUser("me"))
        val other = mine.forUser("someone")
        assertEquals(LocalState(uid = "someone", settings = settings), other)
    }
}
