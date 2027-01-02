package jp.yoh.android.familytodo.widget

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

/** ウィジェットの見出しの「更新中」「オフライン」（設計書5章） */
class WidgetStatusTest {
    private val first = UUID(0, 1)
    private val second = UUID(0, 2)

    @Test
    fun showsRefreshingThenOfflineThenNothing() {
        val refreshing = WidgetStatus().started(first)
        assertEquals(WidgetStatus(refreshing = true, refreshId = first), refreshing)
        val offline = refreshing.finished(first, offline = true)
        assertEquals(WidgetStatus(offline = true, refreshId = first), offline)
        assertEquals(WidgetStatus(refreshId = first), offline.finished(first, offline = false))
    }

    /** 「オフライン」の間に押し直したら、前の作業の後始末は、次の「更新中」を消さない */
    @Test
    fun replacedRefreshDoesNotTouchTheNextOne() {
        val again = WidgetStatus().started(first).finished(first, offline = true).started(second)
        assertEquals(WidgetStatus(refreshing = true, refreshId = second), again)
        assertEquals(again, again.finished(first, offline = false))
        assertEquals(WidgetStatus(refreshId = second), again.finished(second, offline = false))
    }
}
