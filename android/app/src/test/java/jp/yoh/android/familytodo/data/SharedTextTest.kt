package jp.yoh.android.familytodo.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 共有された内容をタイトルとメモに分ける（設計書6章） */
class SharedTextTest {
    private val url = "https://example.com/item?id=1"

    @Test
    fun aSingleLineBecomesTheTitle() {
        assertEquals(SharedText("牛乳を買う"), parseSharedText(null, "  牛乳を買う\n"))
        assertEquals(SharedText(url), parseSharedText("", url))
    }

    @Test
    fun theSubjectBecomesTheTitleAndTheBodyTheNote() {
        assertEquals(SharedText("カレーの 作り方", url), parseSharedText("カレーの\n作り方", url))
        assertEquals("件名だけ", SharedText("カレー"), parseSharedText("カレー", null))
        assertEquals("本文にも同じ行がある", SharedText("カレー", url), parseSharedText("カレー", "カレー\r\n$url"))
    }

    @Test
    fun theFirstLineThatIsNotAUrlBecomesTheTitle() {
        assertEquals(SharedText("カレー", "$url\n4人分"), parseSharedText(null, "$url\n\nカレー\n4人分"))
        assertEquals("すべて URL", SharedText(url, "$url&b=2"), parseSharedText(null, "$url\n$url&b=2"))
    }

    @Test
    fun aLongTitleIsCutAndKeptWholeInTheNote() {
        val long = "あ".repeat(Limits.TITLE + 1)
        assertEquals(SharedText("あ".repeat(Limits.TITLE), "$long\n$url"), parseSharedText(long, url))
        assertEquals("ちょうど上限なら切らない", SharedText("あ".repeat(Limits.TITLE)), parseSharedText(null, "あ".repeat(Limits.TITLE)))
        val longUrl = "https://example.com/" + "a".repeat(100)
        assertEquals("長い URL は全文をメモに", longUrl, parseSharedText(null, longUrl).note)
    }

    @Test
    fun urlsAreKeptWholeWhenTheNoteIsTooLong() {
        val r = parseSharedText("カレー", "あ".repeat(300) + url + "を見て")
        assertEquals("あ".repeat(Limits.NOTE - url.length - 1) + "\n" + url, r.note)
        assertEquals(Limits.NOTE, r.note.length)
        assertEquals(false, r.droppedUrl)
    }

    @Test
    fun aUrlThatDoesNotFitIsDroppedAndReported() {
        val huge = "https://example.com/" + "a".repeat(Limits.NOTE)
        assertEquals(SharedText("カレー", "4人分\n$url", droppedUrl = true), parseSharedText("カレー", "$huge\n4人分\n$url"))
        assertTrue(parseSharedText(null, huge).droppedUrl)
    }

    @Test
    fun nothingSharedLeavesTheSheetEmpty() {
        assertEquals(SharedText(""), parseSharedText(null, null))
        assertEquals(SharedText(""), parseSharedText(" ", "\n \n"))
    }
}
