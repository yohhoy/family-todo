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
    }

    /** ページ名が URL と同じとき、Chrome は件名を渡さない。件名に入れるアプリもある */
    @Test
    fun onlyUrlsLeaveTheTitleEmpty() {
        assertEquals(SharedText("", url), parseSharedText(null, url))
        assertEquals("件名が空", SharedText("", url), parseSharedText(" ", url))
        assertEquals("件名も同じ URL", SharedText("", url), parseSharedText(url, url))
        assertEquals("件名は https:// と末尾の / がない", SharedText("", "https://example.com/"), parseSharedText("example.com", "https://example.com/"))
        assertEquals("2つの URL", SharedText("", "$url\n$url&b=2"), parseSharedText(null, "$url\n$url&b=2"))
        val longUrl = "https://example.com/" + "a".repeat(100)
        assertEquals("長い URL", SharedText("", longUrl), parseSharedText(null, longUrl))
    }

    @Test
    fun aLongTitleIsCutAndKeptWholeInTheNote() {
        val long = "あ".repeat(Limits.TITLE + 1)
        assertEquals(SharedText("あ".repeat(Limits.TITLE), "$long\n4人分\n$url"), parseSharedText(long, "4人分\n$url"))
        assertEquals("件名がない", SharedText("あ".repeat(Limits.TITLE), "$long\n$url"), parseSharedText(null, "$long\n$url"))
        assertEquals("件名だけ", SharedText("あ".repeat(Limits.TITLE), long), parseSharedText(long, null))
        assertEquals("ちょうど上限なら切らない", SharedText("あ".repeat(Limits.TITLE)), parseSharedText(null, "あ".repeat(Limits.TITLE)))
    }

    /** ブラウザのページの共有。長いページ名でも、メモは URL だけにする */
    @Test
    fun aLongSubjectIsNotRepeatedInTheNoteWhenTheBodyIsOnlyAUrl() {
        val long = "あ".repeat(Limits.TITLE + 1)
        assertEquals(SharedText("あ".repeat(Limits.TITLE), url), parseSharedText(long, url))
        val huge = "https://example.com/" + "a".repeat(Limits.NOTE)
        assertEquals("URL が入りきらなければ全文を残す", SharedText("あ".repeat(Limits.TITLE), long, droppedUrl = true), parseSharedText(long, huge))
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
