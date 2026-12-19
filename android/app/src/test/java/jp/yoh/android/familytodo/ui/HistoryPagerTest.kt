package jp.yoh.android.familytodo.ui

import jp.yoh.android.familytodo.data.TodoItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 履歴でチェックを外したとき、いつ未完了に戻すか（設計書6章） */
class HistoryPagerTest {
    private val a = TodoItem(id = "a", categoryId = "c", title = "A", done = true)
    private val b = TodoItem(id = "b", categoryId = "c", title = "B", done = true)

    private val undone = mutableListOf<String>()
    private val waits = mutableListOf<Pair<Long, CompletableDeferred<Unit>>>()
    private val pager = HistoryPager(
        CoroutineScope(Dispatchers.Unconfined),
        load = { listOf(a, b) to null },
        onUndone = { undone += it.id },
        wait = { ms -> CompletableDeferred<Unit>().also { waits += ms to it }.await() },
    ).apply { loadMore() }

    private fun shown() = pager.items.map { it.id }

    @Test
    fun undoneOnlyAfterTheGrace() {
        pager.toggle(a, graceSeconds = 5)
        assertTrue(pager.isUndoing("a"))
        assertEquals(listOf("a", "b"), shown())
        assertTrue(undone.isEmpty())

        assertEquals(5_000L, waits.single().first)
        waits.single().second.complete(Unit)
        assertEquals(listOf("a"), undone)
        assertEquals(listOf("b"), shown())
        assertFalse(pager.isUndoing("a"))
    }

    @Test
    fun checkingAgainWithinTheGraceWritesNothing() {
        pager.toggle(a, graceSeconds = 5)
        pager.toggle(a, graceSeconds = 5)
        assertFalse(pager.isUndoing("a"))
        waits.single().second.complete(Unit)
        pager.confirmAll()
        assertTrue(undone.isEmpty())
        assertEquals(listOf("a", "b"), shown())
    }

    @Test
    fun leavingTheScreenConfirmsOnce() {
        pager.toggle(b, graceSeconds = 5)
        pager.confirmAll()
        waits.single().second.complete(Unit)
        pager.confirmAll()
        assertEquals(listOf("b"), undone)
        assertEquals(listOf("a"), shown())
    }

    @Test
    fun withoutGraceItIsUndoneAtOnce() {
        pager.toggle(a, graceSeconds = 0)
        assertEquals(listOf("a"), undone)
        assertEquals(listOf("b"), shown())
        assertTrue(waits.isEmpty())
    }
}
