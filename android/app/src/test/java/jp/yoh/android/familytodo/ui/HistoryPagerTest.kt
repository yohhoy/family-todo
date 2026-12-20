package jp.yoh.android.familytodo.ui

import com.google.firebase.firestore.DocumentSnapshot
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.UndoWindow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 履歴でチェックを外したとき、いつ未完了に戻すか（設計書6章）と、更新ボタンでの読み直し（4章） */
class HistoryPagerTest {
    private val a = TodoItem(id = "a", categoryId = "c", title = "A", done = true)
    private val b = TodoItem(id = "b", categoryId = "c", title = "B", done = true)

    private var load: suspend () -> Pair<List<TodoItem>, DocumentSnapshot?> = { listOf(a, b) to null }
    private val undone = mutableListOf<String>()
    private val waits = mutableListOf<Pair<Long, CompletableDeferred<Unit>>>()
    private val pager = HistoryPager(
        CoroutineScope(Dispatchers.Unconfined),
        load = { load() },
        onUndone = { undone += it.id },
        wait = { ms -> CompletableDeferred<Unit>().also { waits += ms to it }.await() },
        now = { 1_000L },
    ).apply { loadMore() }

    private fun shown() = pager.items.map { it.id }

    @Test
    fun undoneOnlyAfterTheGrace() {
        pager.toggle(a, graceSeconds = 5)
        assertTrue(pager.isUndoing("a"))
        assertEquals(UndoWindow(until = 6_000, totalMillis = 5_000), pager.undoWindow("a"))
        assertNull(pager.undoWindow("b"))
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

    /** 家族が完了したものが加わり、未完了に戻したものが消える */
    @Test
    fun refreshReplacesTheList() {
        val c = TodoItem(id = "c", categoryId = "c", title = "C", done = true)
        load = { listOf(c, a) to null }
        runBlocking { pager.refresh() }
        assertEquals(listOf("c", "a"), shown())
    }

    @Test
    fun failedRefreshKeepsTheList() {
        load = { error("読めない") }
        assertTrue(runCatching { runBlocking { pager.refresh() } }.isFailure)
        assertEquals(listOf("a", "b"), shown())

        load = { listOf(b) to null } // もう一度押せば読み直せる
        runBlocking { pager.refresh() }
        assertEquals(listOf("b"), shown())
    }

    /** サーバーへ書き終わる前に読み直すと完了のまま届くが、出し直さない。完了し直したものは出す */
    @Test
    fun refreshConfirmsUndoingAndDoesNotBringItBack() {
        pager.toggle(a, graceSeconds = 5)
        runBlocking { pager.refresh() }
        assertEquals(listOf("a"), undone)
        assertEquals(listOf("b"), shown())

        load = { listOf(a.copy(doneAt = 1L), b) to null }
        runBlocking { pager.refresh() }
        assertEquals(listOf("a", "b"), shown())
    }

    /** 読み直す前に始めた読み込みが後から届いても、混ぜない */
    @Test
    fun staleLoadIsIgnoredAfterRefresh() {
        val slow = CompletableDeferred<Pair<List<TodoItem>, DocumentSnapshot?>>()
        val pager = HistoryPager(CoroutineScope(Dispatchers.Unconfined), load = { load() }, onUndone = {})
        load = { slow.await() }
        pager.loadMore()
        load = { listOf(b) to null }
        runBlocking { pager.refresh() }
        slow.complete(listOf(a) to null)
        assertEquals(listOf("b"), pager.items.map { it.id })
        assertFalse(pager.loading)
    }
}
