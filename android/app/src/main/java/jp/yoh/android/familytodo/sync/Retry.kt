package jp.yoh.android.familytodo.sync

import androidx.work.ListenableWorker.Result
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/*
 * WorkManager の作業が失敗したときに、やり直すかどうかの判断（設計書11章）。
 * attempts は、これまでにやり直した回数（runAttemptCount）。
 */

internal const val MAX_SYNC_RETRIES = 3
internal const val MAX_NOTIFY_RETRIES = 5

/** 取得のあと。3回やり直しても取れなければ、次の通知か定期更新に任せる */
internal fun afterSync(result: SyncResult, attempts: Int): Result = when (result) {
    is SyncResult.Offline, is SyncResult.Failed -> if (attempts < MAX_SYNC_RETRIES) Result.retry() else Result.success()
    else -> Result.success()
}

/** ウィジェットの更新ボタンで、通信できなかったときにやり直すまでの間隔 */
internal val REFRESH_RETRY_DELAYS_MS = listOf(2_000L, 4_000L)

/** ウィジェットの更新ボタンの取得を、やり直しも含めて打ち切る長さ */
internal const val REFRESH_LIMIT_MS = 30_000L

/**
 * ウィジェットの更新ボタンでの取得。通信できなかったときだけ、間隔を空けて2回までやり直す。
 * [limitMs] を過ぎたら、取得の途中でも打ち切ってオフライン扱いにする
 */
internal suspend fun syncWithRetry(
    limitMs: Long = REFRESH_LIMIT_MS,
    wait: suspend (Long) -> Unit = { delay(it) },
    onTimeout: () -> Unit = {},
    sync: suspend () -> SyncResult,
): SyncResult = withTimeoutOrNull(limitMs) {
    var result = sync()
    for (ms in REFRESH_RETRY_DELAYS_MS) {
        if (result !is SyncResult.Offline) break
        wait(ms)
        result = sync()
    }
    result
} ?: SyncResult.Offline.also { onTimeout() }

/** 送信後の突き合わせで、サーバーから読めなかったとき。オフラインの間は、つながるまで回数を限らずやり直す */
internal fun afterReconcileError(permissionDenied: Boolean, offline: Boolean, attempts: Int): Result = when {
    permissionDenied -> Result.success() // 家族から外された
    offline || attempts < MAX_NOTIFY_RETRIES -> Result.retry()
    else -> Result.failure()
}

/** /notify の呼び出しに失敗したとき。status は HTTP の状態コード（通信できなければ 0） */
internal fun afterNotifyError(status: Int, attempts: Int): Result = when {
    status == 403 || status == 400 -> Result.success() // やり直しても結果は変わらない
    attempts < MAX_NOTIFY_RETRIES -> Result.retry()
    else -> Result.failure()
}
