package jp.yoh.android.familytodo.ui

import jp.yoh.android.familytodo.data.TodoGroup
import jp.yoh.android.familytodo.data.TodoGroup.DONE
import jp.yoh.android.familytodo.data.TodoGroup.IMPORTANT
import jp.yoh.android.familytodo.data.TodoGroup.OTHER
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.TodoRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 行が別のグループへ移ったときに、画面が行に付いていかないこと（設計書6章） */
class ListAnchorTest {
    private fun rows(vararg rows: Pair<String, TodoGroup>) =
        rows.map { (id, group) -> TodoRow(TodoItem(id = id, title = id, categoryId = "c"), group) }

    private val old = rows("a" to OTHER, "b" to OTHER, "c" to OTHER, "d" to OTHER)

    @Test
    fun `一番上の行が完了へ移ったら、次の行を基準にする`() {
        val new = rows("b" to OTHER, "c" to OTHER, "d" to OTHER, "a" to DONE)
        assertEquals(0, anchorAfterMove(old, new, first = 0, atTop = true))
    }

    @Test
    fun `途中まで送っていても、見えている位置を保つ`() {
        val new = rows("a" to OTHER, "c" to OTHER, "d" to OTHER, "b" to DONE)
        assertEquals(1, anchorAfterMove(old, new, first = 1, atTop = false))
    }

    @Test
    fun `続けて完了した行が一緒に移ったら、残る行を基準にする`() {
        val new = rows("c" to OTHER, "d" to OTHER, "b" to DONE, "a" to DONE)
        assertEquals(0, anchorAfterMove(old, new, first = 0, atTop = false))
    }

    @Test
    fun `先頭を見ているときに行が先頭へ移ってきたら、先頭のままにする`() {
        val new = rows("c" to IMPORTANT, "a" to OTHER, "b" to OTHER, "d" to OTHER)
        assertEquals(0, anchorAfterMove(old, new, first = 0, atTop = true))
        assertNull(anchorAfterMove(old, new, first = 0, atTop = false))
    }

    @Test
    fun `一番上の行が動かない、消えた、同じグループの中で動いたときは任せる`() {
        assertNull(anchorAfterMove(old, rows("a" to OTHER, "c" to OTHER, "d" to OTHER, "b" to DONE), first = 0, atTop = true))
        assertNull(anchorAfterMove(old, rows("b" to OTHER, "c" to OTHER, "d" to OTHER), first = 0, atTop = true))
        assertNull(anchorAfterMove(old, rows("b" to OTHER, "a" to OTHER, "c" to OTHER, "d" to OTHER), first = 0, atTop = true))
    }

    @Test
    fun `残る行が無いときと、空の一覧では任せる`() {
        assertNull(anchorAfterMove(rows("a" to OTHER), rows("a" to DONE), first = 0, atTop = false))
        assertNull(anchorAfterMove(emptyList(), old, first = 0, atTop = true))
    }
}
