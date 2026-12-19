package jp.yoh.android.familytodo.sync

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** トピック登録の打ち切り。登録が終わらない端末でも、取得を止めない */
class FinishesWithinTest {
    @Test
    fun reportsWhenTheBlockFinishes() = runBlocking {
        assertTrue(finishesWithin(60_000) { })
    }

    @Test
    fun givesUpOnABlockThatNeverFinishes() = runBlocking {
        assertFalse(finishesWithin(10) { awaitCancellation() })
    }

    @Test
    fun passesFailuresThrough() {
        assertThrows(IllegalStateException::class.java) { runBlocking { finishesWithin(60_000) { error("失敗") } } }
    }
}
