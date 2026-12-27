package jp.yoh.android.familytodo.sync

import java.time.LocalDate
import java.time.ZoneId
import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.CategoryField
import jp.yoh.android.familytodo.data.DeviceSettings
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.Ordering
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
    private val zone = ZoneId.of("Asia/Tokyo")
    private val now = Ordering.startOfDay(LocalDate.of(2026, 12, 18), zone) + 10 * 3600_000L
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
        unsentIds: Set<String> = emptySet(),
    ) = Fetched(
        memberUids = listOf("me", "papa"),
        memberNames = mapOf("me" to "ママ", "papa" to "パパ"),
        changedAt = changedAt,
        categories = categories.associateBy { it.id },
        todos = todos,
        full = full,
        unsentIds = unsentIds,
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
            zone,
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
        val s = before.merged(fetched(emptyList(), full = false), now, zone)
        assertEquals(setOf("a", "b"), s.todos.keys)
        assertEquals(100L, s.cursor)
    }

    @Test
    fun cursorNeverGoesBackOnAnIncrementalFetch() {
        // 基準時刻「以上」で読むので、基準と同じ時刻の TODO が返ってくることがある
        val s = before.merged(fetched(listOf(todo("b", 100)), full = false), now, zone)
        assertEquals(100L, s.cursor)
    }

    @Test
    fun clockOfThisDeviceNeverBecomesTheCursor() {
        // 未送信の書き込みが重なった TODO の updatedAt は端末の時計。1時間進んでいても基準にしない
        val mine = todo("a", 120 + 3600_000)
        val incremental = before.merged(fetched(listOf(mine, todo("b", 120)), full = false, unsentIds = setOf("a")), now, zone)
        assertEquals(120L, incremental.cursor)
        val onlyMine = before.merged(fetched(listOf(mine), full = false, unsentIds = setOf("a")), now, zone)
        assertEquals(100L, onlyMine.cursor)
        val full = before.merged(fetched(listOf(mine, todo("b", 120)), full = true, unsentIds = setOf("a")), now, zone)
        assertEquals(120L, full.cursor)
    }

    @Test
    fun fullFetchReplacesEverythingAndResetsTheCursor() {
        val old = before.copy(cursor = 9_999)
        val s = old.merged(fetched(listOf(todo("x", 70), todo("y", 80, deleted = true)), full = true), now, zone)
        assertEquals(setOf("x"), s.todos.keys) // 端末にだけあった a と b は消える
        assertEquals(80L, s.cursor) // 取り直した内容から決め直す（前の基準は使わない）
    }

    @Test
    fun emptyFullFetchUsesChangedAtAsTheCursor() {
        val s = before.merged(fetched(emptyList(), full = true, changedAt = 500), now, zone)
        assertTrue(s.todos.isEmpty())
        assertEquals(500L, s.cursor)
    }

    @Test
    fun removedCategoryIsDroppedFromWidgetsAndSortModes() {
        val withWidgets = before.copy(
            settings = DeviceSettings(
                sortModes = mapOf(
                    ViewTarget.Mine to SortMode.TITLE_ASC,
                    ViewTarget.OfCategory("c1") to SortMode.TITLE_DESC,
                    ViewTarget.OfCategory("c2") to SortMode.TITLE_DESC,
                ),
                widgetTargets = mapOf(
                    1 to ViewTarget.OfCategory("c1"),
                    2 to ViewTarget.OfCategory("c2"),
                    3 to ViewTarget.Important,
                ),
            ),
        )
        val s = withWidgets.merged(fetched(emptyList(), full = false, categories = listOf(c1)), now, zone)
        assertEquals(
            mapOf(1 to ViewTarget.OfCategory("c1"), 2 to ViewTarget.Mine, 3 to ViewTarget.Important),
            s.settings.widgetTargets,
        )
        assertEquals(
            mapOf(ViewTarget.Mine to SortMode.TITLE_ASC, ViewTarget.OfCategory("c1") to SortMode.TITLE_DESC),
            s.settings.sortModes,
        )
    }

    @Test
    fun mergeAlsoPrunes() {
        val yesterdayDone = todo("old", 120).copy(done = true, doneAt = now - 2 * day)
        val s = before.merged(fetched(listOf(yesterdayDone), full = false), now, zone)
        assertFalse("old" in s.todos)
    }

    @Test
    fun unchangedOnlyUpdatesMembers() {
        val s = before.unchanged(listOf("me", "papa"), mapOf("papa" to "パパ"), now, zone)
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
        val settings = DeviceSettings(sortModes = mapOf(ViewTarget.Mine to SortMode.TITLE_DESC), graceSeconds = 3)
        val mine = before.copy(settings = settings, pending = mapOf("a" to setOf("title")))
        assertSame(mine, mine.forUser("me"))
        val other = mine.forUser("someone")
        assertEquals(LocalState(uid = "someone", settings = settings), other)
    }

    // ----- 未送信の操作がある TODO（設計書11章「差分取得」） -----

    @Test
    fun unsentFieldsKeepTheLocalValueAndOthersTakeTheServer() {
        val mine = before.copy(
            todos = mapOf("b" to todo("b", 100, title = "自分の題名").copy(done = true, doneAt = now)),
            pending = mapOf("b" to setOf(Field.TITLE, Field.DONE)),
        )
        val server = todo("b", 120, title = "古い題名").copy(note = "パパのメモ")
        for (full in listOf(false, true)) {
            val t = mine.merged(fetched(listOf(server), full = full), now, zone).todos.getValue("b")
            assertEquals("自分の題名", t.title)
            assertTrue(t.done)
            assertEquals("パパのメモ", t.note) // 自分が変えていない項目はサーバーの内容
            assertEquals(120L, t.updatedAt)
        }
    }

    @Test
    fun unsentNewTodoIsKeptOnAFullFetch() {
        // 自分が追加して、まだサーバーに届いていない TODO
        val mine = before.copy(todos = before.todos + ("new" to todo("new", 0)), pending = mapOf("new" to setOf(Field.TITLE)))
        val s = mine.merged(fetched(listOf(todo("a", 50)), full = true), now, zone)
        assertEquals(setOf("a", "new"), s.todos.keys)
    }

    @Test
    fun unsentTodoIsKeptEvenIfDeletedOnTheServer() {
        // 決着は送信後の突き合わせで付ける（そこで「保存できませんでした」を出す）
        val mine = before.copy(pending = mapOf("b" to setOf(Field.IMPORTANT)))
        val s = mine.merged(fetched(listOf(todo("b", 120, deleted = true)), full = false), now, zone)
        assertTrue("b" in s.todos)
    }

    @Test
    fun todoIDeletedDoesNotComeBack() {
        // 削除は端末内から先に除いてある。サーバーにまだ届いていなければ、取得で返ってくる
        val mine = before.copy(todos = before.todos - "b", pending = mapOf("b" to setOf(Field.DELETED)))
        for (full in listOf(false, true)) {
            val s = mine.merged(fetched(listOf(todo("b", 120)), full = full), now, zone)
            assertFalse(full.toString(), "b" in s.todos)
        }
    }

    @Test
    fun unsentCategoryChangesAreKept() {
        val mine = before.copy(
            categories = mapOf("c1" to c1.copy(name = "スーパー"), "c2" to c2, "new" to Category("new", "旅行", 5.0), "gone" to Category("gone", "旧")),
            pendingCategories = mapOf("c1" to setOf(CategoryField.NAME), "new" to setOf(CategoryField.NAME)),
            settings = DeviceSettings(widgetTargets = mapOf(1 to ViewTarget.OfCategory("new"))),
        )
        val s = mine.merged(fetched(emptyList(), full = false, categories = listOf(c1.copy(order = 3.0), c2)), now, zone)
        assertEquals(setOf("c1", "c2", "new"), s.categories.keys) // 未送信でないもの（gone）はサーバーに合わせる
        assertEquals(Category("c1", "スーパー", 3.0), s.categories["c1"]) // 変えていない順番はサーバーの値
        assertEquals(ViewTarget.OfCategory("new"), s.settings.widgetTargets[1])
    }

    @Test
    fun todosWithoutUnsentChangesStillFollowTheServer() {
        val mine = before.copy(pending = mapOf("a" to setOf(Field.TITLE)))
        val s = mine.merged(fetched(listOf(todo("b", 120, title = "b2")), full = false), now, zone)
        assertEquals("b2", s.todos.getValue("b").title)
    }
}
