package jp.yoh.android.familytodo.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 取り消せる間の目印を、どのアイコンにどれだけ出すか（設計書6章・7章） */
class UndoableTest {
    private val now = 1_000_000L
    private val before = TodoItem(id = "a", categoryId = "c", title = "A")
    private val window = UndoWindow(now + 5_000, 5_000)

    /** [before] から [after] へ切り替えた直後の状態 */
    private fun toggled(after: TodoItem, graceSeconds: Int = 5) = LocalState(
        todos = mapOf(after.id to after),
        settings = DeviceSettings(graceSeconds = graceSeconds),
        grace = listOfNotNull(Ordering.graceFor(before, null, now, graceSeconds)).associateBy { before.id },
    )

    @Test
    fun `押した方のアイコンだけに出す`() {
        val done = before.copy(done = true, doneAt = now)
        assertEquals(Undoable(done = window), toggled(done).undoable(done, now))
        val starred = before.copy(important = true)
        assertEquals(Undoable(important = window), toggled(starred).undoable(starred, now))
        val both = done.copy(important = true)
        assertEquals(Undoable(window, window), toggled(both).undoable(both, now))
    }

    @Test
    fun `もう一度押して戻したら、猶予期間の途中でも出さない`() {
        assertEquals(Undoable(), toggled(before).undoable(before, now + 1_000))
    }

    @Test
    fun `猶予期間が過ぎたか、無いときは出さない`() {
        val done = before.copy(done = true, doneAt = now)
        assertEquals(Undoable(), toggled(done).undoable(done, now + 5_000))
        assertEquals(Undoable(), toggled(done, graceSeconds = 0).undoable(done, now))
    }

    @Test
    fun `残りの割合は1から0へ減り、はみ出さない`() {
        assertEquals(1f, window.remaining(now), 0f)
        assertEquals(0.4f, window.remaining(now + 3_000), 0.001f)
        assertEquals(0f, window.remaining(now + 9_000), 0f)
        assertEquals(1f, window.remaining(now - 9_000), 0f) // 端末の時計が戻されたとき
        assertEquals(0f, UndoWindow(now + 1, 0).remaining(now), 0f)
    }
}
