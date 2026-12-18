package jp.yoh.android.familytodo.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 自分が送った通知の見分け（設計書12章） */
class OwnNotificationTest {
    @Test
    fun onlyNotificationsFromThisDeviceAreIgnored() {
        assertTrue(isOwnNotification("fid-1", "fid-1"))
        assertFalse(isOwnNotification("fid-2", "fid-1"))
    }

    /** 送信元が無い通知（メンバーの参加など）と、自分の ID を得られないときは取得する */
    @Test
    fun unknownIdsAreNotIgnored() {
        assertFalse(isOwnNotification(null, "fid-1"))
        assertFalse(isOwnNotification("fid-1", null))
        assertFalse(isOwnNotification(null, null))
    }
}
