package jp.yoh.android.familytodo.sync

import androidx.work.ListenableWorker.Result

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
