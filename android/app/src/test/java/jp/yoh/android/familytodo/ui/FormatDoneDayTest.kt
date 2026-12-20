package jp.yoh.android.familytodo.ui

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** 履歴の完了日（設計書3章）。時刻は出さず、端末のタイムゾーンでの日付にする */
class FormatDoneDayTest {
    private val tokyo = ZoneId.of("Asia/Tokyo")

    private fun day(iso: String, today: String, relative: Boolean = true) =
        formatDoneDay(ZonedDateTime.parse(iso).toInstant().toEpochMilli(), LocalDate.parse(today), relative, tokyo)

    @Test
    fun showsTheDateOnly() = assertEquals("12/18(金)", day("2026-12-18T09:05:00+09:00", "2026-12-20"))

    @Test
    fun usesTheTimeZoneOfTheDevice() = assertEquals("12/19(土)", day("2026-12-18T15:00:00Z", "2026-12-20", relative = false))

    @Test
    fun addsTheYearWhenItIsNotThisYear() = assertEquals("2026/12/18(金)", day("2026-12-18T09:05:00+09:00", "2027-01-05"))

    /** 言葉にするかも、UTC ではなく端末のタイムゾーンでの日付で決める */
    @Test
    fun saysYesterdayInTheTimeZoneOfTheDevice() = assertEquals("昨日", day("2026-12-18T15:00:00Z", "2026-12-20"))
}
