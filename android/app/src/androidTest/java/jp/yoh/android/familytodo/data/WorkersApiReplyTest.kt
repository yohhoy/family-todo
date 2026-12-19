package jp.yoh.android.familytodo.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** Workers の応答の読み方（設計書12章）。org.json は端末にしか無いので、端末で動かす */
@RunWith(AndroidJUnit4::class)
class WorkersApiReplyTest {
    private fun errorOf(status: Int, text: String) = assertThrows(ApiException::class.java) { parseReply(status, text) }

    @Test
    fun readsTheBodyOfASuccess() {
        assertEquals("fam1", parseReply(200, """{"familyId":"fam1"}""").getString("familyId"))
        assertEquals(0, parseReply(200, "").length())
    }

    @Test
    fun errorsCarryTheStatusAndTheCode() {
        val e = errorOf(410, """{"error":"code_used"}""")
        assertEquals(410, e.status)
        assertEquals("code_used", e.code)
    }

    /** Cloudflare 自身のエラー画面など、Worker が作ったのではない応答 */
    @Test
    fun repliesThatAreNotFromTheWorkerUseTheStatus() {
        for (text in listOf("<html>502 Bad Gateway</html>", "", "{}")) {
            val e = errorOf(502, text)
            assertEquals(502, e.status)
            assertEquals("http_502", e.code)
        }
    }
}
