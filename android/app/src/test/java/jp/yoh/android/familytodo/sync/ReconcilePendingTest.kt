package jp.yoh.android.familytodo.sync

import jp.yoh.android.familytodo.data.Category
import jp.yoh.android.familytodo.data.CategoryField
import jp.yoh.android.familytodo.data.Field
import jp.yoh.android.familytodo.data.LocalState
import jp.yoh.android.familytodo.data.TodoItem
import jp.yoh.android.familytodo.data.toggledDone
import jp.yoh.android.familytodo.data.withCategory
import jp.yoh.android.familytodo.data.withTodo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 突き合わせの途中に利用者が操作したとき（設計書11章）。
 * サーバーを読む関数の中で端末内を書き換え、割り込む位置を固定する（時計やスレッドのタイミングに頼らない）
 */
class ReconcilePendingTest {
    private val todo = TodoItem(id = "t1", categoryId = "c1", title = "牛乳")
    private val shop = Category("c1", "買い物")
    private var state = LocalState(todos = mapOf("t1" to todo), categories = mapOf("c1" to shop))

    private fun run(
        readTodo: (String) -> TodoItem? = { error("読まないはず") },
        readCategory: (String) -> Category? = { error("読まないはず") },
    ): Boolean = runBlocking {
        reconcilePending(current = { state }, update = { state = it(state) }, readTodo = { readTodo(it) }, readCategory = { readCategory(it) })
    }

    private fun toggleDone() {
        state = state.withTodo(state.todos.getValue("t1").toggledDone(now = 10), listOf(Field.DONE))
    }

    private fun rename(name: String) {
        state = state.withCategory(state.categories.getValue("c1").copy(name = name), listOf(CategoryField.NAME))
    }

    @Test
    fun takesTheServerCopyAndForgetsCheckedOperations() {
        toggleDone()
        rename("スーパー")
        val serverTodo = state.todos.getValue("t1").copy(doneAt = 99)
        val serverCategory = state.categories.getValue("c1").copy(order = 5.0)
        assertFalse(run({ serverTodo }, { serverCategory }))
        assertEquals(serverTodo, state.todos["t1"])
        assertEquals(serverCategory, state.categories["c1"])
        assertTrue(state.pending.isEmpty())
        assertTrue(state.pendingCategories.isEmpty())
    }

    @Test
    fun keepsTheSameTodoFieldChangedAgainWhileChecking() {
        toggleDone()
        val sent = state.todos.getValue("t1")
        val lost = run(readTodo = { toggleDone(); sent }) // 読んでいる間に、完了を取り消した
        assertFalse("端末内の値", state.todos.getValue("t1").done)
        assertEquals("未送信の記録", mapOf("t1" to setOf(Field.DONE)), state.pending)
        assertFalse("保存できませんでした、を出さない", lost)
    }

    @Test
    fun keepsTheSameCategoryFieldChangedAgainWhileChecking() {
        rename("スーパー")
        val sent = state.categories.getValue("c1")
        val lost = run(readCategory = { rename("薬局"); sent })
        assertEquals("端末内の値", "薬局", state.categories.getValue("c1").name)
        assertEquals("未送信の記録", mapOf("c1" to setOf(CategoryField.NAME)), state.pendingCategories)
        assertFalse("保存できませんでした、を出さない", lost)
    }
}
