package jp.yoh.android.familytodo.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.UUID
import java.util.concurrent.TimeUnit

/** WorkManager に登録する作業の名前と登録方法 */
object Work {
    internal const val PERIODIC = "periodic-sync"
    internal const val PERIODIC_REDRAW = "periodic-redraw"
    internal const val SYNC_NOW = "sync-now"
    internal const val NOTIFY = "notify"
    private const val GRACE = "grace-expiry"
    private const val WIDGET_REFRESH = "widget-refresh"

    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /**
     * 取りこぼし対策の定期更新（1時間おき、設計書11章）。
     * 通信できない間は動かないので、日付の変わり目（期限の色分け、完了済の非表示）のための描き直しは、
     * ネットワークの条件を付けずに別に登録する（設計書8章）
     */
    fun schedulePeriodic(context: Context) {
        val req = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS).setConstraints(online).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
        val redraw = PeriodicWorkRequestBuilder<WidgetRedrawWorker>(1, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_REDRAW, ExistingPeriodicWorkPolicy.KEEP, redraw)
    }

    /** FCM を受けたら、すぐに取得を始める。sender は通知を送った端末のインストール ID */
    fun syncNow(context: Context, sender: String?) {
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(online)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(workDataOf(SyncWorker.KEY_SENDER to sender))
            .build()
        // 取得中に次の通知が来ても取りこぼさないよう、後ろにつなぐ
        WorkManager.getInstance(context).enqueueUniqueWork(SYNC_NOW, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    /**
     * ウィジェットの更新ボタン。ボタンの処理（ブロードキャストの受信）の中で取得を待つと、
     * 長引いたときに応答なし（ANR）としてアプリが終了させられるので、WorkManager に任せる。
     * オフラインかどうかを見出しに出すため、ネットワークの条件は付けない。
     * 前の作業が「オフライン」を消すのを待っていても、置き換えてすぐに取得を始める（KEEP だと、押した分が捨てられる）。
     * [id] は、見出しの表示がどの作業のものかを見分けるのに使う（WidgetStatus）
     */
    fun refreshWidget(context: Context, id: UUID) {
        val req = OneTimeWorkRequestBuilder<WidgetRefreshWorker>()
            .setId(id)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WIDGET_REFRESH, ExistingWorkPolicy.REPLACE, req)
    }

    /**
     * 家族への通知。猶予期間の秒数だけ遅らせ、その間に次の操作があれば登録し直す。
     * 最後の操作から猶予期間が過ぎたときに1回だけ通知する（設計書11章）。
     */
    fun scheduleNotify(context: Context, graceSeconds: Int) {
        val req = OneTimeWorkRequestBuilder<NotifyWorker>()
            .setConstraints(online)
            .setInitialDelay(graceSeconds.toLong(), TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOTIFY, ExistingWorkPolicy.REPLACE, req)
    }

    /** 猶予期間が過ぎたら、ウィジェットを並べ直す */
    fun scheduleGraceExpiry(context: Context, graceSeconds: Int) {
        if (graceSeconds <= 0) return
        val req = OneTimeWorkRequestBuilder<GraceExpiryWorker>()
            .setInitialDelay(graceSeconds * 1000L + 300, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(GRACE, ExistingWorkPolicy.REPLACE, req)
    }
}
