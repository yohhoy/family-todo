package jp.yoh.android.familytodo.ui

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** 期限日の表示（設計書7章）。昨日・今日・明日だけを言葉にし、設定でやめられる */
class FormatDueTest {
    private fun due(due: String, today: String, relative: Boolean = true) = formatDue(due, LocalDate.parse(today), relative)

    @Test
    fun saysYesterdayTodayAndTomorrowOnly() {
        val expected = mapOf(
            "2026-12-16" to "12/16(水)", "2026-12-17" to "昨日", "2026-12-18" to "今日", "2026-12-19" to "明日", "2026-12-20" to "12/20(日)",
        )
        for ((date, text) in expected) assertEquals(date, text, due(date, "2026-12-18"))
    }

    @Test
    fun showsDatesWhenTurnedOff() {
        for (day in 17..19) assertEquals("12/$day(${"木金土"[day - 17]})", due("2026-12-$day", "2026-12-18", relative = false))
    }

    /** 年をまたいでも、昨日と明日は言葉にする。オフなら今年でない年を付ける */
    @Test
    fun crossesTheYear() {
        assertEquals("明日", due("2027-01-01", "2026-12-31"))
        assertEquals("昨日", due("2026-12-31", "2027-01-01"))
        assertEquals("2027/1/1(金)", due("2027-01-01", "2026-12-31", relative = false))
        assertEquals("2027/1/2(土)", due("2027-01-02", "2026-12-31"))
    }

    @Test
    fun keepsTextThatIsNotADate() = assertEquals("?", due("?", "2026-12-18"))
}
