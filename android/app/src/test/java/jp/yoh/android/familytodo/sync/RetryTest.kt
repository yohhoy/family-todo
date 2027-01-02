package jp.yoh.android.familytodo.sync

import androidx.work.ListenableWorker.Result
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** 取得と通知の作業が失敗したときに、やり直すかどうか（設計書11章） */
class RetryTest {
    @Test
    fun failedSyncIsRetriedThreeTimesThenLeftToTheNextUpdate() {
        for (failed in listOf(SyncResult.Offline, SyncResult.Failed(RuntimeException()))) {
            for (attempts in 0..2) assertEquals(Result.retry(), afterSync(failed, attempts))
            assertEquals(Result.success(), afterSync(failed, 3))
        }
    }

    /** 取得できたときと、やり直しても変わらないとき（サインイン前、家族の外）はやり直さない */
    @Test
    fun otherSyncResultsAreNotRetried() {
        val results = listOf(
            SyncResult.Ok(changed = true), SyncResult.Ok(changed = false),
            SyncResult.NotSignedIn, SyncResult.NoFamily, SyncResult.NotMember,
        )
        for (r in results) assertEquals(r.toString(), Result.success(), afterSync(r, 0))
    }

    /** [results] を順に返す取得を、ウィジェットの更新ボタンとして行う。結果と、やり直すまでに待った時間を返す */
    private fun refresh(vararg results: SyncResult): Pair<SyncResult, List<Long>> = runBlocking {
        val rest = results.toMutableList()
        val waits = mutableListOf<Long>()
        val result = syncWithRetry(wait = { waits += it }) { rest.removeAt(0) }
        assertEquals("取得の回数", 0, rest.size)
        result to waits
    }

    /** 画面を点けた直後など、一時的に通信できなくても、押し直さずに取得できる */
    @Test
    fun widgetRefreshIsRetriedTwiceWhileOffline() {
        val ok = SyncResult.Ok(changed = true)
        val offline = SyncResult.Offline
        assertEquals(ok to emptyList<Long>(), refresh(ok))
        assertEquals(ok to listOf(2_000L), refresh(offline, ok))
        assertEquals(ok to listOf(2_000L, 4_000L), refresh(offline, offline, ok))
        assertEquals(offline to listOf(2_000L, 4_000L), refresh(offline, offline, offline))
    }

    @Test
    fun widgetRefreshIsNotRetriedForOtherFailures() {
        for (r in listOf(SyncResult.Failed(RuntimeException()), SyncResult.NotSignedIn, SyncResult.NoFamily, SyncResult.NotMember)) {
            assertEquals(r to emptyList<Long>(), refresh(r))
        }
    }

    /** 取得が終わらなくても、やり直しの途中でも、上限で打ち切る */
    @Test
    fun widgetRefreshGivesUpAtTheLimit() = runBlocking {
        var timeouts = 0
        assertEquals(SyncResult.Offline, syncWithRetry(limitMs = 10, onTimeout = { timeouts++ }) { awaitCancellation() })
        assertEquals(SyncResult.Offline, syncWithRetry(limitMs = 10, wait = { awaitCancellation() }, onTimeout = { timeouts++ }) { SyncResult.Offline })
        assertEquals(2, timeouts)
    }

    /** サーバーの一時的なエラーなどは5回まで。すぐにやめると、次の操作まで通知も突き合わせも行われない */
    @Test
    fun failedReconcilingIsRetriedFiveTimes() {
        for (attempts in 0..4) assertEquals(Result.retry(), afterReconcileError(permissionDenied = false, offline = false, attempts))
        assertEquals(Result.failure(), afterReconcileError(permissionDenied = false, offline = false, attempts = 5))
    }

    @Test
    fun reconcilingIsRetriedWhileOfflineButNotAfterLeavingTheFamily() {
        assertEquals(Result.retry(), afterReconcileError(permissionDenied = false, offline = true, attempts = 100))
        assertEquals(Result.success(), afterReconcileError(permissionDenied = true, offline = false, attempts = 0))
    }

    /** 通信の失敗（0）、認証の失敗、サーバーのエラーは5回までやり直す */
    @Test
    fun failedNotifyIsRetriedFiveTimes() {
        for (status in listOf(0, 401, 500, 503)) {
            for (attempts in 0..4) assertEquals("$status", Result.retry(), afterNotifyError(status, attempts))
            assertEquals("$status", Result.failure(), afterNotifyError(status, 5))
        }
    }

    /** 家族の外（403）と、受け付けられない内容（400）は、やり直しても変わらない */
    @Test
    fun refusedNotifyIsNotRetried() {
        for (status in listOf(400, 403)) assertEquals(Result.success(), afterNotifyError(status, 0))
    }
}
